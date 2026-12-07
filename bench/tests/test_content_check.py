"""T-54.4: 10+ ca nội dung đẩy ra sàn, chấm offline bằng cùng luật hub dùng."""

from bench.content_check import check, load_cases
from bench.run import ROOT, load_cases as load_chat_cases


def test_every_content_case_matches_its_expected_rules():
    results = check(load_cases())
    assert len(results) >= 10
    assert [r for r in results if not r["passed"]] == []


def test_content_cases_are_not_sent_as_chat():
    # datasets/content/ nằm trong thư mục con: `--dataset datasets` của bench chat không đọc nhầm.
    ids = {c["id"] for c in load_chat_cases([str(ROOT / "datasets")])}
    assert not any(i.startswith("CONT-") for i in ids)
