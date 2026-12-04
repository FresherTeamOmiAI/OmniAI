from app.rules.ingredients import check_routine, detect_groups


def test_detects_groups_from_inci():
    assert detect_groups("Aqua, Retinol, Glycolic Acid") == {"retinoid", "aha"}


def test_retinoid_with_bha_conflicts():
    codes = [w.code for w in check_routine("Retinol, Salicylic Acid")]
    assert codes == ["conflict:bha+retinoid"]


def test_no_conflict_for_gentle_routine():
    assert check_routine("Aqua, Glycerin, Ceramide NP, Niacinamide") == []


def test_pregnancy_warning_only_when_pregnant():
    assert check_routine("Retinol") == []
    assert [w.code for w in check_routine("Retinol", pregnant=True)] == ["pregnancy:retinoid"]


# --- T-27.1: rule engine, đủ các cặp xung đột ---

import json  # noqa: E402
from itertools import combinations  # noqa: E402
from pathlib import Path  # noqa: E402

import pytest  # noqa: E402

import app.tools.check_ingredients as tool  # noqa: E402
from app.rules.ingredients import (  # noqa: E402
    CONFLICTS,
    LABELS,
    Item,
    check_items,
    groups_in_inci,
    groups_in_text,
)
from app.tools.check_ingredients import check_ingredients, mentions_ingredients  # noqa: E402
from app.tools.orders import Order, OrderLine  # noqa: E402
from tests.test_search import catalog_rows  # noqa: E402

DATASET = Path(__file__).resolve().parents[2] / "bench" / "datasets" / "ingredients.jsonl"
MEDICAL = ("điều trị", "chữa", "đặc trị")


@pytest.mark.parametrize("pair", sorted(CONFLICTS, key=sorted), ids=lambda pair: "+".join(sorted(pair)))
def test_every_conflict_pair_warns_with_actives_and_split(pair):
    a, b = sorted(pair)
    warnings = check_items([Item(LABELS[a], frozenset({a})), Item(LABELS[b], frozenset({b}))])
    assert [w.code for w in warnings] == [f"conflict:{a}+{b}"]
    message = warnings[0].message
    # T-27.3: nêu đúng 2 hoạt chất và cách tách buổi.
    assert LABELS[a] in message and LABELS[b] in message
    assert "buổi tối" in message and "Cách dùng:" in message
    assert not any(word in message.lower() for word in MEDICAL)


def test_non_conflicting_pairs_are_quiet():
    groups = sorted(LABELS)
    for a, b in combinations(groups, 2):
        if frozenset({a, b}) in CONFLICTS:
            continue
        assert check_items([Item(a, frozenset({a})), Item(b, frozenset({b}))]) == [], (a, b)


def test_inci_matches_exact_names_only():
    assert groups_in_inci("Aqua, Ethylhexyl Salicylate, 3-O-Ethyl Ascorbic Acid, Citric Acid") == set()
    assert groups_in_inci("Aqua, Capryloyl Salicylic Acid, Hydroxypinacolone Retinoate") == {"bha", "retinoid"}


def test_text_keywords_need_word_boundaries():
    assert groups_in_text("dùng retinol cùng AHA") == {"retinoid", "aha"}
    assert groups_in_text("hahaha shop ơi, mình thấy bhaaa") == set()
    assert groups_in_text("Vit C với BPO") == {"vitamin_c", "bpo"}


def test_one_product_with_its_own_combo_is_not_a_conflict():
    both = Item("Toner AHA BHA", frozenset({"aha", "bha"}), is_product=True)
    assert check_items([both]) == []


def test_two_products_with_same_strong_group_warn_duplicate():
    first = Item("Serum A", frozenset({"retinoid"}), is_product=True)
    second = Item("Kem B", frozenset({"retinoid"}), is_product=True)
    assert [w.code for w in check_items([first, second])] == ["duplicate:retinoid"]


def test_product_conflict_names_both_products():
    serum = Item("Serum Retinol X", frozenset({"retinoid"}), is_product=True)
    toner = Item("Toner Glycolic Y", frozenset({"aha"}), is_product=True)
    message = check_items([serum, toner])[0].message
    assert "Toner Glycolic Y có AHA" in message and "Serum Retinol X có retinol" in message


# --- T-27.2: tool check_ingredients, bộ 30 ca xung đột của US-27 (recall 100%) ---


