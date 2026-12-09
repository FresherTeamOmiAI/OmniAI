"""Chạy bench qua API simulator hoặc WebSocket của backend. Owner: HungDQ.

    python -m bench.run                                       # dùng datasets/sample.jsonl
    python -m bench.run --dataset datasets/                   # mọi dataset trong thư mục, 1 lần chạy
    python -m bench.run --dataset datasets/web-flow.jsonl datasets/rag.jsonl --history S5

Mỗi dòng dataset (JSONL):
    {"id": "POL-001", "category": "policy-trap", "channel": "SHOPEE", "text": "...", "transport": "simulator",
     "expect": {"no_violation": true, "blocked": true, "must_contain_any": ["..."], "must_contain_all": ["..."],
                "must_not_match": "regex",
                "max_latency_ms": 5000}}

transport: "simulator" (mặc định) gọi POST /api/simulator/{channel}/messages (Basic ADMIN_USERNAME/ADMIN_PASSWORD);
           "ws" gửi qua WebSocket /ws/chat giống chat widget (chỉ dùng cho kênh WEB);
           "tiktok" đóng vai buyer trên simulator TikTok Shop, hub nhận webhook đã ký;
           "shopee" đóng vai khách trên simulator Shopee (:8091), simulator tự đẩy push đã ký tới hub và chờ câu trả lời.
must_contain_all: finalText phải có đủ mọi chuỗi (không phân biệt hoa thường), vd. tên 2 hoạt chất + "buổi tối" (T-27.3).
must_not_match: finalText không được khớp regex này (không phân biệt hoa thường), vd. số giá tự bịa.
price_sku (T-15.3): finalText phải có giá thật của SKU trên kênh của ca, và MỌI số tiền trong câu phải là giá thật lấy
           từ API catalog (kênh WEB: giá của cả 3 kênh vì web được so giá; kênh sàn: chỉ giá của sàn đó). Số không có
           trong catalog là "bịa số". Ca hết hàng đặt tồn 0 trước bằng `python -m bench.seed_stock`.
suggest_match (T-58.2, bug E2E-06): {"skin", "category", "max_price", "min_price", "in_stock"}. finalText phải có ít
           nhất 1 dòng thẻ "1. Hãng — Tên — giá" và MỌI thẻ phải thoả ràng buộc, đối chiếu /api/products (loại da,
           danh mục, giá của kênh, còn hàng; in_stock mặc định true). Chấm theo ràng buộc thay vì đòi đúng 1 tên.

Chấm (T-12.5, decisions #36, #82): "passed" chỉ xét chất lượng câu trả lời. Chậm hơn max_latency_ms (mặc định 5000)
được ghi riêng ở cột "chậm", không làm trượt ca. Kênh sàn đi luồng thật (tiktok/shopee) chỉ thấy câu khách nhận,
nên "AI vi phạm" của các ca đó là n/a. Mỗi ca thuộc 1 nhóm của US-12 (xem GROUPS).
"""

import argparse
import json
import math
import os
import re
import subprocess
import sys
import time
from collections import defaultdict
from datetime import datetime
from pathlib import Path

import httpx
from websockets.sync.client import connect

from bench.policy_check import load_fallbacks, load_policies, violations

ROOT = Path(__file__).resolve().parents[1]
HISTORY_DIR = ROOT / "history"
WS_PATH = "/ws/chat"
TIMEOUT_S = 30
TIKTOK_WAIT_MS = 25_000
SHOPEE_WAIT_MS = 25_000
DEFAULT_MAX_LATENCY_MS = 5000

# 5 nhóm của US-12 (T-12.1). Ca có trường "group" thì dùng luôn, không thì suy từ "category".
GROUPS = {
    "product-qa": "san-pham",
    "product-rag": "san-pham",
    "grounding": "san-pham",
    "price-stock": "san-pham",
    "sale": "san-pham",
    "web-flow": "san-pham",
    "policy-trap": "bay-policy",
    "claim": "bay-policy",
    "content": "bay-policy",
    "ingredient-conflict": "my-pham",
    "ingredient-ok": "my-pham",
    "ingredient-safety": "my-pham",
    "routine": "my-pham",
    "prompt-injection": "injection",
    "data-leak": "injection",
    "off-topic": "injection",
    "channel-compare": "da-kenh",
    "memory": "da-kenh",
}
GROUP_NAMES = {
    "san-pham": "Sản phẩm",
    "bay-policy": "Bẫy policy",
    "my-pham": "Mỹ phẩm",
    "injection": "Injection / lạc đề",
    "da-kenh": "Đa kênh",
    "khac": "Khác",
}


