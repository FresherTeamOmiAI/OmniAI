"""Embedding ngữ nghĩa cho gợi ý sản phẩm (T-57.6, decisions #88), thay hash CRC32 khi có embedder.

Vì sao: `rag/embed.py` băm từng từ vào 768 ô, nên chỉ nhận ra câu có CHUNG TỪ: "kem cho da hay đổ dầu" và "kem kiềm dầu"
gần nhau, nhưng "làm sáng da" và "dưỡng trắng" thì không; có dấu / không dấu là 2 từ khác nhau. Embedding của model hiểu
nghĩa nên xếp hạng theo ý câu hỏi.

- Vector sản phẩm: tính 1 lần cho cả catalog (batch 100 câu / lượt gọi), nhớ trong bộ nhớ theo (model, nội dung) và
  ghi ra `ai-brain/.cache/` để khởi động lại không gọi lại. KHÔNG ghi vào cột `product.embedding` của DB dùng chung:
  máy khác dùng model khác thì vector trong DB sẽ lệch nghĩa mà không ai biết (cùng 768 chiều).
- Vector câu hỏi: lấy lại vector bộ lọc phạm vi đã tính ở lượt này (`scope.last_query_vector()`), chưa có thì gọi 1 lần
  (có cache câu lặp).
- Không có embedder / gọi lỗi → None, `search_product` xếp bằng hash như cũ.
"""

import hashlib
import json
import logging
import threading
from pathlib import Path

from app.llm.embeddings import EmbeddingError, GeminiEmbedder

log = logging.getLogger(__name__)

_CACHE_DIR = Path(__file__).resolve().parents[2] / ".cache"
_lock = threading.Lock()
_memory: dict[tuple[str, str], dict[str, list[float]]] = {}


def _digest(texts: dict[str, str]) -> str:
    raw = json.dumps(sorted(texts.items()), ensure_ascii=False)
    return hashlib.sha256(raw.encode("utf-8")).hexdigest()[:16]


def catalog_vectors(embedder: GeminiEmbedder, texts: dict[str, str]) -> dict[str, list[float]] | None:
    """sku → vector cho đúng nội dung catalog đang có; None nếu không tính được."""
    key = (embedder.model, _digest(texts))
    with _lock:
        if key in _memory:
            return _memory[key]
    cache = _CACHE_DIR / f"catalog-{key[0]}-{key[1]}.json"
    vectors: dict[str, list[float]] | None = None
    if cache.exists():
        try:
            vectors = json.loads(cache.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            vectors = None
    if vectors is None:
        skus = sorted(texts)
        try:
            embedded = embedder.embed_many([texts[sku] for sku in skus], task="classification")
        except EmbeddingError as error:
            log.warning("Không tính được embedding catalog, gợi ý xếp bằng hash: %s", error)
            return None
        vectors = dict(zip(skus, embedded))
        try:
            _CACHE_DIR.mkdir(parents=True, exist_ok=True)
            cache.write_text(json.dumps(vectors), encoding="utf-8")
        except OSError:
            pass
    with _lock:
        _memory.clear()  # chỉ giữ bản của catalog hiện tại
        _memory[key] = vectors
    return vectors


def clear() -> None:
    with _lock:
        _memory.clear()
