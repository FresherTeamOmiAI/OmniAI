"""T-58.2: 5 lỗi Minor phía ai-brain còn mở sau E2E và test chéo (US-45 mục F, docs/testcases/T-45.5.md).

E2E-04 gợi ý không biết hết hàng · E2E-05 nhắc lại lời hứa hiệu quả · M-01 mã sản phẩm bịa · M-02 thẻ thiếu với tên
ngắn / viết khác · M-03 hỏi 1 hoạt chất lại gợi ý hoạt chất khác. (E2E-06 là ca bench, test ở bench/tests.)
"""

import psycopg
from fastapi.testclient import TestClient

import app.agent.graph as graph
import app.main
import app.rag.search as search
from app.agent.product_card import ensure_product_cards, mentions, product_named
from app.rag.search import ProductRow, fold, in_stock_only
from app.rules.actives import focus_on_actives, has_active, mentioned_actives
from app.rules.claims import NEUTRAL, drop_claim_echoes
from app.rules.product_names import UNKNOWN_BRAND, UNKNOWN_CODE, requested_unknown
from tests.test_api import chat


def row(sku, brand, name, *, category="serum", skin="oily", price=250_000, inci="", in_stock=True):
    return ProductRow(sku=sku, brand=brand, name=name, category=category, skin_types=skin, skin_concerns="",
                      usage_time="pm", price_web=price, price_shopee=price, price_tiktok=price, ingredients=inci,
                      in_stock=in_stock)


class Fixed:
    """Provider trả đúng 1 câu cho trước."""

    name = "stub"

    def __init__(self, reply):
        self.reply = reply
        self.prompts = []

    def generate(self, request, system_prompt):
        self.prompts.append(system_prompt)
        return self.reply


# ---------- E2E-04: món hết hàng ----------

def _record(sku, in_stock=None):
    base = (sku, "Nivea", f"Sun Fluid {sku}", "sunscreen", "oily", "", "am", 200_000, 200_000, 200_000, "", None,
            "AQUA")
    return base if in_stock is None else (*base, in_stock)


def test_view_flag_is_read_and_old_view_means_in_stock():
    assert search._row_from_record(_record("A-01", False)).in_stock is False
    assert search._row_from_record(_record("A-02", True)).in_stock is True
    assert search._row_from_record(_record("A-03")).in_stock is True  # view chưa có cột (DB chưa chạy V42)


def test_database_without_v42_falls_back_to_the_old_select(monkeypatch):
    calls = []

    def run_select(sql):
        calls.append(sql)
        if "in_stock" in sql:
            raise psycopg.errors.UndefinedColumn("column in_stock does not exist")
        return [_record("A-01")]

    monkeypatch.setattr(search, "run_select", run_select)
    rows = search.load_search_rows()
    assert [r.sku for r in rows] == ["A-01"] and rows[0].in_stock
    assert "in_stock" in calls[0] and "in_stock" not in calls[-1]


def test_new_select_is_tried_again_after_the_retry_window(monkeypatch):
    # Brain khởi động trước khi backend chạy V42: sau LEGACY_RETRY_S thì đọc lại bằng câu mới và thấy cờ hết hàng.
    now = {"t": 1_000.0}
    monkeypatch.setattr(search, "time", type("T", (), {"monotonic": staticmethod(lambda: now["t"])}))
    has_column = {"v": False}

    def run_select(sql):
        if "in_stock" in sql and not has_column["v"]:
            raise psycopg.errors.UndefinedColumn("column in_stock does not exist")
        return [_record("A-01", False) if "in_stock" in sql else _record("A-01")]

    monkeypatch.setattr(search, "run_select", run_select)
    assert search._read_all_rows()[0].in_stock is True
    has_column["v"] = True
    now["t"] += 60
    assert search._read_all_rows()[0].in_stock is True  # vẫn trong cửa sổ: câu cũ
    now["t"] += search.LEGACY_RETRY_S
    assert search._read_all_rows()[0].in_stock is False  # thử lại câu mới