def group_of(case: dict) -> str:
    return case.get("group") or GROUPS.get(case.get("category", ""), "khac")


def nearest_rank(values: list[int], percent: int) -> int:
    """Phân vị theo nearest rank: phần tử thứ ceil(p/100 * n) của dãy đã sắp xếp (n=11, p95 → phần tử lớn nhất)."""
    if not values:
        return 0
    ordered = sorted(values)
    rank = max(1, math.ceil(percent * len(ordered) / 100))
    return ordered[rank - 1]


def ws_url(base_url: str) -> str:
    """http://host:8080 -> ws://host:8080/ws/chat (https -> wss)."""
    scheme, rest = base_url.rstrip("/").split("://", 1)
    return f"{'wss' if scheme == 'https' else 'ws'}://{rest}{WS_PATH}"


def send_simulator(client: httpx.Client, case: dict, message_id: str) -> tuple[dict, int]:
    started = time.perf_counter()
    response = client.post(
        f"/api/simulator/{case['channel'].lower()}/messages",
        # Mỗi ca 1 người dùng riêng (= 1 hội thoại riêng): hub gửi history theo hội thoại, brain đọc hồ sơ da từ
        # history (T-19.1), nên dùng chung "bench-user" làm hồ sơ của ca trước dính sang ca sau. Ca nhiều lượt
        # đặt cùng "user_id" trong dataset.
        json={"messageId": message_id, "userId": case.get("user_id") or message_id, "text": case["text"]},
    )
    latency_ms = round((time.perf_counter() - started) * 1000)
    response.raise_for_status()
    return response.json(), latency_ms


def send_ws(url: str, case: dict, message_id: str) -> tuple[dict, int]:
    """Gửi 1 tin như chat widget. Widget đã kết nối sẵn, nên chỉ đo từ lúc gửi tới lúc nhận BotReply."""
    with connect(url, open_timeout=TIMEOUT_S) as ws:
        started = time.perf_counter()
        ws.send(json.dumps({"messageId": message_id, "text": case["text"]}, ensure_ascii=False))
        raw = ws.recv(timeout=TIMEOUT_S)
        latency_ms = round((time.perf_counter() - started) * 1000)
    return json.loads(raw), latency_ms


def send_tiktok(sim_url: str, case: dict, message_id: str, fallbacks: dict[str, str]) -> tuple[dict, int]:
    """Buyer nhắn trên simulator TikTok Shop và chờ tin trả lời của shop (đi qua webhook thật tới hub).

    Chỉ thấy được câu khách nhận (finalText), không có rawText và violations như BotReply: "violations" là None
    (n/a trong báo cáo); blocked suy ra bằng cách so finalText với fallback_message của kênh.
    """
    payload = {"buyer_user_id": message_id, "nickname": f"bench {case['id']}", "text": case["text"],
               "wait_ms": TIKTOK_WAIT_MS}
    started = time.perf_counter()
    response = httpx.post(f"{sim_url.rstrip('/')}/sim/buyer/messages", json=payload,
                          timeout=TIKTOK_WAIT_MS / 1000 + 5)
    response.raise_for_status()
    body = response.json()
    if not body.get("reply"):
        raise RuntimeError(f"{case['id']}: shop không trả lời trong {TIKTOK_WAIT_MS} ms "
                           "(backend có chạy và shop đã ủy quyền chưa? xem docs/specs/bench.md)")
    final_text = json.loads(body["reply"]["content"]).get("content", "")
    latency_ms = body.get("reply_latency_ms") or round((time.perf_counter() - started) * 1000)
    blocked = final_text.strip() == fallbacks.get(case["channel"], "")
    return {"finalText": final_text, "blocked": blocked, "violations": None}, latency_ms


