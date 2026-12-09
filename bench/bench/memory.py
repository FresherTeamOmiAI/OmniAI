"""Bench bộ nhớ xuyên kênh và xung đột (US-32, T-32.1 / T-32.2; AC bench của US-19).

Mỗi ca dựng 1 khách thật qua API như người dùng: đăng nhập OTP trên web → liên kết kênh sàn bằng mã OMNI (gõ mã trong
chat sàn, xác nhận trên web) hoặc bằng mã đơn TikTok → khai hồ sơ da qua chat **nhiều lượt** ở 1 kênh, trả lời
"đồng ý" để bot lưu → hỏi ở **kênh khác**. Hết ca thì xoá dữ liệu khách đó (`/api/me/data/erase`).

    python -m bench.memory --otp-log path/to/backend.log [--only MEM-01 CON-03] [--history W6]

Định dạng ca (`datasets/memory/memory.jsonl`):
    {"id", "kind": "memory" | "conflict",
     "declare": {"channel": "WEB|SHOPEE|TIKTOK", "turns": ["câu khai 1", "câu khai 2"]},   # tuỳ chọn
     "orders": [{"channel": "TIKTOK", "sku": "..."}],                                       # tuỳ chọn: đơn đã mua
     "ask": {"channel": ..., "text": ...},
     "expect": {"must_contain_any": [...], "must_not_match": "regex"}}

Metric (T-32.2): **memory recall** = ca `memory` đạt / số ca `memory` (bot dùng đúng hồ sơ khai ở kênh khác);
**conflict recall** = ca `conflict` đạt / số ca `conflict` (bot bắt được xung đột với hồ sơ / đơn đã mua). Ca hỏng ở
bước dựng (OTP, liên kết, bot không lưu hồ sơ) tính là trượt và ghi rõ bước. Báo cáo `reports/memory-<thời gian>.md|json`,
`--history NHÃN` ghi tóm tắt vào `bench/history/` để commit.
"""
from __future__ import annotations

import argparse
import json
import re
import subprocess
import time
from dataclasses import asdict, dataclass, field
from datetime import datetime
from pathlib import Path
from types import SimpleNamespace

from bench.e2e import E2E, phone_last3

ROOT = Path(__file__).resolve().parents[1]
DATASET = ROOT / "datasets" / "memory" / "memory.jsonl"
HISTORY_DIR = ROOT / "history"
ASK_SAVE_MARK = "để shop lưu hồ sơ"  # một phần ASK_SAVE của ai-brain/app/agent/profile_memory.py
SAVED_MARK = "đã lưu hồ sơ da"  # SAVED / SAVED_MARKETPLACE
CHANNELS = ("WEB", "SHOPEE", "TIKTOK")


@dataclass
class CaseResult:
    id: str
    kind: str
    route: str
    passed: bool = False
    stage: str = ""  # bước hỏng: login, link, declare, save, ask, expect
    detail: str = ""
    reply: str = ""
    seconds: float = 0.0


@dataclass
class Report:
    started: str
    base_url: str
    git_sha: str
    results: list[CaseResult] = field(default_factory=list)

    def summary(self) -> dict:
        def pct(kind: str) -> dict:
            cases = [r for r in self.results if r.kind == kind]
            passed = sum(r.passed for r in cases)
            return {"cases": len(cases), "passed": passed,
                    "recall_pct": round(100 * passed / len(cases), 1) if cases else None}
        return {"total": len(self.results), "passed": sum(r.passed for r in self.results),
                "memory": pct("memory"), "conflict": pct("conflict"),
                "setup_failures": sum(1 for r in self.results if r.stage in ("login", "link", "declare", "save"))}


def load_cases(path: Path) -> list[dict]:
    cases = [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines() if line.strip()]
    for c in cases:
        if c.get("kind") not in ("memory", "conflict"):
            raise ValueError(f"{c.get('id')}: kind phải là memory hoặc conflict")
        channels = [c["ask"]["channel"]] + ([c["declare"]["channel"]] if c.get("declare") else [])
        if any(ch not in CHANNELS for ch in channels):
            raise ValueError(f"{c['id']}: kênh lạ {channels}")
        if c.get("declare") and c["declare"]["channel"] == c["ask"]["channel"]:
            raise ValueError(f"{c['id']}: phải hỏi ở kênh khác kênh khai hồ sơ")
        if not c.get("declare") and not c.get("orders"):
            raise ValueError(f"{c['id']}: cần declare hoặc orders")
    ids = [c["id"] for c in cases]
    if len(ids) != len(set(ids)):
        raise ValueError("id ca bị trùng")
    return cases


def check_expect(expect: dict, reply: str) -> list[str]:
    """Lý do trượt; rỗng = đạt. Không phân biệt hoa thường, như bench.run."""
    failures = []
    low = reply.lower()
    if not reply.strip():
        failures.append("bot không trả lời")
    wanted = expect.get("must_contain_any") or []
    if wanted and not any(w.lower() in low for w in wanted):
        failures.append(f"không có chữ nào trong {wanted}")
    pattern = expect.get("must_not_match")
    if pattern:
        hit = re.search(pattern, reply, re.IGNORECASE)
        if hit:
            failures.append(f"có '{hit.group(0)}' (must_not_match)")
    return failures


