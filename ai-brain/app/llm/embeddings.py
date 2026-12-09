"""Embedding qua Gemini API (T-24.5 lọc phạm vi, T-57.6 RAG). Một vector mỗi tin khách, dùng chung cho 2 việc.

Embedding là một dãy số (ở đây 768 số) đại diện cho nghĩa của câu: 2 câu nghĩa gần nhau thì 2 vector chỉ về gần cùng
một hướng, đo bằng cosine (1 = cùng hướng, 0 = không liên quan). Vector được chuẩn hoá về độ dài 1 nên cosine = tích vô
hướng. Model:
- `gemini-embedding-001`: nhận `taskType` (CLASSIFICATION, RETRIEVAL_QUERY, RETRIEVAL_DOCUMENT...).
- `gemini-embedding-2`: không nhận `taskType`, việc cần làm ghi ngay trong chữ: "task: classification | query: ...".
`outputDimensionality` 768 (cắt bớt từ 3072 không mất nhiều chất lượng, theo tài liệu Gemini) để khớp cột vector(768).

Lỗi mạng / HTTP → `EmbeddingError`; nơi gọi tự quyết (lọc phạm vi thì cho qua, RAG thì dùng hash cũ).
"""

import math
import os
from collections import OrderedDict
from threading import Lock

import httpx

BASE_URL = "https://generativelanguage.googleapis.com/v1beta/models/"
# gemini-embedding-2: chặn được nhiều câu lạc đề hơn 001 với cùng tỉ lệ chặn nhầm 0% (đo 05/12, decisions #88).
DEFAULT_MODEL = "gemini-embedding-2"
DIMENSIONS = 768
BATCH_SIZE = 100
TIMEOUT_SECONDS = 3.0
# Lô 100 câu (nhúng catalog, chạy nền) cần lâu hơn câu hỏi của khách: 08/12 lô 100 sản phẩm quá 3 s là ReadTimeout.
BATCH_TIMEOUT_SECONDS = 30.0
QUERY_CACHE_SIZE = 2048

_TASKS_001 = {"classification": "CLASSIFICATION", "query": "RETRIEVAL_QUERY", "document": "RETRIEVAL_DOCUMENT"}
_TASKS_2 = {"classification": "task: classification | query: ", "query": "task: search result | query: ",
            "document": "title: none | text: "}


class EmbeddingError(Exception):
    """Không lấy được embedding (mạng, quota, key)."""


def normalize(vector: list[float]) -> list[float]:
    norm = math.sqrt(sum(x * x for x in vector))
    return [x / norm for x in vector] if norm else vector


def dot(a: list[float], b: list[float]) -> float:
    return sum(x * y for x, y in zip(a, b))


class GeminiEmbedder:
    """Gọi embedContent / batchEmbedContents. Câu hỏi lặp lại (spam hay gửi đi gửi lại) lấy từ cache, 0 lượt gọi."""

    def __init__(self, model: str, api_key: str, transport: httpx.BaseTransport | None = None,
                 timeout: float = TIMEOUT_SECONDS):
        self.model = model
        self._api_key = api_key
        self._transport = transport
        self._timeout = timeout
        self._cache: OrderedDict[tuple[str, str], list[float]] = OrderedDict()
        self._lock = Lock()
        self.calls = 0

    @property
    def uses_task_prefix(self) -> bool:
        return not self.model.startswith("gemini-embedding-001") and not self.model.startswith("text-embedding")

    def _request(self, text: str, task: str) -> dict:
        body: dict = {"model": f"models/{self.model}", "outputDimensionality": DIMENSIONS}
        if self.uses_task_prefix:
            body["content"] = {"parts": [{"text": _TASKS_2[task] + text}]}
        else:
            body["content"] = {"parts": [{"text": text}]}
            body["taskType"] = _TASKS_001[task]
        return body

    def embed_one(self, text: str, task: str = "query") -> list[float]:
        key = (task, " ".join(text.lower().split()))
        with self._lock:
            if key in self._cache:
                self._cache.move_to_end(key)
                return self._cache[key]
        payload = self._request(text, task)
        payload.pop("model")
        body = self._post(f"{self.model}:embedContent", payload)
        vector = self._vector(body.get("embedding"))
        with self._lock:
            self._cache[key] = vector
            if len(self._cache) > QUERY_CACHE_SIZE:
                self._cache.popitem(last=False)
        return vector

    def embed_many(self, texts: list[str], task: str = "document") -> list[list[float]]:
        out: list[list[float]] = []
        for start in range(0, len(texts), BATCH_SIZE):
            chunk = texts[start:start + BATCH_SIZE]
            body = self._post(f"{self.model}:batchEmbedContents",
                              {"requests": [self._request(t, task) for t in chunk]},
                              timeout=max(self._timeout, BATCH_TIMEOUT_SECONDS))
            embeddings = body.get("embeddings") or []
            if len(embeddings) != len(chunk):
                raise EmbeddingError(f"batch trả {len(embeddings)} vector cho {len(chunk)} câu")
            out += [self._vector(e) for e in embeddings]
        return out

    def _vector(self, embedding: dict | None) -> list[float]:
        values = (embedding or {}).get("values")
        if not values:
            raise EmbeddingError("không có vector trong phản hồi")
        return normalize([float(v) for v in values[:DIMENSIONS]])

    def _post(self, path: str, payload: dict, timeout: float | None = None) -> dict:
        self.calls += 1
        try:
            with httpx.Client(transport=self._transport, timeout=timeout or self._timeout) as client:
                response = client.post(BASE_URL + path, json=payload,
                                       headers={"x-goog-api-key": self._api_key, "User-Agent": "omniai-ai-brain/1.0"})
        except httpx.HTTPError as error:
            raise EmbeddingError(f"không gọi được embedding: {error.__class__.__name__}") from error
        if response.status_code >= 400:
            raise EmbeddingError(f"embedding HTTP {response.status_code}: {response.text[:300]}")
        return response.json()


def embedder_from_env() -> GeminiEmbedder | None:
    """Embedder theo env, hoặc None (chỉ dùng luật chữ). Tắt bằng `SCOPE_SEMANTIC=off`.

    Key: `EMBEDDING_API_KEY`, không có thì `LLM_API_KEY` khi `LLM_PROVIDER` là gemini (Groq không có embedding).
    Model: `EMBEDDING_MODEL` (mặc định gemini-embedding-2, chọn theo đo trên tập nhãn, decisions #88).
    """
    if os.getenv("SCOPE_SEMANTIC", "on").strip().lower() in {"off", "0", "false", "no"}:
        return None
    key = os.getenv("EMBEDDING_API_KEY", "").strip()
    if not key and (os.getenv("LLM_PROVIDER", "").strip().lower() or "gemini") == "gemini":
        key = os.getenv("LLM_API_KEY", "").strip()
    if not key:
        return None
    return GeminiEmbedder(os.getenv("EMBEDDING_MODEL", "").strip() or DEFAULT_MODEL, key)