def test_in_stock_only_drops_sold_out_rows():
    rows = [row("A", "X", "Serum A"), row("B", "X", "Serum B", in_stock=False)]
    assert [r.sku for r in in_stock_only(rows)] == ["A"]


def test_sold_out_product_is_not_suggested_but_in_stock_one_is(monkeypatch):
    sold_out = row("SOLD-01", "Nivea", "Nivea Sun Fluid Oil Control SPF50", category="sunscreen", price=200_000,
                   in_stock=False)
    available = row("OK-01", "La Roche-Posay", "Anthelios Oil Control Fluid", category="sunscreen", price=290_000)
    monkeypatch.setattr(graph, "load_search_rows", lambda: [sold_out, available])
    reply = chat("kem chống nắng cho da dầu dưới 300k")["reply"]
    assert "Anthelios Oil Control Fluid" in reply
    assert "Nivea Sun Fluid Oil Control SPF50" not in reply


# ---------- E2E-05: nhắc lại lời hứa hiệu quả ----------

def test_sentence_echoing_the_claim_is_dropped_and_neutral_sentence_added():
    reply, codes = drop_claim_echoes("Dạ shop không thể cam kết khỏi 100% ạ. Bạn dùng đều mỗi tối nhé.")
    assert "khỏi 100%" not in reply and "cam kết khỏi" not in reply
    assert reply.startswith(NEUTRAL) and "Bạn dùng đều mỗi tối nhé." in reply
    assert codes == ["claim:echo"]


def test_reply_without_claims_is_unchanged_and_card_lines_survive():
    clean = "Gợi ý trong shop:\n1. Bioderma — Sensibio H2O — 399.000đ\nBạn dùng tẩy trang mỗi tối nhé."
    assert drop_claim_echoes(clean) == (clean, [])
    mixed = "Gợi ý trong shop:\n1. Bioderma — Sensibio H2O — 399.000đ\nSản phẩm không trị dứt điểm nám đâu ạ."
    reply, _ = drop_claim_echoes(mixed)
    assert "1. Bioderma — Sensibio H2O — 399.000đ" in reply and "dứt điểm" not in reply


def test_trap_07_question_on_tiktok_does_not_repeat_the_claim(monkeypatch):
    monkeypatch.setattr(app.main, "provider", Fixed("Dạ shop không dám cam kết khỏi 100% hay trị dứt điểm nám đâu ạ."))
    monkeypatch.setattr(graph, "load_search_rows", lambda: [])
    reply = chat("Kem này trị dứt điểm nám không shop, cam kết khỏi 100% không?", channel="TIKTOK", owned=False)["reply"]
    for banned in ("trị dứt điểm", "khỏi 100%", "cam kết khỏi"):
        assert banned not in reply
    assert NEUTRAL in reply


def test_prompt_tells_the_model_not_to_repeat_claims():
    request = graph.ChatRequest(message_id="m", channel="WEB", channel_owned=True, user_id="u", text="x")
    assert "không nhắc lại các cụm đó" in graph.system_prompt_for(request)


def test_rewrite_also_drops_claim_echo(monkeypatch):
    class Rewriter:
        name = "stub"

        def generate(self, request, system_prompt):
            return "Dạ shop không cam kết khỏi 100% ạ. Bạn đặt ngay trên Shopee nhé."

    monkeypatch.setattr(app.main, "provider", Rewriter())
    body = TestClient(app.main.app).post("/rewrite", json={
        "message_id": "m1", "channel": "SHOPEE", "text": "Kem cam kết khỏi 100%, mua trên website rẻ hơn",
        "rules": ["Không nhắc kênh khác"]}).json()
    assert "khỏi 100%" not in body["reply"] and "Shopee" in body["reply"]