def route_of(case: dict) -> str:
    source = case["declare"]["channel"] if case.get("declare") else "+".join(o["channel"] for o in case["orders"])
    return f"{source}→{case['ask']['channel']}"


class MemoryCase(E2E):
    """1 khách mới cho 1 ca; dùng lại các bước đăng nhập / chat / liên kết của bench.e2e."""

    def __init__(self, args: argparse.Namespace, case_id: str):
        super().__init__(args)
        stamp = datetime.now().strftime("%m%d%H%M%S") + f"{int(time.monotonic() * 1000) % 1000:03d}"
        tag = case_id.lower().replace("-", "")
        self.email = f"mem.{tag}.{stamp}@example.com"
        self.shopee_buyer = 770_000_000_000_000 + int(stamp)
        self.tiktok_buyer = f"mem-{tag}-{stamp}"
        self.linked: set[str] = set()

    def say(self, channel: str, text: str) -> str:
        if channel == "WEB":
            return self.web_chat(text).get("finalText", "")
        return self.shopee_say(text) if channel == "SHOPEE" else self.tiktok_say(text)

    def link_by_code(self, channel: str) -> None:
        code = self.api.post("/api/me/link-codes", headers=self.auth()).raise_for_status().json()["code"]
        answer = self.say(channel, code)
        pending = [x for x in self.api.get("/api/me/link-requests", headers=self.auth()).json()
                   if x.get("channel") == channel]
        if not pending:
            raise RuntimeError(f"gõ mã trên {channel} không tạo yêu cầu liên kết; bot: {answer[:120]}")
        self.api.post(f"/api/me/link-requests/{pending[0]['id']}/confirm", headers=self.auth(),
                      json={"consent": True}).raise_for_status()
        self.linked.add(channel)

    def link_by_tiktok_order(self, sku: str) -> None:
        order = self.tiktok.post("/sim/orders", json={
            "buyer_user_id": self.tiktok_buyer, "items": [{"seller_sku": sku, "quantity": 1}],
            "status": "AWAITING_SHIPMENT"}).raise_for_status().json()
        deadline = time.monotonic() + 30  # chờ hub nhận webhook đơn rồi kéo chi tiết
        claim = None
        while time.monotonic() < deadline:
            claim = self.api.post("/api/me/order-claims", headers=self.auth(), json={
                "channel": "TIKTOK", "orderId": order["id"], "phoneLast3": phone_last3(self.tiktok_buyer),
                "consent": True})
            if claim.status_code == 200:
                self.linked.add("TIKTOK")
                return
            time.sleep(2)
        raise RuntimeError(f"liên kết bằng mã đơn TikTok {order['id']} lỗi: "
                           f"{claim.status_code if claim else '-'} {claim.text[:120] if claim else ''}")

    def erase(self) -> None:
        try:
            self.api.post("/api/me/data/erase", headers=self.auth(), json={"confirmEmail": self.email})
        except Exception:  # dọn dẹp không được thì thôi, không làm hỏng kết quả
            pass


def run_case(args: argparse.Namespace, case: dict) -> CaseResult:
    result = CaseResult(case["id"], case["kind"], route_of(case))
    started = time.monotonic()
    bench = MemoryCase(args, case["id"])
    stage = "login"
    try:
        bench.login()
        stage = "link"
        for order in case.get("orders") or []:
            if order["channel"] != "TIKTOK":
                raise ValueError("orders chỉ hỗ trợ TIKTOK (simulator có /sim/orders)")
            bench.link_by_tiktok_order(order["sku"])
        needed = {case["ask"]["channel"]} | ({case["declare"]["channel"]} if case.get("declare") else set())
        for channel in sorted(needed - {"WEB"} - bench.linked):
            bench.link_by_code(channel)
        if case.get("declare"):
            channel = case["declare"]["channel"]
            stage = "declare"
            last = ""
            for turn in case["declare"]["turns"]:
                last = bench.say(channel, turn)
            if ASK_SAVE_MARK not in last.lower():
                raise RuntimeError(f"bot không hỏi lưu hồ sơ sau lượt khai cuối: {last[:160]}")
            stage = "save"
            saved = bench.say(channel, "đồng ý")
            if SAVED_MARK not in saved.lower():
                raise RuntimeError(f"bot không lưu hồ sơ: {saved[:160]}")
        stage = "ask"
        result.reply = bench.say(case["ask"]["channel"], case["ask"]["text"])
        stage = "expect"
        failures = check_expect(case.get("expect") or {}, result.reply)
        result.passed = not failures
        result.stage = "" if result.passed else "expect"
        result.detail = "; ".join(failures) if failures else "đạt"
    except Exception as error:  # 1 ca lỗi không dừng cả lượt
        result.stage = stage
        result.detail = f"{type(error).__name__}: {error}"[:400]
    finally:
        bench.erase()
    result.seconds = round(time.monotonic() - started, 1)
    return result


