"""Bench adapter dưới lỗi (US-29, T-29.3).

Bật fault trên simulator (webhook/push trùng, trễ, sai thứ tự), cho N khách mỗi người nhắn 1 tin, rồi đếm số câu shop
trả lời trong từng hội thoại. Một tin **đạt** khi khách nhận đúng 1 câu: 0 câu là mất tin, từ 2 câu là trả lời trùng.
AC của US-29: tỉ lệ đạt >= 99%.

Bench không chấm nội dung câu trả lời (việc đó của `bench.run`), chỉ đếm, nên AI Brain trả câu fallback vẫn tính là
có trả lời. Cần backend + ai-brain + simulator đang chạy; mỗi tin là một lượt gọi LLM.

    python -m bench.faults --channel tiktok --messages 20 --duplicates 2 --delay-ms 500 --reorder-ms 1500
    python -m bench.faults --channel shopee --messages 20 --duplicates 2 --reorder-ms 1500
"""
from __future__ import annotations

import argparse
import json
import os
import sys
import time
from dataclasses import dataclass, field
from datetime import datetime
from pathlib import Path

import httpx

TIMEOUT_S = 10
TARGET = 0.99


@dataclass
class Profile:
    duplicates: int = 2
    delay_ms: int = 0
    reorder_ms: int = 1500


@dataclass
class Outcome:
    """Kết quả một tin: số câu shop trả lời trong hội thoại của tin đó."""
    key: str
    replies: int

    @property
    def status(self) -> str:
        if self.replies == 1:
            return "ok"
        return "lost" if self.replies == 0 else "duplicate"


@dataclass
class Summary:
    channel: str
    profile: Profile
    outcomes: list[Outcome] = field(default_factory=list)

    @property
    def total(self) -> int:
        return len(self.outcomes)

    def count(self, status: str) -> int:
        return sum(1 for o in self.outcomes if o.status == status)

    @property
    def success_rate(self) -> float:
        return self.count("ok") / self.total if self.total else 0.0

    @property
    def passed(self) -> bool:
        return self.total > 0 and self.success_rate >= TARGET

    def to_dict(self) -> dict:
        return {
            "channel": self.channel,
            "profile": vars(self.profile),
            "total": self.total,
            "ok": self.count("ok"),
            "lost": self.count("lost"),
            "duplicate": self.count("duplicate"),
            "success_rate": round(self.success_rate, 4),
            "target": TARGET,
            "passed": self.passed,
            "failures": [vars(o) | {"status": o.status} for o in self.outcomes if o.status != "ok"],
        }


# ---------- TikTok (simulator :8090) ----------

def tiktok_faults(profile: Profile) -> dict:
    return {"webhook_duplicates": profile.duplicates, "webhook_delay_ms": profile.delay_ms,
            "webhook_reorder_ms": profile.reorder_ms}


def tiktok_send(client: httpx.Client, run_id: str, i: int) -> str:
    """Buyer mới nhắn 1 tin, không chờ trả lời (wait_ms=0). Trả conversation_id."""
    r = client.post("/sim/buyer/messages", json={
        "buyer_user_id": f"fault-{run_id}-{i}", "nickname": f"fault {i}",
        "text": f"Shop ơi kem chống nắng nào hợp da dầu? (#{i})", "wait_ms": 0})
    r.raise_for_status()
    return r.json()["conversation_id"]


SHOP_ROLES = {"ROBOT", "CUSTOMER_SERVICE"}


def tiktok_replies(dump: list[dict]) -> dict[str, int]:
    """conversation_id -> số tin shop trả lời: bot của hub gửi ROBOT, nhân viên (US-35) gửi CUSTOMER_SERVICE;
    bỏ tin BUYER, SYSTEM. T-45.3 B-01: trước chỉ đếm CUSTOMER_SERVICE nên mọi câu bot bị tính là mất."""
    out = {}
    for c in dump:
        conv_id = c["conversation"]["id"]
        out[conv_id] = sum(1 for m in c["messages"] if (m.get("sender") or {}).get("role") in SHOP_ROLES)
    return out


# ---------- Shopee (simulator :8091) ----------

def shopee_faults(profile: Profile) -> dict:
    return {"push_duplicates": profile.duplicates, "push_delay_ms": profile.delay_ms,
            "push_reorder_ms": profile.reorder_ms}


def shopee_send(client: httpx.Client, run_id: str, i: int) -> str:
    """Khách mới nhắn 1 tin; simulator tự đẩy push (deliver) qua fault. Trả from_id làm khoá."""
    buyer_id = int(run_id) % 1_000_000 * 1000 + i + 1_000_000_000
    r = client.post("/api/simulator/shopee/webchat", json={
        "from_id": buyer_id, "from_user_name": f"fault {i}",
        "text": f"Shop ơi kem chống nắng nào hợp da dầu? (#{i})", "deliver": True})
    r.raise_for_status()
    return str(buyer_id)


