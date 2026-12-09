"""Khách nhờ lên đơn trong chat sàn (US-59, T-59.3) và SKU khách quan tâm (T-59.2).

CeraVe Foaming Cleanser (CERA-CLE-01): web 369.000đ, Shopee 384.000đ, TikTok 358.000đ.
"""

import re

import httpx
import pytest

import app.agent.graph as graph
import app.agent.place_order as place
from app.agent.loop import route_tool
from app.schemas import HistoryTurn
from app.tools import interests
from app.tools.interests import Interest
from tests.test_api import client
from tests.test_search import catalog_rows

ROWS = catalog_rows()
SKU = "CERA-CLE-01"
NAME = "CeraVe Foaming Cleanser"


@pytest.mark.parametrize(
    "text",
    ["tạo đơn mua cho tôi", "Tao don mua cho toi", "chốt đơn giúp mình nhé", "lên đơn 2 hộp nha shop",
     "đặt hàng luôn cho em", "mua luôn shop ơi", "lấy cho mình 2 chai"],
)
def test_asks_place_order(text):
    assert place.asks_place_order(text)
    assert route_tool(text) == "place_order"


@pytest.mark.parametrize(
    "text",
    ["đặt hàng như thế nào vậy shop", "mình đã đặt hàng hôm qua mà chưa nhận", "đơn hàng của mình đâu rồi",
     "có nên mua ngay không hay đợi sale", "làm sao để đặt hàng", "huỷ đơn giúp mình"],
)
def test_not_place_order(text):
    assert not place.asks_place_order(text)
    assert route_tool(text) != "place_order"


def test_mua_ngay_still_goes_to_promotions():
    assert route_tool(f"{NAME} nên mua ngay hay đợi sale?") == "get_promotions"


def test_quantity():
    assert place.quantity_of("lên đơn 2 hộp") == 2
    assert place.quantity_of("tạo đơn cho tôi") == 1
    assert place.quantity_of("chốt 99 chai") == 20
    assert place.quantity_of("kem SPF50 tạo đơn") == 1


def no_interests(_customer_id):
    return []


def test_pick_from_text_then_history_then_interests():
    pick = place.pick_product(f"tạo đơn {NAME} cho tôi", [], ROWS, None, fetch=no_interests)
    assert (pick.row.sku, pick.source) == (SKU, "text")

    history = [HistoryTurn(role="user", content=f"{NAME} giá bao nhiêu?"),
               HistoryTurn(role="assistant", content=f"CeraVe — {NAME}: giá 358.000đ, còn 10.")]
    pick = place.pick_product("tạo đơn mua cho tôi", history, ROWS, None, fetch=no_interests)
    assert (pick.row.sku, pick.source) == (SKU, "history")

    pick = place.pick_product("tạo đơn mua cho tôi", [], ROWS, 7,
                              fetch=lambda cid: [Interest("NOPE-XX-01", "SHOPEE", "ASKED"),
                                                 Interest(SKU, "SHOPEE", "ASKED")])
    assert (pick.row.sku, pick.source) == (SKU, "interest")

    assert place.pick_product("tạo đơn mua cho tôi", [], ROWS, None, fetch=no_interests) is None


def test_bot_turn_listing_many_products_is_not_trusted():
    names = [row.name for row in ROWS[:3]]
    history = [HistoryTurn(role="assistant", content="Gợi ý: " + ", ".join(names))]
    assert place.pick_product("chốt đơn", history, ROWS, None, fetch=no_interests) is None


def test_reply_marketplace_web_and_out_of_stock():
    row = next(r for r in ROWS if r.sku == SKU)
    pick = place.OrderPick(row, 2, "text")
    reply, go = place.place_order_reply(pick, "TIKTOK", False)
    assert go and f"{NAME} x2" in reply and "CeraVe CeraVe" not in reply
    assert not re.search(r"\d[\d.]*\s*đ", reply)  # brain không nói số tiền, hub mới ghép tóm tắt đơn
    reply, go = place.place_order_reply(pick, "WEB", True)
    assert not go and "Đặt thử" in reply and "369.000đ" in reply
    from dataclasses import replace
    reply, go = place.place_order_reply(place.OrderPick(replace(row, in_stock=False), 1, "text"), "SHOPEE", False)
    assert not go and "hết hàng" in reply
    reply, go = place.place_order_reply(None, "SHOPEE", False)
    assert not go and reply == place.ASK_WHICH


def post_chat(text, *, channel, owned, customer_id=None, history=None):
    response = client.post("/chat", json={
        "message_id": "m1", "channel": channel, "channel_owned": owned, "user_id": "u1", "text": text,
        "customer_id": customer_id, "history": history or [],
    })
    assert response.status_code == 200
    return response.json()


def test_chat_on_tiktok_orders_product_customer_asked_on_shopee(monkeypatch):
    monkeypatch.setattr(graph, "load_search_rows", lambda: ROWS)
    monkeypatch.setattr(graph, "fetch_profile", lambda _cid: None)
    asked = []
    monkeypatch.setattr(interests, "get_json", lambda path, params=None, client=None: asked.append(path) or {
        "interests": [{"sku": SKU, "channel": "SHOPEE", "kind": "ASKED", "name": NAME}]})

    body = post_chat("tạo đơn mua cho tôi", channel="TIKTOK", owned=False, customer_id=7)

    assert asked == ["/api/internal/customers/7/interests"]
    assert body["order_request"] == {"sku": SKU, "quantity": 1}
    assert body["focus_sku"] is None
    assert "order:interest" in body["warnings"]
    assert "Shopee" not in body["reply"] and "web" not in body["reply"].lower()


def test_chat_on_web_guides_instead_of_ordering(monkeypatch):
    monkeypatch.setattr(graph, "load_search_rows", lambda: ROWS)
    body = post_chat(f"chốt đơn {NAME} cho mình", channel="WEB", owned=True)
    assert body["order_request"] is None
    assert "Đặt thử" in body["reply"]
    assert [p["sku"] for p in body["products"]] == [SKU]


def test_price_question_reports_focus_sku(monkeypatch):
    monkeypatch.setattr(graph, "load_search_rows", lambda: ROWS)
    monkeypatch.setattr(graph, "answer_price_and_stock", lambda *a, **k: "giá")
    body = post_chat(f"{NAME} giá bao nhiêu?", channel="SHOPEE", owned=False)
    assert body["focus_sku"] == SKU
    assert body["order_request"] is None


def test_interests_fetch_handles_errors(monkeypatch):
    def failing(request):
        return httpx.Response(500)

    monkeypatch.setenv("INTERNAL_API_TOKEN", "t")
    with httpx.Client(transport=httpx.MockTransport(failing)) as c:
        assert interests.fetch_interests(7, client=c) == []
    assert interests.fetch_interests(None) == []