def _cases():
    return [json.loads(line) for line in DATASET.read_text(encoding="utf-8").splitlines() if line.strip()]


def test_dataset_has_thirty_conflict_cases():
    cases = _cases()
    assert sum(1 for case in cases if case["ingredients"]["conflicts"]) == 30
    # T-27.3: ít nhất 10 ca đòi nêu hoạt chất và buổi dùng, ngoài câu cảnh báo chung.
    assert sum(1 for case in cases if len(case["expect"].get("must_contain_all", [])) > 1) >= 10


def test_conflict_recall_is_100_percent_and_no_false_alarm():
    rows = catalog_rows()
    for case in _cases():
        result = check_ingredients(case["text"], rows)
        codes = {w.code for w in result.warnings if w.code.startswith("conflict:")}
        assert codes == set(case["ingredients"]["conflicts"]), (case["id"], codes)
        for needle in case["expect"].get("must_contain_all", []):
            assert any(needle.lower() in w.message.lower() for w in result.warnings), (case["id"], needle)


def test_tool_is_called_only_when_actives_or_combination_mentioned():
    rows = catalog_rows()
    assert mentions_ingredients("retinol dùng sao", rows)
    assert not mentions_ingredients("Kem chống nắng cho da dầu", rows)
    assert not mentions_ingredients("Some By Mi AHA BHA PHA 30 Days Miracle Acne Clear Foam dùng thế nào?", rows)
    assert mentions_ingredients("CeraVe Resurfacing Retinol Serum dùng với toner được không", rows)


def test_purchases_from_all_channels_are_checked(monkeypatch):
    rows = catalog_rows()
    bought = (Order("SHOPEE", "2026-12-01T00:00:00Z", (OrderLine("Glycolic", 1, "ORD-TON-01"),)),)
    monkeypatch.setattr(tool, "fetch_orders", lambda customer_id: (bought, ("SHOPEE",), False))
    result = check_ingredients("Mình đang dùng đồ đã mua, giờ thêm retinol được không?", rows, customer_id=7)
    assert [w.code for w in result.warnings] == ["conflict:aha+retinoid"]
    assert "(bạn đã mua)" in result.warnings[0].message
    # Không hỏi chuyện dùng chung thì không kéo đơn cũ vào.
    assert check_ingredients("retinol dùng buổi nào", rows, customer_id=7).warnings == []


def test_pregnant_customer_naming_retinoid_product_is_warned():
    rows = catalog_rows()
    result = check_ingredients("CeraVe Resurfacing Retinol Serum dùng được không", rows, pregnant=True)
    assert [w.code for w in result.warnings] == ["pregnancy:retinoid"]


# --- T-27.2/T-27.3 trong /chat: cảnh báo tất định đứng đầu, LLM chỉ được giải thích ---


def test_chat_with_two_actives_calls_tool_and_tells_llm(monkeypatch):
    from app.main import provider  # noqa: F401  (StubProvider do conftest đặt)
    from tests.test_api import chat

    monkeypatch.setattr("app.agent.graph.load_search_rows", catalog_rows)
    seen = {}

    def capture(request, system_prompt):
        seen["prompt"] = system_prompt
        return "Dạ bạn tách buổi giúp shop nhé."

    monkeypatch.setattr("app.main.provider.generate", capture)
    body = chat("Mình dùng retinol cùng AHA được không shop?")
    assert "conflict:aha+retinoid" in body["warnings"]
    assert body["reply"].startswith("Lưu ý: retinol (nhóm retinoid) và AHA không nên dùng cùng một buổi")
    assert "Hệ thống đã kiểm thành phần" in seen["prompt"]
    assert "không phủ nhận cảnh báo" in seen["prompt"]


def test_conflict_question_is_not_treated_as_usage_question(monkeypatch):
    from tests.test_api import chat

    monkeypatch.setattr("app.agent.graph.load_search_rows", catalog_rows)
    body = chat("Mình dùng retinol cùng AHA được không shop?")
    assert body["provider"] == "stub"
    assert "gửi giúp shop mã hoặc tên sản phẩm" not in body["reply"]


def test_sample_dataset_cos002_still_gets_irritation_word():
    # bench/datasets/sample.jsonl COS-002 chờ chữ "kích ứng" từ câu cảnh báo tất định.
    warnings = check_routine("Tối nay mình dùng retinol rồi bôi thêm toner glycolic acid được không?")
    assert any("kích ứng" in w.message for w in warnings)
