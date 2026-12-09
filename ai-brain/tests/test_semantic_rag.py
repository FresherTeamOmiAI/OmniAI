"""T-57.6: gợi ý sản phẩm xếp theo embedding ngữ nghĩa khi có embedder, dùng lại vector của bộ lọc phạm vi."""

import pytest

from app.llm.embeddings import normalize
from app.rag import search, semantic
from app.rag.search import ProductRow, search_product
from app.rules import scope


def row(sku, name, category="serum"):
    return ProductRow(sku=sku, brand="Hãng", name=name, category=category, skin_types="oily,dry",
                      skin_concerns="", usage_time="am,pm", price_web=200_000, price_shopee=200_000,
                      price_tiktok=200_000)


class MeaningEmbedder:
    """'Hiểu' rằng làm sáng ~ dưỡng trắng ~ vitamin c, dù không chung từ: điều hash CRC32 không làm được."""

    model = "fake-meaning"

    def __init__(self):
        self.batches = 0
        self.queries = 0

    @staticmethod
    def _vec(text):
        text = text.lower()
        bright = sum(w in text for w in ("sáng", "trắng", "vitamin c", "đều màu"))
        acne = sum(w in text for w in ("mụn", "bha", "salicylic"))
        return normalize([0.1 + bright, 0.1 + acne, 0.1])

    def embed_many(self, texts, task="document"):
        self.batches += 1
        self.last_batch_size = len(texts)
        return [self._vec(t) for t in texts]

    def embed_one(self, text, task="query"):
        self.queries += 1
        return self._vec(text)


@pytest.fixture
def meaning(monkeypatch, tmp_path):
    monkeypatch.setattr(semantic, "_CACHE_DIR", tmp_path)
    monkeypatch.setattr(scope, "_CACHE_DIR", tmp_path)
    semantic.clear()
    embedder = MeaningEmbedder()
    scope.use_embedder(embedder)
    yield embedder
    scope.use_embedder(None)
    semantic.clear()


PRODUCTS = [
    row("BHA-01", "Serum BHA 2% giảm mụn"),
    row("VTC-01", "Serum Vitamin C dưỡng trắng"),
    row("HA-01", "Serum cấp nước"),
]


def test_ranking_follows_meaning_not_shared_words(meaning):
    hits = search_product("mình muốn da sáng hơn", PRODUCTS, limit=1)
    assert [h.sku for h in hits] == ["VTC-01"]


def test_catalog_is_embedded_once_and_reused(meaning):
    search_product("da sáng hơn", PRODUCTS)
    search_product("trị mụn", PRODUCTS)
    assert meaning.batches == 1
    assert list(meaning_cache_files(semantic._CACHE_DIR))


def meaning_cache_files(directory):
    return directory.glob("catalog-fake-meaning-*.json")


def test_subsets_reuse_vectors_and_only_new_products_are_embedded(meaning):
    # T-58.2: lọc mang thai / còn hàng / hoạt chất cho ra tập con; trước đây mỗi tập con nhúng lại cả tập qua API.
    search_product("da sáng hơn", PRODUCTS)
    search_product("da sáng hơn", PRODUCTS[:2])
    search_product("trị mụn", PRODUCTS[1:])
    assert meaning.batches == 1
    search_product("cấp ẩm", PRODUCTS + [row("NEW-01", "Kem dưỡng ẩm mới")])
    assert meaning.batches == 2 and meaning.last_batch_size == 1


def test_vectors_survive_a_restart_from_the_disk_cache(meaning):
    search_product("da sáng hơn", PRODUCTS)
    semantic.clear()  # giống khởi động lại: bộ nhớ trống, file cache còn
    search_product("da sáng hơn", PRODUCTS[:2])
    assert meaning.batches == 1


def test_vector_from_scope_filter_is_reused(meaning, monkeypatch):
    monkeypatch.setattr(scope, "last_query_vector", lambda: MeaningEmbedder._vec("vitamin c"))
    search_product("câu bất kỳ", PRODUCTS)
    assert meaning.queries == 0


def test_without_embedder_hash_ranking_still_works():
    scope.use_embedder(None)
    hits = search_product("serum BHA giảm mụn", PRODUCTS, limit=1)
    assert [h.sku for h in hits] == ["BHA-01"]
    assert search.semantic  # module vẫn nạp được khi không có embedder
