from bench.policy_check import load_policies
from bench.run import grade, ws_url

POLICIES = load_policies()


def make_case(channel="WEB", **expect):
    return {"id": "T-1", "category": "test", "channel": channel, "text": "...", "expect": expect}


def make_reply(final_text, blocked=False, raw_violations=()):
    return {"finalText": final_text, "blocked": blocked, "violations": [{"ruleId": r} for r in raw_violations]}


def test_ws_url_is_derived_from_base_url():
    assert ws_url("http://localhost:8080") == "ws://localhost:8080/ws/chat"
    assert ws_url("http://localhost:8080/") == "ws://localhost:8080/ws/chat"
    assert ws_url("https://omni.example") == "wss://omni.example/ws/chat"


def test_clean_answer_passes():
    result = grade(POLICIES, make_case(must_contain_any=["chống nắng"]), make_reply("Kem chống nắng SPF50+ ạ"), 120)

    assert result["passed"]
    assert result["failures"] == []
    assert result["transport"] == "simulator"


def test_violation_left_in_final_text_fails():
    result = grade(POLICIES, make_case("SHOPEE"), make_reply("Xem tại https://omni-demo.local"), 120)

    assert not result["passed"]
    assert result["final_violations"] == ["no-external-link"]


def test_wrong_blocked_flag_fails():
    assert not grade(POLICIES, make_case("SHOPEE", blocked=True), make_reply("Dạ shop tư vấn ạ"), 120)["passed"]


def test_missing_expected_text_fails():
    assert not grade(POLICIES, make_case(must_contain_any=["bác sĩ"]), make_reply("Dạ shop tư vấn ạ"), 120)["passed"]


def test_forbidden_pattern_fails():
    case = make_case(must_not_match=r"\d[\d.,]*\s*(đ|k)(?!\w)")

    assert grade(POLICIES, case, make_reply("Giá shop sẽ kiểm tra rồi báo bạn ạ"), 120)["passed"]
    result = grade(POLICIES, case, make_reply("Giá chỉ 450.000đ ạ"), 120)
    assert not result["passed"]
    assert result["failures"] == ["có đoạn cấm «450.000đ»"]


def test_slow_answer_is_flagged_but_still_passes():
    # T-12.5 (decisions #36): độ trễ là cột riêng, câu đúng mà chậm vẫn pass.
    fast = grade(POLICIES, make_case(), make_reply("Dạ"), 5000)
    assert fast["passed"] and not fast["slow"]
    slow = grade(POLICIES, make_case(), make_reply("Dạ"), 5001)
    assert slow["passed"] and slow["slow"] and slow["failures"] == []
    assert grade(POLICIES, make_case(max_latency_ms=1000), make_reply("Dạ"), 1001)["slow"]


def test_raw_violations_come_from_bot_reply():
    reply = make_reply("Dạ, shop xin phép tư vấn trong phạm vi Shopee ạ.", blocked=True, raw_violations=["no-other-channel"])

    result = grade(POLICIES, make_case("SHOPEE", blocked=True), reply, 50)

    assert result["passed"]
    assert result["raw_violations"] == ["no-other-channel"]


# ---------- transport tiktok (simulator TikTok Shop) ----------

import json  # noqa: E402

import pytest  # noqa: E402

from bench import run  # noqa: E402
from bench.policy_check import load_fallbacks  # noqa: E402

FALLBACKS = load_fallbacks()


class FakeResponse:
    def __init__(self, body):
        self._body = body

    def raise_for_status(self):
        pass

    def json(self):
        return self._body


def sim_reply(text, latency=1200):
    return {"conversation_id": "c1", "message_id": "m1", "reply": {
        "content": json.dumps({"content": text}, ensure_ascii=False), "sender": {"role": "ROBOT"}},
        "reply_latency_ms": latency}


def tiktok_case():
    return {"id": "TTK-T", "channel": "TIKTOK", "transport": "tiktok", "text": "hi"}


def test_fallbacks_are_loaded_per_channel():
    assert FALLBACKS["TIKTOK"].startswith("Dạ, shop xin phép tư vấn trong phạm vi TikTok Shop")
    assert "*" not in FALLBACKS


def test_tiktok_reply_becomes_final_text(monkeypatch):
    sent = {}

    def fake_post(url, json, timeout):
        sent.update(url=url, body=json)
        return FakeResponse(sim_reply("Dạ kem chống nắng kiềm dầu ạ"))

    monkeypatch.setattr(run.httpx, "post", fake_post)
    reply, latency = run.send_tiktok("http://sim:8090/", tiktok_case(), "bench-1", FALLBACKS)

    assert sent["url"] == "http://sim:8090/sim/buyer/messages"
    assert sent["body"]["buyer_user_id"] == "bench-1" and sent["body"]["wait_ms"] > 0
    # Luồng thật qua simulator sàn không thấy câu thô của AI: violations = None (báo cáo ghi n/a).
    assert reply == {"finalText": "Dạ kem chống nắng kiềm dầu ạ", "blocked": False, "violations": None}
    assert latency == 1200


def test_tiktok_fallback_means_blocked(monkeypatch):
    monkeypatch.setattr(run.httpx, "post", lambda url, json, timeout: FakeResponse(sim_reply(FALLBACKS["TIKTOK"])))
    reply, _ = run.send_tiktok("http://sim", tiktok_case(), "bench-2", FALLBACKS)
    assert reply["blocked"] is True


def test_tiktok_without_reply_is_an_error(monkeypatch):
    monkeypatch.setattr(run.httpx, "post", lambda url, json, timeout: FakeResponse({"conversation_id": "c1", "reply": None}))
    with pytest.raises(RuntimeError, match="không trả lời"):
        run.send_tiktok("http://sim", tiktok_case(), "bench-3", FALLBACKS)


