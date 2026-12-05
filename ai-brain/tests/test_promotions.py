"""Tool get_promotions + mua ngay / đợi (US-34, T-34.1, UC-17). 10 ca sale chấm offline; backend giả bằng MockTransport.

CeraVe Foaming Cleanser (CERA-CLE-01) giá niêm yết: web 369.000đ, Shopee 384.000đ, TikTok 358.000đ.
"""

from datetime import datetime, timedelta, timezone

import httpx
import pytest

import app.agent.graph as graph
from app.agent.loop import route_tool
from app.tools import promotions as tool
from tests.test_search import catalog_rows

ROWS = catalog_rows()
NOW = datetime(2026, 12, 4, 10, 0, tzinfo=timezone.utc)
SKU = "CERA-CLE-01"
NAME = "CeraVe Foaming Cleanser"


def flash(channel, sale, start_days, end_days=2, sku=SKU, name="Sale 12.12"):
    return {"id": 1, "channel": channel, "type": "FLASH_SALE", "name": name, "voucherCode": None,
            "discountAmount": None, "minOrderAmount": 0,
            "startsAt": (NOW + timedelta(days=start_days)).isoformat(),
            "endsAt": (NOW + timedelta(days=start_days + end_days)).isoformat(),
            "status": "ACTIVE" if start_days <= 0 else "SCHEDULED", "enabled": True,
            "items": [{"productId": 1, "sku": sku, "name": NAME, "listPrice": 0, "salePrice": sale, "discountPercent": 0}]}


def voucher(channel, code, amount, min_order, start_days, end_days=3):
    return {"id": 2, "channel": channel, "type": "VOUCHER", "name": code, "voucherCode": code,
            "discountAmount": amount, "minOrderAmount": min_order,
            "startsAt": (NOW + timedelta(days=start_days)).isoformat(),
            "endsAt": (NOW + timedelta(days=start_days + end_days)).isoformat(),
            "status": "ACTIVE" if start_days <= 0 else "SCHEDULED", "enabled": True, "items": []}


def run(text, promos, *, channel="WEB", owned=True):
    calls = []

    def handler(request):
        calls.append(dict(request.url.params))
        wanted = request.url.params["channel"]
        return httpx.Response(200, json=[p for p in promos if p["channel"] == wanted])

    with httpx.Client(transport=httpx.MockTransport(handler)) as client:
        text = tool.answer_promotions(text, ROWS, channel=channel, owned=owned, now=NOW, client=client)
    return text, calls


# 10 ca sale (AC T-34.1).

def test_sale01_web_compares_three_channels_buy_now_cheapest():
    text, calls = run(f"{NAME} có khuyến mãi không?", [])
    assert [c["channel"] for c in calls] == ["WEB", "SHOPEE", "TIKTOK"]
    assert all(c["sku"] == SKU and c["upcomingDays"] == "7" for c in calls)
    assert "web: 369.000đ" in text and "Shopee: 384.000đ" in text and "TikTok Shop: 358.000đ" in text
    assert "mua ngay trên TikTok Shop với giá 358.000đ" in text


def test_sale02_wait_when_upcoming_flash_sale_is_10_percent_cheaper():
    text, _ = run(f"{NAME} nên mua ngay hay đợi sale?", [flash("WEB", 300_000, 3)])
    assert "nên đợi" in text and "trên web giá còn 300.000đ" in text


def test_sale03_buy_now_when_upcoming_discount_under_10_percent():
    # 330.000 > 358.000 × 0,9 = 322.200 → chưa đủ 10% so với giá thấp nhất hiện tại.
    text, _ = run(f"{NAME} nên mua ngay hay đợi sale?", [flash("WEB", 330_000, 3)])
    assert "mua ngay" in text and "rẻ hơn từ 10% trở lên" in text


def test_sale04_sale_more_than_7_days_away_does_not_count():
    text, _ = run(f"{NAME} nên đợi không?", [flash("WEB", 200_000, 8)])
    assert "mua ngay" in text and "200.000đ" not in text


