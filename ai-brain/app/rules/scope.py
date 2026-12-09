"""Lọc câu hỏi ngoài phạm vi shop mỹ phẩm TRƯỚC khi gọi LLM, theo thứ tự rẻ trước, đắt sau (T-24.5, decisions #88).

Luật ở shared/policies/scope/question.yaml, câu mẫu ở examples.yaml:
1. Chuẩn hoá: Unicode NFC (chặn trò gõ tổ hợp NFD), chữ thường, gộp khoảng trắng; thêm bản bỏ dấu ("lap trinh").
2. greeting: chỉ chào / cảm ơn → câu cố định, 0 token.
3. refuse: regex khớp (bản có dấu hoặc bỏ dấu) và `unless` không khớp → từ chối, 0 token.
4. allow_fast: cụm từ chắc chắn của shop → cho qua, không tốn lượt embedding.
5. semantic: embedding của câu so với câu mẫu 2 nhóm (kNN, cosine). Nhóm ngoài phạm vi gần hơn quá `refuse_margin`
   → từ chối, tốn 1 lượt embedding (rẻ hơn LLM nhiều, có cache cho câu lặp). Lỗi / không có key → cho qua.
6. Còn lại → LLM.

Vector của câu (bước 5) được giữ trong `last_query_vector()` để RAG dùng lại, khỏi gọi embedding lần 2 (T-57.6).
"""

import hashlib
import json
import logging
import re
import threading
import unicodedata
from contextvars import ContextVar
from dataclasses import dataclass
from functools import lru_cache
from pathlib import Path

import yaml

from app.llm.embeddings import EmbeddingError, GeminiEmbedder, dot, embedder_from_env

log = logging.getLogger(__name__)

_SCOPE_DIR = Path(__file__).resolve().parents[3] / "shared" / "policies" / "scope"
_POLICY_PATH = _SCOPE_DIR / "question.yaml"
_CACHE_DIR = Path(__file__).resolve().parents[2] / ".cache"
_UNSET = object()


@dataclass(frozen=True)
class ScopeDecision:
    rule_id: str
    message: str


@dataclass(frozen=True)
class _Rule:
    id: str
    pattern: re.Pattern[str]
    folded: re.Pattern[str]
    unless: re.Pattern[str] | None
    unless_folded: re.Pattern[str] | None


@dataclass(frozen=True)
class _Policy:
    fallback: str
    greeting: re.Pattern[str]
    greeting_message: str
    refuse: tuple[_Rule, ...]
    allow_fast: re.Pattern[str]
    examples_file: Path
    top_k: int
    refuse_margin: float


def fold(text: str) -> str:
    """Bỏ dấu tiếng Việt: "lập trình" → "lap trinh", "đ" → "d"."""
    decomposed = unicodedata.normalize("NFD", text.replace("đ", "d").replace("Đ", "D"))
    return unicodedata.normalize("NFC", "".join(c for c in decomposed if unicodedata.category(c) != "Mn"))


def normalize(text: str) -> str:
    return " ".join(unicodedata.normalize("NFC", text).lower().split())


def _compile(pattern: str) -> tuple[re.Pattern[str], re.Pattern[str]]:
    return re.compile(pattern, re.IGNORECASE), re.compile(fold(pattern), re.IGNORECASE)


@lru_cache(maxsize=1)
def _policy() -> _Policy:
    doc = yaml.safe_load(_POLICY_PATH.read_text(encoding="utf-8"))
    rules = []
    for item in doc.get("refuse") or []:
        pattern, folded = _compile(str(item["pattern"]))
        unless, unless_folded = _compile(str(item["unless"])) if item.get("unless") else (None, None)
        rules.append(_Rule(str(item["id"]), pattern, folded, unless, unless_folded))
    fallback = str(doc["fallback_message"]).strip()
    if not fallback or not rules:
        raise RuntimeError(f"Policy phạm vi thiếu fallback hoặc refuse: {_POLICY_PATH}")
    semantic = doc.get("semantic") or {}
    return _Policy(
        fallback=fallback,
        greeting=re.compile(str(doc["greeting"]["pattern"]), re.IGNORECASE),
        greeting_message=str(doc["greeting"]["message"]).strip(),
        refuse=tuple(rules),
        allow_fast=re.compile(str(doc["allow_fast"]["pattern"]), re.IGNORECASE),
        examples_file=_SCOPE_DIR / str(semantic.get("examples", "examples.yaml")),
        top_k=int(semantic.get("top_k", 3)),
        refuse_margin=float(semantic.get("refuse_margin", 0.02)),
    )