def to_markdown(report: Report) -> str:
    s = report.summary()

    def line(kind: str, name: str) -> str:
        k = s[kind]
        pct = "n/a" if k["recall_pct"] is None else f"{k['recall_pct']}%"
        return f"| {name} | {k['passed']}/{k['cases']} | {pct} |"

    out = [f"# Bench bộ nhớ xuyên kênh ({report.started}, `{report.git_sha}`)", "",
           "| Metric | Đạt | Tỉ lệ |", "|---|---|---|", line("memory", "Memory recall"),
           line("conflict", "Conflict recall"), "",
           f"Ca hỏng ở bước dựng (OTP, liên kết, lưu hồ sơ): {s['setup_failures']}", "",
           "| Ca | Loại | Đường đi | Kết quả | Bước hỏng | Chi tiết | Bot (trích) |", "|---|---|---|---|---|---|---|"]
    for r in report.results:
        reply = r.reply[:160].replace("|", "/").replace("\n", " ")
        detail = r.detail.replace("|", "/")
        out.append(f"| {r.id} | {r.kind} | {r.route} | {'ĐẠT' if r.passed else 'TRƯỢT'} | {r.stage or '-'} | "
                   f"{detail} | {reply} |")
    return "\n".join(out) + "\n"


def _git_sha() -> str:
    try:
        return subprocess.run(["git", "rev-parse", "--short", "HEAD"], capture_output=True, text=True,
                              cwd=ROOT, timeout=5).stdout.strip() or "?"
    except Exception:
        return "?"


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--otp-log", required=True, help="log backend (OTP_SENDER=log) để đọc mã OTP")
    parser.add_argument("--dataset", default=str(DATASET))
    parser.add_argument("--only", nargs="*", help="chỉ chạy các ca này")
    parser.add_argument("--base-url", default="http://localhost:8080")
    parser.add_argument("--tiktok-sim-url", default="http://localhost:8090")
    parser.add_argument("--shopee-sim-url", default="http://localhost:8091")
    parser.add_argument("--admin", default="admin:admin", help="tài khoản admin user:pass")
    parser.add_argument("--skip-authorize", action="store_true", help="không ủy quyền lại TikTok trước khi chạy")
    parser.add_argument("--out", default=str(ROOT / "reports"))
    parser.add_argument("--history", metavar="NHÃN", help="ghi tóm tắt vào bench/history/<thời điểm>-memory-<NHÃN>.json")
    args = parser.parse_args(argv)

    cases = load_cases(Path(args.dataset))
    if args.only:
        cases = [c for c in cases if c["id"] in args.only]
    e2e_args = SimpleNamespace(base_url=args.base_url, tiktok_sim_url=args.tiktok_sim_url,
                               shopee_sim_url=args.shopee_sim_url, admin=args.admin, otp_log=args.otp_log)
    if not args.skip_authorize:
        E2E(e2e_args).authorize_tiktok()
    report = Report(started=datetime.now().isoformat(timespec="seconds"), base_url=args.base_url, git_sha=_git_sha())
    for case in cases:
        r = run_case(e2e_args, case)
        report.results.append(r)
        print(f"[{'ĐẠT ' if r.passed else 'TRƯỢT'}] {r.id} {r.route} ({r.seconds}s): {r.detail}", flush=True)
        if r.reply:
            print(f"        bot: {r.reply[:240]}", flush=True)

    summary = report.summary()
    stamp = datetime.now().strftime("%Y%m%dT%H%M")
    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    (out / f"memory-{stamp}.md").write_text(to_markdown(report), encoding="utf-8")
    (out / f"memory-{stamp}.json").write_text(json.dumps({"summary": summary, **asdict(report)}, ensure_ascii=False,
                                                         indent=2), encoding="utf-8")
    if args.history:
        HISTORY_DIR.mkdir(parents=True, exist_ok=True)
        record = {"label": args.history, "started": report.started, "git_sha": report.git_sha,
                  "dataset": Path(args.dataset).name, "summary": summary,
                  "failed": [{"id": r.id, "stage": r.stage, "detail": r.detail} for r in report.results if not r.passed]}
        path = HISTORY_DIR / f"{stamp}-memory-{args.history}.json"
        path.write_text(json.dumps(record, ensure_ascii=False, indent=2), encoding="utf-8")
        print(f"Tóm tắt để commit: {path}")
    print(f"Memory recall {summary['memory']['passed']}/{summary['memory']['cases']} "
          f"({summary['memory']['recall_pct']}%), conflict recall {summary['conflict']['passed']}/"
          f"{summary['conflict']['cases']} ({summary['conflict']['recall_pct']}%)")
    return 0 if summary["passed"] == summary["total"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
