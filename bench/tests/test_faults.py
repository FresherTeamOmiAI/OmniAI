"""Bench adapter dưới lỗi (T-29.3): đếm câu trả lời và chấm tỉ lệ. Không cần server."""
from bench.faults import Outcome, Profile, Summary, report_md, shopee_replies, tiktok_faults, tiktok_replies


def test_tiktok_counts_bot_and_staff_messages_per_conversation():
    # Bot của hub gửi ROBOT (HttpTiktokShopClient), nhân viên gửi CUSTOMER_SERVICE (T-45.3 B-01).
    dump = [
        {"conversation": {"id": "c1"}, "messages": [
            {"sender": {"role": "BUYER"}}, {"sender": {"role": "ROBOT"}}]},
        {"conversation": {"id": "c2"}, "messages": [
            {"sender": {"role": "BUYER"}}, {"sender": {"role": "SYSTEM"}},
            {"sender": {"role": "CUSTOMER_SERVICE"}}, {"sender": {"role": "CUSTOMER_SERVICE"}}]},
        {"conversation": {"id": "c3"}, "messages": [{"sender": {"role": "BUYER"}}]},
    ]
    assert tiktok_replies(dump) == {"c1": 1, "c2": 2, "c3": 0}


def test_shopee_counts_messages_from_shop():
    dump = [{"buyer_id": 7, "messages": [{"from_shop": False}, {"from_shop": True}]}]
    assert shopee_replies(dump) == {"7": 1}


def test_exactly_one_reply_is_ok_zero_is_lost_more_is_duplicate():
    assert Outcome("a", 1).status == "ok"
    assert Outcome("a", 0).status == "lost"
    assert Outcome("a", 3).status == "duplicate"


def test_success_rate_must_reach_99_percent():
    ok = Summary("tiktok", Profile(), [Outcome(str(i), 1) for i in range(100)])
    assert ok.passed and ok.success_rate == 1.0

    one_dup = Summary("tiktok", Profile(), [Outcome(str(i), 1) for i in range(99)] + [Outcome("x", 2)])
    assert one_dup.success_rate == 0.99 and one_dup.passed

    two_bad = Summary("tiktok", Profile(), [Outcome(str(i), 1) for i in range(98)] + [Outcome("x", 2), Outcome("y", 0)])
    assert not two_bad.passed
    d = two_bad.to_dict()
    assert (d["ok"], d["lost"], d["duplicate"]) == (98, 1, 1)
    assert {f["status"] for f in d["failures"]} == {"lost", "duplicate"}
    assert "FAIL" in report_md(two_bad) and "| y | 0 | lost |" in report_md(two_bad)


def test_empty_run_does_not_pass():
    assert not Summary("shopee", Profile(), []).passed


def test_fault_body_matches_simulator_api():
    assert tiktok_faults(Profile(2, 500, 1500)) == {
        "webhook_duplicates": 2, "webhook_delay_ms": 500, "webhook_reorder_ms": 1500}