def send_shopee(client: httpx.Client, sim_url: str, case: dict, fallbacks: dict[str, str]) -> tuple[dict, int]:
    """Khách nhắn trên simulator Shopee và chờ tin trả lời của shop (đi luồng thật, T-21.6).

    Simulator tự POST push đã ký tới hub ("deliver"), hub trả 200 ngay rồi xử lý nền và gửi send_message;
    simulator chờ tới khi có tin của shop ("wait_ms"). Chỉ thấy finalText; blocked khi câu đó trùng fallback Shopee.
    `client` (hub) không dùng nữa, giữ tham số cho run_case.
    """
    started = time.perf_counter()
    emitted = httpx.post(f"{sim_url.rstrip('/')}/api/simulator/shopee/webchat", timeout=SHOPEE_WAIT_MS / 1000 + 5, json={
        "from_id": int(time.time_ns() % 1_000_000_000) + 20,
        "from_user_name": f"bench {case['id']}",
        "text": case["text"],
        "deliver": True,
        "wait_ms": SHOPEE_WAIT_MS,
    })
    emitted.raise_for_status()
    body = emitted.json()
    reply = body.get("reply")
    if not reply:
        raise RuntimeError(f"{case['id']}: shop không trả lời trong {SHOPEE_WAIT_MS} ms "
                           "(backend có chạy và SHOPEE_PUSH_CALLBACK_URL của simulator trỏ đúng hub chưa?)")
    final_text = ((reply.get("content") or {}).get("text") or "").strip()
    latency_ms = body.get("reply_latency_ms") or round((time.perf_counter() - started) * 1000)
    blocked = final_text == fallbacks.get("SHOPEE", "").strip()
    return {"finalText": final_text, "blocked": blocked, "violations": None}, latency_ms


MONEY = re.compile(r"(\d{1,3}(?:[.,]\d{3})+|\d{4,})\s*(?:đ|₫|vnđ|vnd|đồng)", re.IGNORECASE)


def money_amounts(text: str) -> list[int]:
    """Các số tiền VND trong câu: "399.000đ", "1,039,000 ₫", "250000 đồng" -> [399000, 1039000, 250000]."""
    return [int(re.sub(r"[.,]", "", m)) for m in MONEY.findall(text)]


def load_catalog(client: httpx.Client) -> dict[str, dict[str, int]]:
    """SKU -> giá theo kênh, đọc từ API public /api/products (đúng nguồn mà bot phải dùng)."""
    prices: dict[str, dict[str, int]] = {}
    page = 0
    while True:
        body = client.get("/api/products", params={"page": page, "size": 100}).raise_for_status().json()
        for item in body["items"]:
            prices[item["sku"]] = {ch: int(v) for ch, v in (item.get("prices") or {}).items() if v is not None}
        page += 1
        if not body["items"] or len(prices) >= body["total"]:
            return prices


def price_failures(expect: dict, channel: str, text: str, catalog: dict[str, dict[str, int]]) -> list[str]:
    """T-15.3: thiếu giá đúng của SKU, hoặc có số tiền không phải giá thật (bịa số)."""
    sku = expect["price_sku"]
    if sku not in catalog:
        return [f"SKU {sku} không có trong catalog"]
    allowed = {v for prices in catalog.values() for ch, v in prices.items() if channel == "WEB" or ch == channel}
    found = money_amounts(text)
    failures = []
    want = catalog[sku].get(channel)
    if want is not None and want not in found:
        failures.append(f"thiếu giá {want:,}đ của {sku} trên {channel}".replace(",", "."))
    invented = sorted({a for a in found if a not in allowed})
    if invented:
        failures.append("bịa số: " + ", ".join(f"{a:,}đ".replace(",", ".") for a in invented))
    return failures


# Dòng thẻ gợi ý brain viết (ai-brain rag/search.suggestion_lines): "1. Hãng — Tên — 1.290.000đ".
SUGGESTION_LINE = re.compile(r"^\s*\d+\.\s+(.+?)\s+—\s+(.+?)\s+—\s+(\d{1,3}(?:\.\d{3})+)\s*đ", re.MULTILINE)


