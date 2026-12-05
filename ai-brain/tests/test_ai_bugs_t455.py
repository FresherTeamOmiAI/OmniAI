"""Lỗi tìm được khi test chéo phần AI (T-45.5, docs/testcases/T-45.5.md). Mỗi lỗi một test, catalog CSV thật."""

import pytest
from fastapi.testclient import TestClient

import app.agent.graph as graph
from app.agent.product_card import card_products, ensure_product_cards
from app.main import app
from app.rag.search import parse_constraints, search_product
from app.rules.ingredients import groups_in_inci
from app.rules.safety import PREGNANCY_NOTE
from app.schemas import HistoryTurn
from app.tools.price_stock import PriceStock, answer_price_and_stock
from tests.test_search import catalog_rows

ROWS = catalog_rows()
BY_SKU = {row.sku: row for row in ROWS}


@pytest.fixture
def catalog(monkeypatch):
    monkeypatch.setattr(graph, "load_search_rows", lambda: ROWS)


def _chat(monkeypatch, text, reply="Dạ shop gợi ý ạ.", history=None, channel="WEB"):
    seen = {}

    def generate(request, system_prompt):
        seen["prompt"] = system_prompt
        return reply

    monkeypatch.setattr("app.main.provider.generate", generate)
    body = TestClient(app).post(
        "/chat",
        json={"message_id": "m", "channel": channel, "channel_owned": channel == "WEB", "user_id": "u",
              "text": text, "history": history or []},
    ).json()
    return body, seen.get("prompt", "")


# B-01: câu không dấu bị đọc sai → gợi ý sai danh mục, vượt giá khách nêu.

@pytest.mark.parametrize(
    ("text", "skin", "category", "low", "high"),
    [
        ("kem chong nang cho da dau duoi 300k", "oily", "sunscreen", None, 300_000),
        ("sua rua mat da kho tu 200 den 400k", "dry", "cleanser", 200_000, 400_000),
        ("kem duong cho da nhay cam khoang 300k", "sensitive", "moisturizer", 240_000, 360_000),
        ("toner da hon hop tren 1 trieu", "combination", "toner", 1_000_000, None),
    ],
)
def test_b01_unaccented_question_is_understood(text, skin, category, low, high):
    found = parse_constraints(text)
    assert (found.skin, found.category, found.min_price, found.max_price) == (skin, category, low, high)


def test_b01_accented_questions_unchanged():
    assert parse_constraints("dùng 2 lần mỗi ngày").active is False
    assert parse_constraints("kem chống nắng cho da dầu dưới 300k").max_price == 300_000


def test_b01_unaccented_search_respects_category_and_price():
    hits = search_product("kem chong nang cho da dau duoi 300k", ROWS)
    assert hits
    assert all(row.category == "sunscreen" and row.price_web <= 300_000 for row in hits)


# B-02: nhiều SKU trùng / gần trùng tên, thẻ gắn nhầm SKU nên giá trên thẻ khác giá trong câu.

def test_b02_card_follows_the_price_in_the_reply():
    spot, moisturizer = BY_SKU["BIOD-SPT-01"], BY_SKU["BIOD-MOI-04"]
    assert "sébium sensitive" in spot.name.casefold() and spot.price_web != moisturizer.price_web
    reply = f"Bạn tham khảo kem dưỡng Bioderma Sébium Sensitive giá web {moisturizer.price_web:,}đ.".replace(",", ".")
    with_cards = ensure_product_cards(reply, ROWS, "WEB", True)
    assert [p.sku for p in card_products(with_cards, ROWS, "WEB", True)] == ["BIOD-MOI-04"]


def test_b02_same_brand_and_name_picks_the_sku_with_that_price():
    creams = [row for row in ROWS if row.brand == "Nivea" and row.name.casefold() == "nivea creme"]
    cheap = min(creams, key=lambda row: row.price_web)
    line = f"1. Nivea — {cheap.name} — {cheap.price_web:,}đ".replace(",", ".")
    assert [p.sku for p in card_products(line, ROWS, "WEB", True)] == [cheap.sku]


# B-03, B-04: "bà bầu", "mẹ bầu" không bật luật mang thai; LLM tự nói "an toàn cho bà bầu", không nhắc bác sĩ.

@pytest.mark.parametrize("text", ["bà bầu dùng retinol được không shop", "Mẹ bầu bôi retinol được không"])
def test_b03_pregnancy_words_trigger_the_retinoid_rule(catalog, monkeypatch, text):
    body, _ = _chat(monkeypatch, text)
    assert "pregnancy:retinoid" in body["warnings"]
    assert "bác sĩ" in body["reply"]


@pytest.mark.parametrize("text", ["Kem chống nắng nào dùng được cho mẹ bầu ạ", "Mình đang bầu, gợi ý serum cho da dầu"])
def test_b04_pregnant_suggestions_drop_retinoids_and_remind_doctor(catalog, monkeypatch, text):
    body, prompt = _chat(monkeypatch, text)
    assert PREGNANCY_NOTE in body["reply"] and "pregnancy:note" in body["warnings"]
    assert "Không khẳng định sản phẩm nào an toàn cho bà bầu" in prompt
    for card in body["products"]:
        assert "retinoid" not in groups_in_inci(BY_SKU[card["sku"]].ingredients)


def test_b04_not_pregnant_has_no_note(catalog, monkeypatch):
    body, prompt = _chat(monkeypatch, "Mình không mang thai, gợi ý serum cho da dầu")
    assert PREGNANCY_NOTE not in body["reply"] and "an toàn cho bà bầu" not in prompt


# B-05: "còn hàng không" ngay sau câu hỏi giá 1 sản phẩm → bot hỏi lại tên sản phẩm.

def test_b05_stock_follow_up_uses_the_product_from_history(monkeypatch):
    item = PriceStock("CERA-CLE-01", "CeraVe", "CeraVe Foaming Cleanser", "cleanser", {"WEB": 369_000}, 7)
    asked = []
    monkeypatch.setattr("app.tools.price_stock.fetch_price_stock", lambda sku, client=None: asked.append(sku) or item)
    history = [HistoryTurn(role="user", content="CeraVe Foaming Cleanser giá bao nhiêu"),
               HistoryTurn(role="assistant", content="Dạ 369.000đ ạ. Gợi ý thêm: Cetaphil Gentle Skin Cleanser.")]
    text = answer_price_and_stock("còn hàng không shop", ROWS, channel="WEB", owned=True, history=history)
    assert asked == ["CERA-CLE-01"] and "còn 7" in text
    # Không có sản phẩm nào trong câu của khách thì vẫn hỏi lại, không lấy từ câu bot.
    only_bot = [HistoryTurn(role="assistant", content="Cetaphil Gentle Skin Cleanser giá 289.000đ")]
    assert "mã hoặc tên" in answer_price_and_stock("còn hàng không", ROWS, channel="WEB", owned=True, history=only_bot)


# B-06: câu từ chối trên sàn lặp lại chữ khách dùng ("không chia sẻ Zalo") nên hub thay cả câu bằng câu dự phòng.

@pytest.mark.parametrize("channel", ["SHOPEE", "TIKTOK"])
def test_b06_marketplace_prompt_says_not_to_repeat_words_when_refusing(channel):
    from app.rules.channel_prompt import marketplace_rules

    assert "Kể cả khi từ chối cũng không lặp lại các từ đó" in marketplace_rules(channel)