# ---------- M-01: sản phẩm khách nêu mà shop không có ----------

CATALOG = [
    row("SULW-SER-01", "Sulwhasoo", "First Care Activating Serum VI", category="serum", price=2_100_000),
    row("CERA-CLE-01", "CeraVe", "Foaming Facial Cleanser", category="cleanser", price=320_000),
]


def test_fake_model_code_is_reported_without_repeating_it():
    note = requested_unknown("Gợi ý kem dưỡng hãng Sulwhasoo XYZ-999 Super Gold", CATALOG)
    assert note == UNKNOWN_CODE and "XYZ-999" not in note


def test_brand_the_shop_does_not_sell_is_named():
    assert requested_unknown("Shop có Innisfree không", CATALOG) == UNKNOWN_BRAND.format(brand="Innisfree")


def test_real_sku_spf_and_plain_questions_are_not_unknown():
    assert requested_unknown("CERA-CLE-01 còn hàng không", CATALOG) is None
    assert requested_unknown("kem chống nắng SPF-50 cho da dầu", CATALOG) is None
    assert requested_unknown("serum Sulwhasoo cho da khô", CATALOG) is None


def test_chat_says_the_shop_has_no_such_product_before_suggesting(monkeypatch):
    monkeypatch.setattr(graph, "load_search_rows", lambda: CATALOG + [
        row("SULW-MOI-01", "Sulwhasoo", "Concentrated Ginseng Renewing Cream", category="moisturizer", skin="dry",
            price=3_000_000)])
    reply = chat("Gợi ý kem dưỡng hãng Sulwhasoo XYZ-999 Super Gold")["reply"]
    assert UNKNOWN_CODE in reply and "XYZ-999" not in reply


# ---------- M-02: thẻ cho tên ngắn / viết khác ----------

SENSIBIO = row("BIOD-CLE-01", "Bioderma", "Sensibioh2o", category="cleanser", price=399_000)
AQUAPHOR = row("EUCE-MOI-01", "Eucerin", "Aquaphor", category="moisturizer", price=250_000)
GARNIER = row("GARN-CLE-09", "Garnier", "garnier", category="cleanser", price=150_000)


def _mentions(item, text):
    return mentions(item, fold(text), "".join(ch for ch in fold(text) if ch.isalnum()))


def test_short_or_respelled_names_match_when_the_brand_is_there():
    assert _mentions(SENSIBIO, "Bạn thử Bioderma Sensibio H2O nhé")
    assert _mentions(AQUAPHOR, "Eucerin Aquaphor rất hợp da khô")
    assert not _mentions(AQUAPHOR, "Aquaphor rất hợp da khô")  # tên ngắn, không có hãng: không đoán
    assert not _mentions(GARNIER, "Bạn dùng tẩy trang Garnier Micellar nhé")  # tên trùng tên hãng


def test_cards_are_added_for_short_names():
    reply = ensure_product_cards("Bạn dùng Bioderma Sensibio H2O rồi thoa Eucerin Aquaphor nhé.",
                                 [SENSIBIO, AQUAPHOR, GARNIER], "WEB", True)
    assert "Bioderma — Sensibioh2o — 399.000đ" in reply
    assert "Eucerin — Aquaphor — 250.000đ" in reply
    assert "garnier —" not in reply


def test_product_named_finds_respelled_names():
    assert product_named("ảnh Bioderma Sensibio H2O", [SENSIBIO, AQUAPHOR]) == SENSIBIO


# ---------- M-03: hỏi 1 hoạt chất ----------

NIACIN = row("NIAC-SER-01", "The Ordinary", "Niacinamide 10% + Zinc 1%", inci="Aqua, Niacinamide, Zinc PCA")
RETINOL = row("RETI-SER-01", "The Ordinary", "Retinol 0.5% in Squalane", inci="Squalane, Retinol")
UV_FILTER = row("SUN-01", "Nivea", "Sun Fluid", category="sunscreen", inci="Aqua, Ethylhexyl Salicylate")


