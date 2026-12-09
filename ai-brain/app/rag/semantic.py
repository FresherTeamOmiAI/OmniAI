"""Embedding ngữ nghĩa cho gợi ý sản phẩm (T-57.6, decisions #88), thay hash CRC32 khi có embedder.

Vì sao: `rag/embed.py` băm từng từ vào 768 ô, nên chỉ nhận ra câu có CHUNG TỪ: "kem cho da hay đổ dầu" và "kem kiềm dầu"
gần nhau, nhưng "làm sáng da" và "dưỡng trắng" thì không; có dấu / không dấu là 2 từ khác nhau. Embedding của model hiểu
nghĩa nên xếp hạng theo ý câu hỏi.

- Vector sản phẩm: tính 1 lần cho mỗi nội dung sản phẩm (batch 100 câu / lượt gọi), nhớ trong bộ nhớ theo (model,
  nội dung từng sản phẩm) và ghi ra `ai-brain/.cache/` để khởi động lại không gọi lại (T-58.2). KHÔNG ghi vào cột `product.embedding` của DB dùng chung:
  máy khác dùng model khác thì vector trong DB sẽ lệch nghĩa mà không ai biết (cùng 768 chiều).
- Vector câu hỏi: lấy lại vector bộ lọc phạm vi đã tính ở lượt này (`scope.last_query_vector()`), chưa có thì gọi 1 lần
  (có cache câu lặp).
- Không có embedder / gọi lỗi → None, `search_product` xếp bằng hash như cũ.
"""

import hashlib
import json
import logging
import threading
import time
from pathlib import Path

from app.llm.embeddings import EmbeddingError, GeminiEmbedder

log = logging.getLogger(__name__)

_CACHE_DIR = Path(__file__).resolve().parents[2] / ".cache"
_lock = threading.Lock()
# model → {digest nội dung 1 sản phẩm → vector}. T-58.2: trước đây khoá là digest của CẢ tập sản phẩm truyền vào, nên
# tập đổi (lọc mang thai / dị ứng, lọc còn hàng, lọc theo hoạt chất) là nhúng lại toàn bộ qua API (5–10 s một câu chat,
# đo bench 08/12) và xoá luôn bản đã nhớ. Nay nhớ theo từng sản phẩm: tập con dùng lại, chỉ nhúng sản phẩm mới / đổi chữ.
_by_text: dict[str, dict[str, list[float]]] = {}
_loaded: set[str] = set()


def _digest(texts: dict[str, str]) -> str:
    raw = json.dumps(sorted(texts.items()), ensure_ascii=False)
    return hashlib.sha256(raw.encode("utf-8")).hexdigest()[:16]


def _text_digest(text: str) -> str:
    return hashlib.sha256(text.encode("utf-8")).hexdigest()[:16]


def _cache_file(model: str) -> Path:
    return _CACHE_DIR / f"catalog-{model}-by-text.json"


def _read_disk(model: str) -> dict[str, list[float]]:
    try:
        data = json.loads(_cache_file(model).read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else {}
    except (OSError, ValueError):
        return {}


# Câu chat chỉ tự nhúng khi thiếu ít vector (1 lô nhỏ, nhanh). Thiếu nhiều (khởi động máy mới, catalog đổi nhiều) thì
# nhúng ở thread nền, các câu chat trong lúc đó xếp bằng hash như khi không có embedder.
SYNC_LIMIT = 20
# Gọi embedding lỗi (timeout, hết quota) thì 60 s không thử lại, để mỗi câu chat không phải chờ timeout (bench 08/12).
RETRY_AFTER_S = 60.0
_failed_at: dict[str, float] = {}
_warming: set[str] = set()


def _spawn(task) -> None:
    """Chạy task ở thread nền. pytest thay hàm này để chạy ngay."""
    threading.Thread(target=task, name="catalog-embed", daemon=True).start()


def _seed_from_legacy(model: str, store: dict[str, list[float]], texts: dict[str, str]) -> None:
    """File cache dạng cũ (sku → vector, tên theo digest của cả tập) dùng lại được khi nội dung khớp đúng tập này."""
    legacy = _CACHE_DIR / f"catalog-{model}-{_digest(texts)}.json"
    try:
        old = json.loads(legacy.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return
    for sku, text in texts.items():
        vector = old.get(sku) if isinstance(old, dict) else None
        if vector:
            store.setdefault(_text_digest(text), vector)


def _embed_and_store(embedder: GeminiEmbedder, missing: dict[str, str]) -> bool:
    model = embedder.model
    try:
        embedded = embedder.embed_many(list(missing.values()), task="classification")
    except EmbeddingError as error:
        log.warning("Không tính được embedding catalog, gợi ý xếp bằng hash: %s", error)
        with _lock:
            _failed_at[model] = time.monotonic()
        return False
    with _lock:
        store = _by_text.setdefault(model, {})
        store.update(zip(missing.keys(), embedded))
        _failed_at.pop(model, None)
        snapshot = dict(store)
    try:
        _CACHE_DIR.mkdir(parents=True, exist_ok=True)
        _cache_file(model).write_text(json.dumps(snapshot), encoding="utf-8")
    except OSError:
        pass
    log.info("catalog embedding: thêm %d vector (model %s)", len(missing), model)
    return True


def _warm_in_background(embedder: GeminiEmbedder, missing: dict[str, str]) -> None:
    model = embedder.model
    with _lock:
        if model in _warming:
            return
        _warming.add(model)

    def task() -> None:
        try:
            _embed_and_store(embedder, missing)
        finally:
            with _lock:
                _warming.discard(model)

    _spawn(task)


def catalog_vectors(embedder: GeminiEmbedder, texts: dict[str, str]) -> dict[str, list[float]] | None:
    """sku → vector cho đúng nội dung các sản phẩm truyền vào; None nếu chưa có đủ (lúc đó xếp bằng hash)."""
    model = embedder.model
    with _lock:
        store = _by_text.setdefault(model, {})
        if model not in _loaded:
            _loaded.add(model)
            store.update(_read_disk(model))
            _seed_from_legacy(model, store, texts)
        missing: dict[str, str] = {}
        for text in texts.values():
            digest = _text_digest(text)
            if digest not in store:
                missing[digest] = text
        recently_failed = model in _failed_at and time.monotonic() - _failed_at[model] < RETRY_AFTER_S
    if missing:
        if recently_failed:
            return None
        if len(missing) > SYNC_LIMIT:
            _warm_in_background(embedder, missing)
            return None
        if not _embed_and_store(embedder, missing):
            return None
    with _lock:
        return {sku: store[_text_digest(text)] for sku, text in texts.items()}


def clear() -> None:
    with _lock:
        _by_text.clear()
        _loaded.clear()
        _failed_at.clear()
        _warming.clear()
