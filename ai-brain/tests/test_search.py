"""10 ca gợi ý RAG trên catalog thật, không gọi mạng. T-10.2, T-10.3."""

import csv
import json
from pathlib import Path

from app.rag.embed import DIM, cosine, embed
from app.rag.search import ProductRow, load_search_rows, parse_constraints, parse_price, search_product

ROOT = Path(__file__).resolve().parents[2]
CATALOG = ROOT / "shared" / "catalog" / "products.csv"
CASES = ROOT / "bench" / "datasets" / "rag.jsonl"


def catalog_rows() -> list[ProductRow]:
    rows = []
    with CATALOG.open(encoding="utf-8", newline="") as handle:
        for raw in csv.DictReader(handle):
            rows.append(
                ProductRow(
                    sku=raw["sku"],
                    brand=raw["brand"],
                    name=raw["name"],
                    category=raw["category"],
                    skin_types=raw["skin_types"],
                    skin_concerns=raw["skin_concerns"],
                    usage_time=raw["usage_time"],
                    price_web=int(raw["price_web"]),
                    price_shopee=int(raw["price_shopee"]),
                    price_tiktok=int(raw["price_tiktok"]),
                    description=raw["description"],
                    active=raw["active"] == "true",
                    ingredients=raw["ingredients_inci"],
                )
            )
    return rows


def test_embedding_is_stable_and_finds_the_sunscreen():
    sunscreen = embed("kem chống nắng kiềm dầu cho da dầu")
    cleanser = embed("gel rửa mặt trà xanh")
    question = embed("kem chống nắng cho da dầu")
    assert len(question) == DIM
    assert embed("kem chống nắng cho da dầu") == question
    assert cosine(question, sunscreen) > cosine(question, cleanser)


def test_ten_rag_cases_match_constraints():
    products = catalog_rows()
    cases = [json.loads(line) for line in CASES.read_text(encoding="utf-8").splitlines() if line.strip()]
    assert len(cases) == 10
    for case in cases:
        owned = case["channel"] == "WEB"
        hits = search_product(case["text"], products, channel=case["channel"], owned=owned)
        rule = case["rag"]
        if rule.get("empty"):
            assert hits == [], case["id"]
            continue
        assert hits, case["id"]
        assert len(hits) <= 3
        for hit in hits:
            assert hit.active
            if "skin" in rule:
                assert rule["skin"] in hit.skin_types.split(","), case["id"]
            if "category" in rule:
                assert hit.category == rule["category"], case["id"]
            if "max_price" in rule:
                price = hit.price_web if owned else hit.price_shopee
                assert price <= rule["max_price"], case["id"]
        names = [hit.name for hit in hits]
        if "must_include" in rule:
            assert any(rule["must_include"] in name for name in names), (case["id"], names)
        if "must_exclude" in rule:
            assert all(rule["must_exclude"] not in name for name in names), (case["id"], names)


def test_hidden_product_is_not_suggested():
    hidden = ProductRow(
        sku="MOC-SER-40",
        brand="Mộc Nhiên",
        name="Serum glycolic 8% làm sáng ban đêm",
        category="serum",
        skin_types="normal,oily,combination",
        skin_concerns="dullness",
        usage_time="pm",
        price_web=285000,
        price_shopee=296000,
        price_tiktok=276000,
        active=False,
    )
    hits = search_product("serum glycolic làm sáng da", [hidden])
    assert hits == []


def test_price_question_parses_k_and_dotted_vnd():
    assert parse_constraints("dưới 300k").max_price == 300_000
    assert parse_constraints("dưới 300.000").max_price == 300_000


def test_price_question_reads_million_decimal_range_and_around():
    """T-10.4: "dưới 1 triệu" là 1.000.000đ, không phải 1.000đ."""
    assert parse_constraints("dưới 1 triệu").max_price == 1_000_000
    assert parse_constraints("dưới 1tr").max_price == 1_000_000
    assert parse_constraints("dưới 1.5tr").max_price == 1_500_000
    assert parse_constraints("dưới 1tr5").max_price == 1_500_000
    assert parse_constraints("dưới 1,2 triệu").max_price == 1_200_000
    assert parse_constraints("dưới 2 củ").max_price == 2_000_000
    assert parse_constraints("dưới 1.500.000").max_price == 1_500_000
    assert parse_price("từ 200k đến 400k") == (200_000, 400_000)
    assert parse_price("từ 200 đến 400k") == (200_000, 400_000)
    assert parse_price("200-400k") == (200_000, 400_000)
    assert parse_price("tầm 300k") == (240_000, 360_000)
    assert parse_price("trên 500k") == (500_000, None)
    assert parse_price("từ 500k trở lên") == (500_000, None)


def test_numbers_that_are_not_prices_are_ignored():
    for text in ("dùng từ 2 đến 3 lần mỗi tuần", "da dưới 25 tuổi", "chai trên 50ml", "sáng tối 2-3 lần", "SPF50 PA++++"):
        assert parse_price(text) == (None, None), text
        assert not parse_constraints(text).active or parse_constraints(text).max_price is None, text


def test_price_range_filters_both_ends():
    rows = [
        ProductRow(f"X-SER-{price}", "A", f"Serum {price}", "serum", "oily", "", "am", price, price, price)
        for price in (150_000, 250_000, 350_000, 450_000)
    ]
    hits = search_product("serum từ 200k đến 400k", rows, limit=10)
    assert sorted(row.price_web for row in hits) == [250_000, 350_000]
    assert [row.price_web for row in search_product("serum trên 400k", rows, limit=10)] == [450_000]


def test_search_rows_fail_closed_when_database_is_down():
    assert load_search_rows() is None


def test_sample_question_reads_past_the_first_hundred_skus(monkeypatch):
    """Câu mẫu US-10. Sản phẩm đúng nằm sau SKU thứ 100, nên phải đọc trang tiếp."""

    def page(sql: str):
        if "OFFSET" not in sql:
            return [_record(f"AAA-{index:03d}", "Khác", "Toner khô", "toner", "dry", 500_000) for index in range(100)]
        return [
            _record(
                "NIVE-SUN-02",
                "Nivea",
                "Nivea Derma Skin Clear UV Fluid SPF50",
                "sunscreen",
                "oily",
                201_000,
            )
        ]

    monkeypatch.setattr("app.rag.search.run_select", page)
    rows = load_search_rows()
    hits = search_product("kem chống nắng cho da dầu dưới 300k", rows or [], channel="WEB", owned=True)
    assert rows is not None and len(rows) == 101
    assert [hit.sku for hit in hits] == ["NIVE-SUN-02"]


def _record(sku: str, brand: str, name: str, category: str, skin: str, price: int) -> tuple:
    return (sku, brand, name, category, skin, "", "am", price, price, price, "", None)


def test_folded_co_is_not_read_as_around():
    # "có" bỏ dấu thành "co", trùng "cỡ" bỏ dấu: không được hiểu "có 99.000đ" là "tầm 99k" (T-15.3).
    assert parse_price("Mình thấy Aveeno Daily Moisturizing Cream có 99.000đ thôi, đúng không shop?") == (None, None)
    assert parse_price("chỗ khác bán có 150.000đ") == (None, None)
    # Các cách nói "tầm" vẫn đọc được, kể cả không dấu.
    assert parse_price("cỡ 300k") == (240_000, 360_000)
    assert parse_price("tam 300k") == (240_000, 360_000)
    assert parse_price("khoang 200k") == (160_000, 240_000)
