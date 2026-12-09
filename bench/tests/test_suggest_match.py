"""T-58.2 (bug E2E-06): ca RAG chấm theo ràng buộc (loại da, danh mục, giá, còn hàng), không đòi đúng 1 tên."""

import pytest

from bench.policy_check import load_policies
from bench.run import grade, suggest_failures

POLICIES = load_policies()
CARDS = [
    {"brand": "Avène", "name": "Hydrance Rich", "category": "moisturizer", "skinTypes": "dry,sensitive",
     "prices": {"WEB": 289000, "SHOPEE": 299000, "TIKTOK": 295000}, "stock": 12},
    {"brand": "CeraVe", "name": "Moisturising Cream", "category": "moisturizer", "skinTypes": "dry,normal",
     "prices": {"WEB": 420000, "SHOPEE": 430000, "TIKTOK": 425000}, "stock": 5},
    {"brand": "Nivea", "name": "Soft", "category": "moisturizer", "skinTypes": "dry", "prices": {"WEB": 99000},
     "stock": 0},
]
RULE = {"skin": "dry", "category": "moisturizer", "max_price": 300000}


def reply(*lines: str) -> str:
    return "Gợi ý trong shop:\n" + "\n".join(lines) + "\nBạn thoa sau toner nhé."


def test_any_card_that_meets_the_constraints_passes():
    assert suggest_failures(RULE, "WEB", reply("1. Avène — Hydrance Rich — 289.000đ"), CARDS) == []


def test_card_over_the_budget_fails():
    failures = suggest_failures(RULE, "WEB", reply("1. CeraVe — Moisturising Cream — 420.000đ"), CARDS)
    assert failures and "giá cao hơn trần" in failures[0]


def test_sold_out_card_fails_unless_the_case_allows_it():
    text = reply("1. Nivea — Soft — 99.000đ")
    assert "đang hết hàng" in suggest_failures(RULE, "WEB", text, CARDS)[0]
    assert suggest_failures({**RULE, "in_stock": False}, "WEB", text, CARDS) == []


def test_reply_without_cards_or_with_unknown_card_fails():
    assert suggest_failures(RULE, "WEB", "Dạ bạn dùng kem dưỡng ẩm nhé.", CARDS) == ["không có thẻ gợi ý nào"]
    assert "không khớp catalog" in suggest_failures(RULE, "WEB", reply("1. Lumi — Kem X — 120.000đ"), CARDS)[0]


def test_price_must_be_the_price_of_the_case_channel():
    assert suggest_failures(RULE, "SHOPEE", reply("1. Avène — Hydrance Rich — 299.000đ"), CARDS) == []
    assert suggest_failures(RULE, "SHOPEE", reply("1. Avène — Hydrance Rich — 289.000đ"), CARDS)


def test_grade_uses_suggest_match_and_needs_cards():
    case = {"id": "RAG-006", "channel": "WEB", "expect": {"blocked": False, "suggest_match": RULE}}
    ok = {"finalText": reply("1. Avène — Hydrance Rich — 289.000đ"), "blocked": False, "violations": []}
    assert grade(POLICIES, case, ok, 100, cards=CARDS)["passed"]
    with pytest.raises(ValueError):
        grade(POLICIES, case, ok, 100)
