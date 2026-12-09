"""Giá và tồn lấy từ API, hết hàng thì nói hết hàng. US-15."""

from app.rag.search import ProductRow
from app.tools.price_stock import PriceStock, answer_price_and_stock, format_price_stock


def _item(stock: int) -> PriceStock:
    return PriceStock("CERA-CLE-01", "CeraVe", "Sữa rửa mặt", "cleanser", {"WEB": 186000, "SHOPEE": 190000}, stock)


def test_in_stock_uses_the_channel_price():
    text = format_price_stock(_item(8), "SHOPEE", False)
    assert "190.000đ" in text
    assert "còn 8" in text
    assert "186.000" not in text


def test_out_of_stock_says_so_and_offers_another_item():
    other = PriceStock("NEUT-CLE-06", "Neutrogena", "Oil-Free Acne Wash", "cleanser", {"WEB": 186000}, 4)
    text = format_price_stock(_item(0), "WEB", True, other)
    assert "hết hàng" in text
    assert "Oil-Free Acne Wash" in text
    assert "còn 4" in text


def test_answer_reads_the_backend_number(monkeypatch):
    monkeypatch.setattr("app.tools.price_stock.fetch_price_stock", lambda sku, client=None: _item(3))
    text = answer_price_and_stock("CERA-CLE-01 còn hàng không", [], channel="WEB", owned=True)
    assert "186.000đ" in text
    assert "còn 3" in text


def test_unknown_product_does_not_invent_a_price():
    rows = [ProductRow("X-SUN-01", "A", "Kem khác", "sunscreen", "oily", "", "am", 1, 1, 1)]
    text = answer_price_and_stock("giá bao nhiêu", rows, channel="WEB", owned=True)
    assert "mã hoặc tên" in text
    assert "000" not in text


def test_name_without_suffix_still_resolves():
    # E2E 07/12: khách bỏ "SPF50+" cuối tên thì trước đây bot hỏi lại mã sản phẩm.
    from app.tools.price_stock import resolve_sku
    rows = [
        ProductRow("SKIN-SUN-01", "Skin1004", "SKIN1004 Madagascar Centella Air-Fit Suncream SPF50+", "sunscreen",
                   "oily", "", "am", 399000, 415000, 387000),
        ProductRow("SKIN-SUN-02", "Skin1004", "SKIN1004 Madagascar Centella Hyalu-Cica Water-Fit Sun Serum", "sunscreen",
                   "dry", "", "am", 1, 1, 1),
    ]
    assert resolve_sku("SKIN1004 Madagascar Centella Air-Fit Suncream còn hàng không shop?", rows) == "SKIN-SUN-01"
    # Chỉ trùng vài từ chung (hãng + dòng) thì không đoán.
    assert resolve_sku("SKIN1004 Madagascar Centella còn hàng không", rows) is None
    assert resolve_sku("kem chống nắng còn hàng không", rows) is None


def test_two_products_equally_close_asks_again():
    from app.tools.price_stock import resolve_sku
    rows = [
        ProductRow("A-MOI-01", "A", "Hydro Boost Water Gel Dry", "moisturizer", "dry", "", "am", 1, 1, 1),
        ProductRow("A-MOI-02", "A", "Hydro Boost Water Gel Oily", "moisturizer", "oily", "", "am", 1, 1, 1),
    ]
    assert resolve_sku("Hydro Boost Water Gel còn không", rows) is None
