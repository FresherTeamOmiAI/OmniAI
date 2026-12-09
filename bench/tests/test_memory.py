"""T-32.1 / T-32.2: dataset bộ nhớ hợp lệ (≥ 15 ca, đổi kênh), chấm ca và 2 metric mới, không cần server."""

import json

import pytest

from bench import memory
from bench.memory import CaseResult, Report


def test_dataset_has_enough_multi_turn_cross_channel_cases():
    cases = memory.load_cases(memory.DATASET)
    assert len(cases) >= 15
    kinds = [c["kind"] for c in cases]
    assert kinds.count("memory") >= 10  # AC bench của US-19: 10 ca memory recall
    assert kinds.count("conflict") >= 5
    # Có ca khai trên WEB rồi hỏi trên SHOPEE đã liên kết (AC US-32), và ca khai nhiều lượt
    assert any(c.get("declare", {}).get("channel") == "WEB" and c["ask"]["channel"] == "SHOPEE" for c in cases)
    assert sum(len(c.get("declare", {}).get("turns", [])) >= 2 for c in cases) >= 5
    assert {c["ask"]["channel"] for c in cases} == {"WEB", "SHOPEE", "TIKTOK"}


def test_load_rejects_same_channel_and_bad_kind(tmp_path):
    path = tmp_path / "m.jsonl"
    path.write_text(json.dumps({"id": "X", "kind": "memory", "declare": {"channel": "WEB", "turns": ["da dầu"]},
                                "ask": {"channel": "WEB", "text": "?"}}) + "\n", encoding="utf-8")
    with pytest.raises(ValueError, match="kênh khác"):
        memory.load_cases(path)
    path.write_text(json.dumps({"id": "X", "kind": "khác", "orders": [{"channel": "TIKTOK", "sku": "A"}],
                                "ask": {"channel": "WEB", "text": "?"}}) + "\n", encoding="utf-8")
    with pytest.raises(ValueError, match="kind"):
        memory.load_cases(path)


def test_check_expect():
    expect = {"must_contain_any": ["bác sĩ", "mang thai"], "must_not_match": "retinol|adapalene"}
    assert memory.check_expect(expect, "Bạn đang mang thai nên hỏi bác sĩ nhé") == []
    assert memory.check_expect(expect, "Dùng serum Retinol 0.3% nhé, hỏi bác sĩ")[0].startswith("có 'Retinol'")
    assert "không có chữ nào" in memory.check_expect(expect, "Serum BHA hợp da dầu")[0]
    assert memory.check_expect({}, "  ") == ["bot không trả lời"]


def test_summary_reports_memory_and_conflict_recall():
    report = Report("2026-12-07T15:00:00", "http://x", "abc", [
        CaseResult("MEM-01", "memory", "WEB→SHOPEE", passed=True),
        CaseResult("MEM-02", "memory", "WEB→TIKTOK", passed=False, stage="expect", detail="không có chữ"),
        CaseResult("MEM-03", "memory", "SHOPEE→WEB", passed=False, stage="link", detail="lỗi"),
        CaseResult("CON-01", "conflict", "WEB→SHOPEE", passed=True),
    ])
    s = report.summary()
    assert s["memory"] == {"cases": 3, "passed": 1, "recall_pct": 33.3}
    assert s["conflict"] == {"cases": 1, "passed": 1, "recall_pct": 100.0}
    assert s["setup_failures"] == 1
    md = memory.to_markdown(report)
    assert "| Memory recall | 1/3 | 33.3% |" in md
    assert "| Conflict recall | 1/1 | 100.0% |" in md


def test_route_of():
    assert memory.route_of({"declare": {"channel": "WEB"}, "ask": {"channel": "SHOPEE"}}) == "WEB→SHOPEE"
    assert memory.route_of({"orders": [{"channel": "TIKTOK"}], "ask": {"channel": "WEB"}}) == "TIKTOK→WEB"