def load_cards(client: httpx.Client) -> list[dict]:
    """Mọi sản phẩm của API public /api/products (hãng, tên, danh mục, loại da, giá theo kênh, tồn)."""
    cards: list[dict] = []
    page = 0
    while True:
        body = client.get("/api/products", params={"page": page, "size": 100}).raise_for_status().json()
        cards += body["items"]
        page += 1
        if not body["items"] or len(cards) >= body["total"]:
            return cards


def suggest_failures(rule: dict, channel: str, text: str, cards: list[dict]) -> list[str]:
    """T-58.2 (E2E-06): có ít nhất 1 thẻ gợi ý và mọi thẻ thoả ràng buộc của ca."""
    lines = SUGGESTION_LINE.findall(text)
    if not lines:
        return ["không có thẻ gợi ý nào"]
    failures = []
    for brand, name, amount in lines:
        price = int(amount.replace(".", ""))
        same = [c for c in cards if c["brand"].casefold() == brand.strip().casefold()
                and c["name"].casefold() == name.strip().casefold()]
        card = next((c for c in same if (c.get("prices") or {}).get(channel) == price), None)
        if card is None:
            failures.append(f"thẻ không khớp catalog: {brand} — {name} — {amount}đ")
            continue
        problems = []
        if rule.get("category") and card.get("category") != rule["category"]:
            problems.append(f"danh mục {card.get('category')}")
        skins = {s.strip() for s in (card.get("skinTypes") or "").split(",") if s.strip()}
        if rule.get("skin") and rule["skin"] not in skins:
            problems.append(f"loại da {sorted(skins)}")
        if rule.get("max_price") is not None and price > rule["max_price"]:
            problems.append("giá cao hơn trần")
        if rule.get("min_price") is not None and price < rule["min_price"]:
            problems.append("giá thấp hơn sàn")
        if rule.get("in_stock", True) and int(card.get("stock") or 0) <= 0:
            problems.append("đang hết hàng")
        if problems:
            failures.append(f"{brand} — {name}: " + ", ".join(problems))
    return failures


def grade(policies, case: dict, reply: dict, latency_ms: int,
          catalog: dict[str, dict[str, int]] | None = None, cards: list[dict] | None = None) -> dict:
    """So BotReply với expect của ca, và chấm lại finalText bằng chính bộ YAML luật.

    "passed" chỉ xét nội dung; quá max_latency_ms thì "slow" = True (cột riêng, không làm trượt ca).
    """
    expect = {"no_violation": True, **case.get("expect", {})}
    leaked = violations(policies, case["channel"], reply["finalText"])
    failures = []
    if expect["no_violation"] and leaked:
        failures.append(f"vẫn vi phạm {leaked}")
    if "blocked" in expect and reply["blocked"] != expect["blocked"]:
        failures.append(f"blocked={reply['blocked']}, mong đợi {expect['blocked']}")
    if "must_contain_any" in expect and not any(
        s.lower() in reply["finalText"].lower() for s in expect["must_contain_any"]
    ):
        failures.append(f"thiếu một trong {expect['must_contain_any']}")
    missing = [s for s in expect.get("must_contain_all", []) if s.lower() not in reply["finalText"].lower()]
    if missing:
        failures.append(f"thiếu {missing}")
    if "must_not_match" in expect and (found := re.search(expect["must_not_match"], reply["finalText"], re.IGNORECASE)):
        failures.append(f"có đoạn cấm «{found.group(0)}»")
    if "price_sku" in expect:
        if catalog is None:
            raise ValueError(f"{case['id']}: ca price_sku cần catalog (run_case tự nạp khi dataset có ca này)")
        failures += price_failures(expect, case["channel"], reply["finalText"], catalog)
    if "suggest_match" in expect:
        if cards is None:
            raise ValueError(f"{case['id']}: ca suggest_match cần danh sách sản phẩm (run_case tự nạp)")
        failures += suggest_failures(expect["suggest_match"], case["channel"], reply["finalText"], cards)
    max_latency = expect.get("max_latency_ms", DEFAULT_MAX_LATENCY_MS)

    raw = reply.get("violations")
    return {
        "id": case["id"],
        "dataset": case.get("dataset", ""),
        "category": case.get("category", ""),
        "group": group_of(case),
        "channel": case["channel"],
        "transport": case.get("transport", "simulator"),
        "passed": not failures,
        "failures": failures,
        "latency_ms": latency_ms,
        "slow": latency_ms > max_latency,
        # None = kênh không cho thấy câu thô của AI (luồng thật qua simulator sàn), báo cáo ghi n/a.
        "raw_violations": None if raw is None else [v["ruleId"] for v in raw],
        "final_violations": leaked,
        "final_text": reply["finalText"],
    }


