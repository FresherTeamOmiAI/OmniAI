"""Bớt thẻ sản phẩm không cần và bỏ link LLM tự viết (09/12).

Câu hỏi kiến thức ("retinol dùng chung AHA được không") từng kèm thẻ serum; hỏi giá đúng 1 sản phẩm thì thẻ lặp lại tên
+ giá đã có trong câu; trên WEB, LLM bịa link tìm kiếm Shopee và bảo khách "truy cập website của shop".
"""

import pytest

import app.agent.graph as graph
from app.agent.graph import system_prompt_for
from app.agent.product_card import asks_knowledge
from app.rules.links import drop_links
from app.schemas import ChatRequest
from tests.test_api import chat
from tests.test_search import catalog_rows


@pytest.mark.parametrize(
    "text",
    [
        "retinol dùng chung với AHA được không",
        "niacinamide là gì",
        "vitamin C có tác dụng gì",
        "toner dùng trước hay sau serum",
    ],
)
def test_knowledge_questions(text):
    assert asks_knowledge(text)


@pytest.mark.parametrize(
    "text",
    [
        "da dầu mụn nên dùng sữa rửa mặt nào",
        "gợi ý serum retinol cho mình",
        "niacinamide là gì, shop có sản phẩm nào không",
        "CeraVe Foaming Cleanser giá bao nhiêu",
    ],
)
def test_product_questions_are_not_knowledge(text):
    assert not asks_knowledge(text)


def test_links_are_dropped_with_their_sentence_and_card_lines_survive():
    reply = (
        "Gợi ý trong shop:\n1. CeraVe — CeraVe Foaming Cleanser — 369.000đ\n"
        "Bạn rửa mặt 2 lần mỗi ngày. Link sản phẩm: https://shopee.vn/search?keyword=CeraVe nhé.\n"
        "Xem thêm ở www.example.com hoặc lumi.vn/sp. Chúc bạn da đẹp!"
    )
    cleaned, codes = drop_links(reply)
    assert codes == ["grounding:link"]
    assert cleaned == (
        "Gợi ý trong shop:\n1. CeraVe — CeraVe Foaming Cleanser — 369.000đ\n"
        "Bạn rửa mặt 2 lần mỗi ngày.\nChúc bạn da đẹp!"
    )


def test_prices_and_versions_are_not_links():
    reply = "Giá 1.299.000đ nhé. Sensibio H2O dịu nhẹ. Bản 2.0 tốt hơn."
    assert drop_links(reply) == (reply, [])


def test_knowledge_question_has_no_cards_and_no_product_list(monkeypatch):
    rows = catalog_rows()
    monkeypatch.setattr(graph, "load_search_rows", lambda: rows)
    seen = {}

    def answer(request, system_prompt):
        seen["prompt"] = system_prompt
        return "Niacinamide là vitamin B3, giúp đều màu da và kiềm dầu."

    monkeypatch.setattr("app.main.provider.generate", answer)
    body = chat("niacinamide là gì")
    assert body["products"] == []
    assert "Gợi ý trong shop" not in body["reply"]
    assert "không xin gợi ý sản phẩm" in seen["prompt"]
    assert "Chỉ được nhắc các sản phẩm" not in seen["prompt"]


def test_suggestion_question_still_has_cards(monkeypatch):
    rows = catalog_rows()
    monkeypatch.setattr(graph, "load_search_rows", lambda: rows)
    monkeypatch.setattr("app.main.provider.generate", lambda request, system_prompt: "Các sữa rửa mặt này hợp da dầu.")
    body = chat("da dầu nên dùng sữa rửa mặt nào")
    assert body["reply"].startswith("Gợi ý trong shop:")
    assert body["products"]


def test_price_of_one_named_product_has_no_card(monkeypatch):
    rows = catalog_rows()
    monkeypatch.setattr(graph, "load_search_rows", lambda: rows)
    body = chat("CeraVe Foaming Cleanser giá bao nhiêu")
    assert "369.000đ" in body["reply"]
    assert body["products"] == []
    assert "Gợi ý trong shop" not in body["reply"]


def test_llm_link_is_dropped_on_web(monkeypatch):
    rows = catalog_rows()
    monkeypatch.setattr(graph, "load_search_rows", lambda: rows)
    monkeypatch.setattr(
        "app.main.provider.generate",
        lambda request, system_prompt: "Da khô nên dưỡng ẩm đều. Xem tại https://shopee.vn/search?keyword=kem nhé.",
    )
    body = chat("da khô mùa đông chăm sóc thế nào")
    assert "http" not in body["reply"] and "shopee.vn" not in body["reply"]
    assert "Da khô nên dưỡng ẩm đều." in body["reply"]
    assert "grounding:link" in body["warnings"]


def test_web_prompt_forbids_writing_links():
    request = ChatRequest(message_id="m", channel="WEB", channel_owned=True, user_id="u", text="chào shop")
    prompt = system_prompt_for(request)
    assert "gửi link" not in prompt
    assert "không viết đường link" in prompt