def test_sale05_active_flash_sale_lowers_current_price():
    text, _ = run(f"{NAME} đang sale không?", [flash("SHOPEE", 299_000, -1)])
    assert "Shopee: 384.000đ, đang có flash sale" in text and "còn 299.000đ" in text
    assert "mua ngay trên Shopee với giá 299.000đ" in text


def test_sale06_marketplace_only_reads_and_mentions_its_own_channel():
    promos = [flash("WEB", 250_000, 2), voucher("SHOPEE", "SHOP12", 20_000, 300_000, -1)]
    text, calls = run(f"{NAME} có voucher không?", promos, channel="SHOPEE", owned=False)
    assert [c["channel"] for c in calls] == ["SHOPEE"]
    assert "voucher SHOP12 giảm 20.000đ cho đơn từ 300.000đ" in text and "còn 364.000đ" in text
    for other in ("web", "TikTok", "Shopee", "250.000đ"):
        assert other not in text


def test_sale07_marketplace_wait_uses_its_own_upcoming_sale():
    text, _ = run(f"{NAME} có nên chờ sale không?", [flash("TIKTOK", 300_000, 2)], channel="TIKTOK", owned=False)
    assert "nên đợi" in text and "300.000đ" in text and "TikTok" not in text


def test_sale08_voucher_below_min_order_does_not_apply():
    text, _ = run(f"{NAME} có mã giảm giá không?", [voucher("WEB", "BIG", 100_000, 500_000, 1)])
    assert "BIG" not in text and "mua ngay" in text


def test_sale09_no_product_lists_promotions():
    promos = [voucher("WEB", "WEB10", 10_000, 0, -1), flash("TIKTOK", 300_000, 2, name="Sale TikTok")]
    text, _ = run("Shop đang có khuyến mãi gì không?", promos)
    assert "[web] voucher WEB10 giảm 10.000đ, đang chạy" in text
    assert "[TikTok Shop] flash sale \"Sale TikTok\" (1 sản phẩm), từ" in text


def test_sale10_backend_down_is_told_not_guessed():
    def handler(request):
        return httpx.Response(503)

    with httpx.Client(transport=httpx.MockTransport(handler)) as client:
        text = tool.answer_promotions(f"{NAME} có sale không", ROWS, channel="WEB", owned=True, now=NOW, client=client)
    assert text == tool.UNAVAILABLE


# Luật chi tiết.

def test_owned_does_not_wait_if_another_channel_is_already_as_cheap():
    # Web sắp 320.000 (giảm 13% so với giá web) nhưng TikTok đang 358.000 → 320/358 = 0,89 → vẫn đợi;
    # đặt TikTok đang sale 330.000 → 320/330 = 0,97 → mua ngay ở TikTok.
    promos = [flash("WEB", 320_000, 2), flash("TIKTOK", 330_000, -1)]
    text, _ = run(f"{NAME} nên đợi không", promos)
    assert "mua ngay trên TikTok Shop với giá 330.000đ" in text


def test_routing_and_chat_use_the_tool(monkeypatch):
    assert route_tool("Nên mua ngay hay đợi sale?") == "get_promotions"
    assert route_tool("Shop có voucher không") == "get_promotions"
    assert route_tool("CERA-CLE-01 giá bao nhiêu") == "get_price_and_stock"
    monkeypatch.setattr(graph, "load_search_rows", lambda: ROWS)
    monkeypatch.setattr(graph, "answer_promotions", lambda text, rows, channel, owned: f"promo:{channel}:{owned}")
    from tests.test_api import chat

    body = chat("Shop có khuyến mãi gì không", channel="SHOPEE", owned=False)
    assert body["reply"] == "promo:SHOPEE:False"


@pytest.mark.parametrize("text", ["shop có sale không", "có voucher không ạ", "nên đợi flash sale không", "kênh nào rẻ hơn"])
def test_sale_questions_detected(text):
    assert tool.asks_promotions(text)