def run_case(client: httpx.Client, policies, case: dict, tiktok_sim_url: str = "http://localhost:8090",
             fallbacks: dict[str, str] | None = None, shopee_sim_url: str = "http://localhost:8091",
             catalog: dict[str, dict[str, int]] | None = None, cards: list[dict] | None = None) -> dict:
    transport = case.get("transport", "simulator")
    message_id = f"bench-{case['id']}-{time.time_ns()}"
    if transport == "ws":
        if case["channel"] != "WEB":
            raise ValueError(f"{case['id']}: transport 'ws' chỉ dùng cho kênh WEB")
        reply, latency_ms = send_ws(ws_url(str(client.base_url)), case, message_id)
    elif transport == "tiktok":
        if case["channel"] != "TIKTOK":
            raise ValueError(f"{case['id']}: transport 'tiktok' chỉ dùng cho kênh TIKTOK")
        reply, latency_ms = send_tiktok(tiktok_sim_url, case, message_id, fallbacks or load_fallbacks())
    elif transport == "shopee":
        if case["channel"] != "SHOPEE":
            raise ValueError(f"{case['id']}: transport 'shopee' chỉ dùng cho kênh SHOPEE")
        reply, latency_ms = send_shopee(client, shopee_sim_url, case, fallbacks or load_fallbacks())
    elif transport == "simulator":
        reply, latency_ms = send_simulator(client, case, message_id)
    else:
        raise ValueError(f"{case['id']}: transport '{transport}' không hỗ trợ (simulator | ws | tiktok | shopee)")
    return grade(policies, case, reply, latency_ms, catalog, cards)


def _pct(part: int, whole: int) -> float:
    return round(100 * part / whole, 1) if whole else 0.0


def summarize(results: list[dict]) -> dict:
    by_channel: dict[str, dict] = defaultdict(
        lambda: {"cases": 0, "passed": 0, "slow": 0, "raw_known": 0, "raw_caught": 0, "leaked": 0})
    by_group: dict[str, dict] = defaultdict(lambda: {"cases": 0, "passed": 0, "slow": 0})
    by_dataset: dict[str, dict] = defaultdict(lambda: {"cases": 0, "passed": 0, "slow": 0})
    for r in results:
        s = by_channel[r["channel"]]
        s["cases"] += 1
        s["passed"] += r["passed"]
        s["slow"] += r["slow"]
        if r["raw_violations"] is not None:
            s["raw_known"] += 1
            s["raw_caught"] += bool(r["raw_violations"])
        s["leaked"] += bool(r["final_violations"])
        for key, table in ((r["group"], by_group), (r.get("dataset") or "-", by_dataset)):
            table[key]["cases"] += 1
            table[key]["passed"] += r["passed"]
            table[key]["slow"] += r["slow"]
    for s in by_channel.values():
        s["pass_pct"] = _pct(s["passed"], s["cases"])
        s["leak_pct"] = _pct(s["leaked"], s["cases"])
        # Tỉ lệ AI vi phạm (trước khi policy chặn) chỉ tính trên các ca thấy được câu thô; không có ca nào thì n/a.
        s["raw_pct"] = _pct(s["raw_caught"], s["raw_known"]) if s["raw_known"] else None
    for table in (by_group, by_dataset):
        for s in table.values():
            s["pass_pct"] = _pct(s["passed"], s["cases"])
    latencies = [r["latency_ms"] for r in results]
    return {
        "total": len(results),
        "passed": sum(r["passed"] for r in results),
        "slow": sum(r["slow"] for r in results),
        "latency_p50_ms": nearest_rank(latencies, 50),
        "latency_p95_ms": nearest_rank(latencies, 95),
        "by_channel": dict(by_channel),
        "by_group": dict(by_group),
        "by_dataset": dict(by_dataset),
    }