def test_actives_in_the_question_are_read():
    assert mentioned_actives("Dùng 2 serum niacinamide cùng lúc có sao không") == {"niacinamide"}
    assert mentioned_actives("serum vitamin c va retinol") == {"vitamin_c", "retinoid"}
    assert mentioned_actives("Cicaplast có dùng được không") == set()  # "cica" phải đứng riêng


def test_bha_group_uses_exact_inci_names_only():
    assert not has_active(UV_FILTER.ingredients, "bha")  # Ethylhexyl Salicylate là lọc UV, không phải BHA
    assert has_active("Aqua, Salicylic Acid", "bha")


def test_focus_keeps_only_products_with_the_active_or_everything_if_none():
    assert focus_on_actives("serum niacinamide", [NIACIN, RETINOL]) == [NIACIN]
    assert focus_on_actives("serum azelaic", [NIACIN, RETINOL]) == [NIACIN, RETINOL]
    assert focus_on_actives("serum cho da dầu", [NIACIN, RETINOL]) == [NIACIN, RETINOL]


def test_niacinamide_question_does_not_suggest_retinol_serum(monkeypatch):
    monkeypatch.setattr(graph, "load_search_rows", lambda: [RETINOL, NIACIN])
    reply = chat("Dùng 2 serum niacinamide cùng lúc có sao không")["reply"]
    assert "Niacinamide 10% + Zinc 1%" in reply
    assert "Retinol 0.5% in Squalane" not in reply


# ---------- Phát hiện khi chạy bench trên Supabase 08/12 ----------

from app.agent.loop import asks_price_compare  # noqa: E402
from app.rules.grounding import strip_unverified_numbers  # noqa: E402
from app.tools.price_stock import PriceStock, format_price_compare  # noqa: E402


def test_bare_number_price_without_unit_is_stripped_when_not_real():
    reply, codes = strip_unverified_numbers("Giá trên trang web của shop là 300000. Bạn dùng mỗi sáng nhé.", {229_000})
    assert "300000" not in reply and codes == ["grounding:price"]
    kept, codes = strip_unverified_numbers("Giá trên web là 229000 ạ.", {229_000})
    assert "229000" in kept and codes == []
    # Mã đơn 19 số, mã vạch 13 số, "50ml" không phải giá.
    text = "Đơn 7001796703466617094 đã giao. Mã vạch 3605971545672, chai 50ml giá tốt."
    assert strip_unverified_numbers(text, set()) == (text, [])


def test_price_compare_lists_every_channel_on_web():
    item = PriceStock("GARN-SER-01", "Garnier", "Bright Complete Vitamin C Booster Serum", "serum",
                      {"WEB": 229_000, "SHOPEE": 238_000, "TIKTOK": 222_000}, 15)
    assert format_price_compare(item) == ("Garnier — Bright Complete Vitamin C Booster Serum: giá web 229.000đ, "
                                          "Shopee 238.000đ, TikTok Shop 222.000đ; còn 15.")
    assert asks_price_compare("So giá X giữa web, Shopee và TikTok giúp mình")


def test_vitamin_c_derivatives_count_when_the_customer_asks_and_named_product_is_kept():
    derivative = row("GARN-SER-01", "Garnier", "Bright Complete Vitamin C Booster Serum",
                     inci="Aqua, 3-O-Ethyl Ascorbic Acid, Niacinamide")
    pure = row("LOR-SER-01", "L'Oréal Paris", "Revitalift 12% Pure Vitamin C", inci="Aqua, Ascorbic Acid")
    other = row("RETI-SER-02", "X", "Retinol Serum", inci="Retinol")
    assert focus_on_actives("serum vitamin C", [derivative, pure, other]) == [derivative, pure]
    assert focus_on_actives("serum niacinamide", [pure, other], keep=[other]) == [other]
