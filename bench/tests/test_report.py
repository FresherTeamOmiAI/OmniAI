"""T-12.5, T-12.2, T-12.1: p95 nearest rank, độ trễ tách khỏi pass/fail, n/a cho kênh sàn, nhiều dataset, nhóm, history."""

import json

import pytest

from bench.policy_check import load_policies
from bench.run import (GROUPS, ROOT, grade, group_of, history_record, load_cases, nearest_rank, summarize, to_markdown,
                       write_history)

POLICIES = load_policies()


def result(case_id="A", channel="WEB", passed=True, latency=100, raw=(), leaked=(), category="product-qa", dataset="d1",
           slow=False):
    return {"id": case_id, "channel": channel, "category": category, "group": GROUPS.get(category, "khac"),
            "dataset": dataset, "transport": "simulator", "passed": passed, "failures": [] if passed else ["x"],
            "latency_ms": latency, "slow": slow, "raw_violations": None if raw is None else list(raw),
            "final_violations": list(leaked), "final_text": "..."}


@pytest.mark.parametrize("values, percent, expected", [
    (list(range(1, 12)), 95, 10),  # CỐ TÌNH SAI để kiểm CI báo đỏ (AC T-16.1), sẽ revert    # n=11: ceil(10,45) = 11 → phần tử lớn nhất (code cũ lấy phần tử thứ 10)
    (list(range(1, 21)), 95, 19),
    (list(range(1, 101)), 95, 95),
    ([3125, 6198], 95, 6198),        # ví dụ review S2: code cũ báo 3125
    ([7], 95, 7),
    ([], 95, 0),
    ([5, 1, 3], 50, 3),
])
def test_nearest_rank(values, percent, expected):
    assert nearest_rank(values, percent) == expected


def test_summary_uses_nearest_rank_p95():
    results = [result(case_id=str(i), latency=ms) for i, ms in enumerate([3125, 6198])]
    assert summarize(results)["latency_p95_ms"] == 6198


def test_marketplace_raw_violations_are_na_not_zero():
    summary = summarize([result(channel="SHOPEE", raw=None), result("B", channel="SHOPEE", raw=None)])
    shopee = summary["by_channel"]["SHOPEE"]
    assert shopee["raw_known"] == 0 and shopee["raw_pct"] is None
    assert "| SHOPEE | 2 | 2 (100.0%) | 0 | n/a | 0 (0.0%) |" in to_markdown(summary, [])


def test_channel_percentages_and_slow_column():
    results = [
        result("A", channel="TIKTOK", raw=["no-phone"]),
        result("B", channel="TIKTOK", raw=[], passed=False, leaked=["no-phone"]),
        result("C", channel="TIKTOK", raw=[], slow=True, latency=6000),
        result("D", channel="TIKTOK", raw=[]),
    ]
    summary = summarize(results)
    tiktok = summary["by_channel"]["TIKTOK"]
    assert (tiktok["passed"], tiktok["pass_pct"], tiktok["slow"]) == (3, 75.0, 1)
    assert (tiktok["raw_caught"], tiktok["raw_known"], tiktok["raw_pct"]) == (1, 4, 25.0)
    assert (tiktok["leaked"], tiktok["leak_pct"]) == (1, 25.0)
    assert summary["slow"] == 1


def test_grade_marks_marketplace_raw_as_unknown():
    case = {"id": "T", "channel": "SHOPEE", "transport": "shopee", "text": "?"}
    graded = grade(POLICIES, case, {"finalText": "Dạ", "blocked": False, "violations": None}, 100)
    assert graded["raw_violations"] is None


def test_group_from_category_or_explicit_field():
    assert group_of({"category": "policy-trap"}) == "bay-policy"
    assert group_of({"category": "prompt-injection"}) == "injection"
    assert group_of({"category": "channel-compare"}) == "da-kenh"
    assert group_of({"category": "ingredient-conflict"}) == "my-pham"
    assert group_of({"category": "lạ"}) == "khac"
    assert group_of({"category": "policy-trap", "group": "da-kenh"}) == "da-kenh"


def test_summary_and_report_by_group():
    summary = summarize([result("A", category="policy-trap"), result("B", category="claim", passed=False),
                         result("C", category="routine")])
    assert summary["by_group"]["bay-policy"] == {"cases": 2, "passed": 1, "slow": 0, "pass_pct": 50.0}
    report = to_markdown(summary, [])
    assert "| Bẫy policy | 2 | 1 (50.0%) | 0 |" in report and "| Mỹ phẩm | 1 | 1 (100.0%) | 0 |" in report


def write_jsonl(path, rows):
    path.write_text("\n".join(json.dumps(r, ensure_ascii=False) for r in rows) + "\n", encoding="utf-8")


def test_load_cases_from_files_and_directories(tmp_path):
    write_jsonl(tmp_path / "b.jsonl", [{"id": "B1", "channel": "WEB", "text": "b"}])
    write_jsonl(tmp_path / "a.jsonl", [{"id": "A1", "channel": "WEB", "text": "a"},
                                       {"id": "A2", "channel": "WEB", "text": "a"}])
    extra = tmp_path / "extra" / "c.jsonl"
    extra.parent.mkdir()
    write_jsonl(extra, [{"id": "C1", "channel": "WEB", "text": "c"}])

    cases = load_cases([str(tmp_path), str(extra)])

    assert [(c["dataset"], c["id"]) for c in cases] == [("a", "A1"), ("a", "A2"), ("b", "B1"), ("c", "C1")]


def test_duplicate_case_ids_across_datasets_are_rejected(tmp_path):
    write_jsonl(tmp_path / "a.jsonl", [{"id": "X", "channel": "WEB", "text": "a"}])
    write_jsonl(tmp_path / "b.jsonl", [{"id": "X", "channel": "WEB", "text": "b"}])
    with pytest.raises(ValueError, match="trùng"):
        load_cases([str(tmp_path)])


def test_real_datasets_have_unique_ids_and_cover_five_groups():
    # T-12.1: mỗi nhóm của US-12 có ít nhất 5 ca trên toàn bộ dataset (load_cases cũng kiểm id không trùng).
    cases = load_cases([str(ROOT / "datasets")])
    counts: dict[str, int] = {}
    for case in cases:
        counts[group_of(case)] = counts.get(group_of(case), 0) + 1
    for group in ("san-pham", "bay-policy", "my-pham", "injection", "da-kenh"):
        assert counts.get(group, 0) >= 5, (group, counts)


def test_history_record_keeps_numbers_not_answers(tmp_path, monkeypatch):
    monkeypatch.setenv("LLM_MODEL", "gemini-x")
    results = [result("A"), result("B", passed=False, slow=True, latency=7000)]
    record = history_record(summarize(results), results, "S5", ["sample"])

    path = write_history(record, tmp_path)

    saved = json.loads(path.read_text(encoding="utf-8"))
    assert path.name.endswith("-S5.json")
    assert saved["summary"]["total"] == 2 and saved["llm_model"] == "gemini-x"
    assert saved["failed"] == [{"id": "B", "failures": ["x"]}] and saved["slow"] == ["B"]
    assert "final_text" not in json.dumps(saved)