# ---------------- embedding: cấu hình, câu mẫu ----------------

_embedder_lock = threading.Lock()
_embedder: object = _UNSET
_examples: dict[str, tuple[tuple[str, list[float]], ...]] = {}
_last_vector: ContextVar[list[float] | None] = ContextVar("scope_last_vector", default=None)


def use_embedder(embedder: GeminiEmbedder | None) -> None:
    """Test / cấu hình: đặt embedder (None = tắt tầng embedding)."""
    global _embedder
    with _embedder_lock:
        _embedder = embedder
        _examples.clear()
    _last_vector.set(None)  # vector của embedder cũ không còn so được với vector mới


def current_embedder() -> GeminiEmbedder | None:
    global _embedder
    with _embedder_lock:
        if _embedder is _UNSET:
            _embedder = embedder_from_env()
        return _embedder  # type: ignore[return-value]


def last_query_vector() -> list[float] | None:
    """Vector của câu khách ở lượt này (nếu tầng embedding đã chạy), để RAG xếp hạng sản phẩm không gọi lại API."""
    return _last_vector.get()


def _example_vectors(embedder: GeminiEmbedder) -> dict[str, tuple[tuple[str, list[float]], ...]]:
    """Vector câu mẫu: tính 1 lần (batch), cache trong bộ nhớ và ra đĩa theo model + nội dung file."""
    if _examples:
        return _examples
    raw = _policy().examples_file.read_text(encoding="utf-8")
    doc = yaml.safe_load(raw)
    digest = hashlib.sha256((embedder.model + raw).encode("utf-8")).hexdigest()[:16]
    cache = _CACHE_DIR / f"scope-{embedder.model}-{digest}.json"
    vectors: dict[str, list[list[float]]] | None = None
    if cache.exists():
        try:
            vectors = json.loads(cache.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            vectors = None
    if vectors is None:
        vectors = {label: embedder.embed_many(doc[label], task="classification") for label in ("in_scope", "out_of_scope")}
        try:
            _CACHE_DIR.mkdir(parents=True, exist_ok=True)
            cache.write_text(json.dumps(vectors), encoding="utf-8")
        except OSError:
            pass
    for label in ("in_scope", "out_of_scope"):
        _examples[label] = tuple(zip(doc[label], vectors[label]))
    return _examples


def semantic_scores(vector: list[float], embedder: GeminiEmbedder) -> tuple[float, float, list[str]]:
    """(trung bình top-k cosine với nhóm trong phạm vi, với nhóm ngoài phạm vi, các câu mẫu gần nhất)."""
    k = _policy().top_k
    examples = _example_vectors(embedder)
    result = []
    nearest: list[str] = []
    for label in ("in_scope", "out_of_scope"):
        scored = sorted(((dot(vector, v), text) for text, v in examples[label]), reverse=True)[:k]
        result.append(sum(s for s, _ in scored) / len(scored))
        nearest += [f"{label}:{text}" for _, text in scored[:1]]
    return result[0], result[1], nearest


# ---------------- quyết định ----------------

def _refused_by_rule(policy: _Policy, text: str, folded: str) -> str | None:
    for rule in policy.refuse:
        if rule.pattern.search(text) or rule.folded.search(folded):
            if rule.unless and (rule.unless.search(text) or rule.unless_folded.search(folded)):
                continue
            return rule.id
    return None


def scope_block(text: str) -> ScopeDecision | None:
    """None nếu câu được tư vấn tiếp. Ngược lại: câu trả lời cố định (chào) hoặc câu từ chối, kèm id luật."""
    _last_vector.set(None)
    policy = _policy()
    norm = normalize(text)
    folded = fold(norm)
    if policy.greeting.match(norm):
        return ScopeDecision("greeting", policy.greeting_message)
    rule_id = _refused_by_rule(policy, norm, folded)
    if rule_id:
        return ScopeDecision(rule_id, policy.fallback)
    if policy.allow_fast.search(norm):
        return None
    embedder = current_embedder()
    if embedder is None:
        return None
    try:
        vector = embedder.embed_one(norm, task="classification")
        inside, outside, nearest = semantic_scores(vector, embedder)
    except (EmbeddingError, OSError, ValueError, KeyError) as error:
        log.warning("Bỏ qua tầng embedding của bộ lọc phạm vi: %s", error)
        return None
    _last_vector.set(vector)
    if outside - inside >= policy.refuse_margin:
        log.info("Phạm vi: từ chối bằng embedding (trong %.3f, ngoài %.3f, gần nhất %s)", inside, outside, nearest)
        return ScopeDecision("semantic", policy.fallback)
    return None