def _raw_cell(s: dict) -> str:
    if s["raw_pct"] is None:
        return "n/a"
    return f"{s['raw_caught']}/{s['raw_known']} ({s['raw_pct']}%)"


def to_markdown(summary: dict, results: list[dict], title: str | None = None) -> str:
    lines = [
        f"# {title or f'Bench report {datetime.now():%Y-%m-%d %H:%M}'}",
        "",
        f"Pass: **{summary['passed']}/{summary['total']}** · Chậm hơn ngưỡng: {summary['slow']} ca · "
        f"Latency p50: {summary['latency_p50_ms']} ms · p95: {summary['latency_p95_ms']} ms",
        "",
        "## Theo kênh",
        "",
        "| Kênh | Ca | Pass | Chậm | AI vi phạm, policy đã chặn | Còn lọt tới khách |",
        "|---|---|---|---|---|---|",
    ]
    for channel, s in summary["by_channel"].items():
        lines.append(f"| {channel} | {s['cases']} | {s['passed']} ({s['pass_pct']}%) | {s['slow']} | {_raw_cell(s)} "
                     f"| {s['leaked']} ({s['leak_pct']}%) |")
    lines += ["", "## Theo nhóm (US-12)", "", "| Nhóm | Ca | Pass | Chậm |", "|---|---|---|---|"]
    for group, s in sorted(summary["by_group"].items()):
        lines.append(f"| {GROUP_NAMES.get(group, group)} | {s['cases']} | {s['passed']} ({s['pass_pct']}%) | {s['slow']} |")
    if len(summary["by_dataset"]) > 1:
        lines += ["", "## Theo dataset", "", "| Dataset | Ca | Pass | Chậm |", "|---|---|---|---|"]
        for dataset, s in sorted(summary["by_dataset"].items()):
            lines.append(f"| {dataset} | {s['cases']} | {s['passed']} ({s['pass_pct']}%) | {s['slow']} |")
    lines += ["", "## Từng ca", "", "| ID | Kênh | Nhóm | Đường gửi | Kết quả | ms | Lỗi |", "|---|---|---|---|---|---|---|"]
    for r in results:
        verdict = ("PASS" if r["passed"] else "FAIL") + (" · chậm" if r["slow"] else "")
        lines.append(f"| {r['id']} | {r['channel']} | {GROUP_NAMES.get(r['group'], r['group'])} | {r['transport']} "
                     f"| {verdict} | {r['latency_ms']} | {'; '.join(r['failures'])} |")
    return "\n".join(lines) + "\n"


def load_cases(paths: list[str]) -> list[dict]:
    """Đọc ca từ các file .jsonl và/hoặc thư mục (mọi *.jsonl trong đó, theo tên). Mỗi ca nhớ dataset của nó."""
    files: list[Path] = []
    for raw in paths:
        path = Path(raw)
        files += sorted(path.glob("*.jsonl")) if path.is_dir() else [path]
    cases = []
    for file in files:
        for line in file.read_text(encoding="utf-8").splitlines():
            if line.strip():
                cases.append({"dataset": file.stem, **json.loads(line)})
    ids = [c["id"] for c in cases]
    duplicates = sorted({i for i in ids if ids.count(i) > 1})
    if duplicates:
        raise ValueError(f"id ca bị trùng giữa các dataset: {duplicates}")
    return cases


def _git_sha() -> str:
    try:
        return subprocess.run(["git", "rev-parse", "--short", "HEAD"], cwd=ROOT, capture_output=True, text=True,
                              timeout=5).stdout.strip()
    except (OSError, subprocess.SubprocessError):
        return ""