def shopee_replies(dump: list[dict]) -> dict[str, int]:
    return {str(c["buyer_id"]): sum(1 for m in c["messages"] if m.get("from_shop")) for c in dump}


CHANNELS = {
    "tiktok": (tiktok_faults, tiktok_send, tiktok_replies, "TIKTOK_SIM_URL", "http://localhost:8090"),
    "shopee": (shopee_faults, shopee_send, shopee_replies, "SHOPEE_SIM_URL", "http://localhost:8091"),
}
OFF = Profile(duplicates=0, delay_ms=0, reorder_ms=0)


def run(channel: str, sim_url: str, messages: int, profile: Profile, gap_ms: int, wait_s: int, settle_s: int,
        log=print) -> Summary:
    to_faults, send, count_replies, _, _ = CHANNELS[channel]
    run_id = str(time.time_ns() // 1_000_000)
    with httpx.Client(base_url=sim_url.rstrip("/"), timeout=TIMEOUT_S) as client:
        client.post("/sim/faults", json=to_faults(profile)).raise_for_status()
        try:
            keys = []
            for i in range(messages):
                keys.append(send(client, run_id, i))
                time.sleep(gap_ms / 1000)
            log(f"Đã gửi {messages} tin, chờ shop trả lời (tối đa {wait_s} s)...")
            deadline = time.monotonic() + wait_s
            replies: dict[str, int] = {}
            while time.monotonic() < deadline:
                replies = count_replies(client.get("/sim/ui/conversations").json())
                if all(replies.get(k, 0) >= 1 for k in keys):
                    break
                time.sleep(1)
            # Chờ thêm để bản trùng tới muộn (do trễ, xáo thứ tự) cũng được đếm.
            time.sleep(settle_s)
            replies = count_replies(client.get("/sim/ui/conversations").json())
        finally:
            client.post("/sim/faults", json=to_faults(OFF))
    return Summary(channel, profile, [Outcome(k, replies.get(k, 0)) for k in keys])


def report_md(s: Summary) -> str:
    d = s.to_dict()
    p = d["profile"]
    lines = [
        f"# Bench adapter dưới lỗi: {s.channel}",
        "",
        f"Fault: trùng +{p['duplicates']} bản, trễ {p['delay_ms']} ms, xáo thứ tự ≤ {p['reorder_ms']} ms.",
        "",
        "| Tin | Đúng 1 câu | Mất | Trùng | Tỉ lệ đạt | Mục tiêu | Kết quả |",
        "|---|---|---|---|---|---|---|",
        f"| {d['total']} | {d['ok']} | {d['lost']} | {d['duplicate']} | {d['success_rate']:.1%} | ≥ {TARGET:.0%} "
        f"| {'PASS' if d['passed'] else 'FAIL'} |",
    ]
    if d["failures"]:
        lines += ["", "| Khoá | Số câu trả lời | Lỗi |", "|---|---|---|"]
        lines += [f"| {f['key']} | {f['replies']} | {f['status']} |" for f in d["failures"]]
    return "\n".join(lines) + "\n"


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Bench adapter dưới lỗi (US-29)")
    parser.add_argument("--channel", choices=sorted(CHANNELS), default="tiktok")
    parser.add_argument("--sim-url", help="mặc định env TIKTOK_SIM_URL/SHOPEE_SIM_URL hoặc :8090/:8091")
    parser.add_argument("--messages", type=int, default=20)
    parser.add_argument("--duplicates", type=int, default=2, help="số bản gửi thêm của mỗi webhook/push (0..5)")
    parser.add_argument("--delay-ms", type=int, default=0)
    parser.add_argument("--reorder-ms", type=int, default=1500)
    parser.add_argument("--gap-ms", type=int, default=200, help="nghỉ giữa 2 tin (đỡ chạm rate limit của LLM)")
    parser.add_argument("--wait-s", type=int, default=120)
    parser.add_argument("--settle-s", type=int, default=5)
    parser.add_argument("--out", default="reports")
    args = parser.parse_args(argv)

    _, _, _, env, default_url = CHANNELS[args.channel]
    sim_url = args.sim_url or os.getenv(env) or default_url
    profile = Profile(args.duplicates, args.delay_ms, args.reorder_ms)
    summary = run(args.channel, sim_url, args.messages, profile, args.gap_ms, args.wait_s, args.settle_s)

    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    stem = out / f"faults-{args.channel}-{datetime.now():%Y%m%d-%H%M%S}"
    stem.with_suffix(".json").write_text(json.dumps(summary.to_dict(), ensure_ascii=False, indent=2), encoding="utf-8")
    md = report_md(summary)
    stem.with_suffix(".md").write_text(md, encoding="utf-8")
    print(md)
    return 0 if summary.passed else 1


if __name__ == "__main__":
    sys.exit(main())