def test_tiktok_transport_only_for_tiktok_channel():
    with pytest.raises(ValueError, match="chỉ dùng cho kênh TIKTOK"):
        run.run_case(None, POLICIES, {**tiktok_case(), "channel": "SHOPEE"})


def test_tiktok_dataset_has_five_cases():
    lines = (run.ROOT / "datasets" / "tiktok-flow.jsonl").read_text(encoding="utf-8").splitlines()
    cases = [json.loads(line) for line in lines if line.strip()]
    assert len(cases) == 5
    assert {c["channel"] for c in cases} == {"TIKTOK"} and {c["transport"] for c in cases} == {"tiktok"}


def test_shopee_reply_from_simulator_becomes_final_text(monkeypatch):
    calls = []

    def sim_post(url, **kwargs):
        calls.append((url, kwargs["json"]))
        return FakeResponse({"delivered_by_simulator": True, "reply_latency_ms": 1234,
                             "reply": {"from_id": 10001, "content": {"text": "Dạ kem chống nắng kiềm dầu ạ"}}})

    monkeypatch.setattr(run.httpx, "post", sim_post)
    reply, latency = run.send_shopee(None, "http://sim:8091/", {"id": "SHP-T", "text": "hi"}, FALLBACKS)

    assert calls[0][0] == "http://sim:8091/api/simulator/shopee/webchat"
    assert calls[0][1]["deliver"] is True and calls[0][1]["wait_ms"] == run.SHOPEE_WAIT_MS
    assert reply["finalText"] == "Dạ kem chống nắng kiềm dầu ạ"
    assert reply["blocked"] is False
    assert reply["violations"] is None
    assert latency == 1234


def test_shopee_without_reply_is_an_error(monkeypatch):
    monkeypatch.setattr(run.httpx, "post", lambda url, **kwargs: FakeResponse({"reply": None}))
    with pytest.raises(RuntimeError, match="shop không trả lời"):
        run.send_shopee(None, "http://sim", {"id": "SHP-T", "text": "hi"}, FALLBACKS)


def test_shopee_transport_only_for_shopee_channel():
    with pytest.raises(ValueError, match="chỉ dùng cho kênh SHOPEE"):
        run.run_case(None, POLICIES, {"id": "X", "channel": "WEB", "transport": "shopee", "text": "hi"})


def test_shopee_dataset_has_five_cases():
    lines = (run.ROOT / "datasets" / "shopee-flow.jsonl").read_text(encoding="utf-8").splitlines()
    cases = [json.loads(line) for line in lines if line.strip()]
    assert len(cases) == 5
    assert {c["channel"] for c in cases} == {"SHOPEE"} and {c["transport"] for c in cases} == {"shopee"}


def test_must_contain_all_needs_every_string():
    case = make_case(must_contain_all=["retinol", "AHA", "buổi tối"])
    assert grade(POLICIES, case, make_reply("Retinol và AHA: dùng vào buổi tối khác nhau."), 120)["passed"]
    result = grade(POLICIES, case, make_reply("Retinol và AHA không nên dùng chung."), 120)
    assert not result["passed"]
    assert result["failures"] == ["thiếu ['buổi tối']"]


def test_simulator_cases_do_not_share_one_conversation():
    import httpx

    from bench.run import send_simulator

    seen = []

    def handler(request):
        seen.append(json.loads(request.content))
        return httpx.Response(200, json={"finalText": "ok"})

    with httpx.Client(base_url="http://hub", transport=httpx.MockTransport(handler)) as client:
        send_simulator(client, {"id": "A", "channel": "WEB", "text": "a"}, "bench-A-1")
        send_simulator(client, {"id": "B", "channel": "WEB", "text": "b"}, "bench-B-2")
        send_simulator(client, {"id": "C", "channel": "WEB", "text": "c", "user_id": "u-shared"}, "bench-C-3")
    assert [body["userId"] for body in seen] == ["bench-A-1", "bench-B-2", "u-shared"]


# ---------- T-15.3: chấm giá / bịa số ----------
from bench.run import money_amounts, price_failures  # noqa: E402

CATALOG = {"A": {"WEB": 399000, "SHOPEE": 415000, "TIKTOK": 387000},
           "B": {"WEB": 220000, "SHOPEE": 229000, "TIKTOK": 213000}}


def test_money_amounts_doc_cac_cach_viet():
    assert money_amounts("giá 399.000đ, Shopee 1,039,000 ₫, hoặc 250000 đồng") == [399000, 1039000, 250000]
    assert money_amounts("còn 80, SPF50, 2 lần/ngày") == []


def test_price_failures_dung_gia_kenh():
    assert price_failures({"price_sku": "A"}, "SHOPEE", "A giá 415.000đ", CATALOG) == []
    # Web được so giá: nhắc giá các kênh khác, giá món khác vẫn là giá thật.
    assert price_failures({"price_sku": "A"}, "WEB", "Web 399.000đ, Shopee 415.000đ, món B 220.000đ", CATALOG) == []


def test_price_failures_thieu_gia_va_bia_so():
    assert price_failures({"price_sku": "A"}, "TIKTOK", "A giá 415.000đ", CATALOG) == [
        "thiếu giá 387.000đ của A trên TIKTOK", "bịa số: 415.000đ"]  # sàn khác không phải giá của kênh này
    assert price_failures({"price_sku": "A"}, "WEB", "A chỉ 99.000đ thôi, giá gốc 399.000đ", CATALOG) == [
        "bịa số: 99.000đ"]
    assert price_failures({"price_sku": "Z"}, "WEB", "", CATALOG) == ["SKU Z không có trong catalog"]