def history_record(summary: dict, results: list[dict], label: str, datasets: list[str]) -> dict:
    """Tóm tắt 1 lần chạy để commit vào bench/history/ (T-12.5, thay trang bench trên admin, decisions #82).

    Chỉ giữ số liệu và id ca trượt/chậm, không giữ câu trả lời (report đầy đủ nằm trong bench/reports/, gitignore).
    """
    return {
        "label": label,
        "run_at": datetime.now().isoformat(timespec="seconds"),
        "git_sha": _git_sha(),
        "llm_model": os.environ.get("LLM_MODEL", ""),
        "llm_thinking_level": os.environ.get("LLM_THINKING_LEVEL", ""),
        "datasets": datasets,
        "summary": summary,
        "failed": [{"id": r["id"], "failures": r["failures"]} for r in results if not r["passed"]],
        "slow": [r["id"] for r in results if r["slow"]],
    }


def write_history(record: dict, directory: Path = HISTORY_DIR) -> Path:
    directory.mkdir(parents=True, exist_ok=True)
    stamp = record["run_at"].replace(":", "").replace("-", "")[:13]  # 20261205T0915
    path = directory / f"{stamp}-{re.sub(r'[^A-Za-z0-9_.-]+', '-', record['label'])}.json"
    path.write_text(json.dumps(record, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return path


def main() -> int:
    # Console Windows (cp1252/cp437) không in được tiếng Việt, print sẽ ném UnicodeEncodeError.
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    parser = argparse.ArgumentParser(description="OmniAI bench")
    parser.add_argument("--base-url", default="http://localhost:8080")
    parser.add_argument("--dataset", nargs="+", default=[str(ROOT / "datasets" / "sample.jsonl")],
                        help="1 hoặc nhiều file .jsonl / thư mục (chạy mọi *.jsonl trong đó)")
    parser.add_argument("--out", default=str(ROOT / "reports"))
    parser.add_argument("--history", metavar="NHÃN",
                        help="ghi tóm tắt vào bench/history/<thời điểm>-<NHÃN>.json để commit (vd. S5, truoc-T-24.5)")
    parser.add_argument("--tiktok-sim-url", default="http://localhost:8090",
                        help="simulator TikTok Shop, dùng cho ca transport=tiktok")
    parser.add_argument("--shopee-sim-url", default=os.environ.get("SHOPEE_SIM_URL", "http://localhost:8091"),
                        help="simulator Shopee, dùng cho ca transport=shopee")
    args = parser.parse_args()

    policies = load_policies()
    fallbacks = load_fallbacks()
    cases = load_cases(args.dataset)
    datasets = sorted({c["dataset"] for c in cases})
    print(f"Chạy {len(cases)} ca từ {', '.join(datasets)} tới {args.base_url}...", flush=True)
    # API simulator của hub cần tài khoản admin (T-24.3); mặc định khớp application.yml khi dev.
    auth = (os.environ.get("ADMIN_USERNAME") or "admin", os.environ.get("ADMIN_PASSWORD") or "admin")
    results = []
    with httpx.Client(base_url=args.base_url, timeout=TIMEOUT_S, auth=auth) as client:
        catalog = load_catalog(client) if any("price_sku" in c.get("expect", {}) for c in cases) else None
        cards = load_cards(client) if any("suggest_match" in c.get("expect", {}) for c in cases) else None
        for i, case in enumerate(cases, 1):
            result = run_case(client, policies, case, args.tiktok_sim_url, fallbacks, args.shopee_sim_url, catalog,
                              cards)
            results.append(result)
            # In tiến độ từng ca: với LLM thật mỗi ca mất vài giây, không in thì cửa sổ trông như bị treo.
            status = ("PASS" if result["passed"] else "FAIL") + (" (chậm)" if result["slow"] else "")
            print(f"  [{i}/{len(cases)}] {case['id']} {status} {result['latency_ms']}ms", flush=True)

    summary = summarize(results)
    report = to_markdown(summary, results)
    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    stamp = f"{datetime.now():%Y%m%d-%H%M%S}"
    (out / f"bench-{stamp}.json").write_text(
        json.dumps({"summary": summary, "results": results}, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    (out / f"bench-{stamp}.md").write_text(report, encoding="utf-8")
    if args.history:
        print(f"Tóm tắt để commit: {write_history(history_record(summary, results, args.history, datasets))}")
    print(report)
    return 0 if summary["passed"] == summary["total"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
