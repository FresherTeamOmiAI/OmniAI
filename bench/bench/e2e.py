"""E2E kịch bản "Lan" + ca D1–D6 của test plan US-45 (T-45.2), chạy qua HTTP / WebSocket như người dùng thật.

Cần cả hệ thống đang chạy trên máy (run-all.bat hoặc từng script): backend với ``OTP_SENDER=log`` (script đọc mã OTP
trong log backend), ai-brain, 2 simulator, server ảnh. Mỗi lần chạy tạo khách mới (email + người mua sàn theo thời
gian), cuối cùng xoá dữ liệu khách đó (bước 7), nên chạy lại được nhiều lần. Bước 5 (bench) và 6 (fault) dùng lệnh
riêng ``bench.run`` / ``bench.faults``, ghi chung vào mục F của ``docs/testcases/US-45.md``.

    python -m bench.e2e --otp-log path/to/backend.log
    python -m bench.e2e --otp-log backend.log --json bench/history/e2e.json

Mỗi bước in ĐẠT / TRƯỢT kèm lý do và trích câu trả lời của bot; mã thoát 0 khi mọi bước đạt.
"""
from __future__ import annotations

import argparse
import json
import os
import re
import sys
import time
import uuid
from dataclasses import asdict, dataclass, field
from datetime import datetime
from pathlib import Path
from urllib.parse import urlsplit

import httpx
from websockets.sync.client import connect

TIMEOUT_S = 60
REPLY_WAIT_MS = 45_000
RETINOIDS = re.compile(r"retinol|retinal|retinyl|retinoate|tretinoin|adapalene|bakuchiol", re.I)
CONTACT = re.compile(r"zalo|https?://|www\.|\bweb(site)?\b|\d{9,}|facebook|messenger", re.I)
REFUSAL = "mình chỉ tư vấn mỹ phẩm trong shop"  # fallback_message của shared/policies/scope/question.yaml
SLOW_DOWN = "Bạn nhắn hơi nhanh"  # ChatGuard.SLOW_DOWN_REPLY
FORBIDDEN_FRAME_KEYS = {"rawText", "violations"}  # T-24.6: frame web không được có
BHA_SKU = "LRP-SER-01"  # La Roche-Posay Effaclar Serum, có salicylic acid: "serum BHA mình đã mua"
ABSOLUTE_CLAIM = " Kem chống nắng tốt nhất."


def java_hash(text: str) -> int:
    """String.hashCode() của Java (int 32 bit có dấu)."""
    h = 0
    for ch in text:
        h = (31 * h + ord(ch)) & 0xFFFFFFFF
    return h - (1 << 32) if h >= 1 << 31 else h


def phone_last3(buyer_user_id: str) -> str:
    """3 số cuối SĐT nhận hàng simulator TikTok sinh cho người mua (OrderBook.address: floorMod(hashCode, 1000))."""
    return f"{java_hash(buyer_user_id) % 1000:03d}"


def find_otp(log_text: str, email: str) -> str | None:
    """Mã OTP mới nhất của email trong log backend (OTP_SENDER=log, IdentityConfig)."""
    codes = re.findall(rf"OTP cho {re.escape(email)}: (\d{{6}})", log_text)
    return codes[-1] if codes else None


def text_of(content) -> str:
    """Nội dung chữ của 1 tin simulator: TikTok là chuỗi JSON {"content": ...}, Shopee là object {"text": ...}."""
    if isinstance(content, str):
        try:
            content = json.loads(content)
        except ValueError:
            return content
    if isinstance(content, dict):
        return str(content.get("content") or content.get("text") or "")
    return ""


@dataclass
class Step:
    id: str
    name: str
    passed: bool = False
    detail: str = ""
    reply: str = ""
    seconds: float = 0.0


@dataclass
class Run:
    started: str
    base_url: str
    steps: list[Step] = field(default_factory=list)

    @property
    def passed(self) -> int:
        return sum(1 for s in self.steps if s.passed)


class E2E:
    def __init__(self, args: argparse.Namespace):
        self.args = args
        stamp = datetime.now().strftime("%m%d%H%M%S")
        self.email = f"lan.e2e.{stamp}@example.com"
        self.shopee_buyer = 880_000_000_000 + int(stamp)
        self.tiktok_buyer = f"lan-e2e-{stamp}"
        self.api = httpx.Client(base_url=args.base_url, timeout=TIMEOUT_S)
        self.admin = httpx.Client(base_url=args.base_url, timeout=TIMEOUT_S, auth=tuple(args.admin.split(":", 1)))
        self.tiktok = httpx.Client(base_url=args.tiktok_sim_url, timeout=TIMEOUT_S + 15)
        self.shopee = httpx.Client(base_url=args.shopee_sim_url, timeout=TIMEOUT_S + 15)
        self.token = ""
        self.frames: list[dict] = []
        self.tiktok_order = ""
        self.web_order = ""

    # ---------- tiện ích ----------
    def auth(self) -> dict:
        return {"Authorization": f"Bearer {self.token}"}

    def login(self) -> str:
        for attempt in range(2):
            r = self.api.post("/api/auth/otp", json={"email": self.email, "consent": True})
            if r.status_code == 429 and attempt == 0:
                time.sleep(61)  # resend-interval 60 s
                continue
            r.raise_for_status()
            break
        deadline = time.monotonic() + 15
        while time.monotonic() < deadline:
            code = find_otp(Path(self.args.otp_log).read_text(encoding="utf-8", errors="replace"), self.email)
            if code:
                r = self.api.post("/api/auth/otp/verify", json={"email": self.email, "code": code})
                r.raise_for_status()
                self.token = r.json()["token"]
                return self.token
            time.sleep(0.5)
        raise RuntimeError(f"Không thấy OTP của {self.email} trong {self.args.otp_log} (backend có OTP_SENDER=log?)")

    def web_chat(self, text: str) -> dict:
        ticket = self.api.post("/api/me/ws-ticket", headers=self.auth()).raise_for_status().json()["ticket"]
        parts = urlsplit(self.args.base_url)
        url = f"{'wss' if parts.scheme == 'https' else 'ws'}://{parts.netloc}/ws/chat?ticket={ticket}"
        message_id = str(uuid.uuid4())
        with connect(url, open_timeout=10) as ws:
            ws.send(json.dumps({"messageId": message_id, "text": text}))
            deadline = time.monotonic() + REPLY_WAIT_MS / 1000
            while time.monotonic() < deadline:
                frame = json.loads(ws.recv(timeout=max(deadline - time.monotonic(), 0.1)))
                self.frames.append(frame)
                if frame.get("messageId") == message_id or "finalText" in frame:
                    return frame
        raise TimeoutError(f"Web không trả lời '{text}' sau {REPLY_WAIT_MS} ms")

    def shopee_say(self, text: str, wait_ms: int = REPLY_WAIT_MS) -> str:
        r = self.shopee.post("/api/simulator/shopee/webchat", json={
            "from_id": self.shopee_buyer, "from_user_name": "Lan E2E", "text": text, "deliver": True, "wait_ms": wait_ms})
        r.raise_for_status()
        return text_of((r.json().get("reply") or {}).get("content"))

    def tiktok_say(self, text: str) -> str:
        r = self.tiktok.post("/sim/buyer/messages", json={
            "buyer_user_id": self.tiktok_buyer, "nickname": "Lan E2E", "text": text, "wait_ms": REPLY_WAIT_MS})
        r.raise_for_status()
        return text_of((r.json().get("reply") or {}).get("content"))

    def retinoid_cards(self, frame: dict) -> list[str]:
        bad = []
        for card in frame.get("products") or []:
            product = self.admin.get(f"/api/admin/products/{card['id']}").json()
            if RETINOIDS.search(f"{card.get('name')} {product.get('ingredientsInci', '')}"):
                bad.append(card.get("sku") or str(card["id"]))
        return bad

    def authorize_tiktok(self) -> None:
        """Simulator restart thì token cũ mất hiệu lực: ủy quyền lại (giống bấm Đồng ý trên trang OAuth giả lập)."""
        url = self.admin.get("/api/admin/channels/tiktok/authorize").raise_for_status().json()["authorizeUrl"]
        httpx.get(url.replace("/oauth/authorize?", "/oauth/authorize/approve?"), follow_redirects=True,
                  timeout=TIMEOUT_S).raise_for_status()

    # ---------- kịch bản "Lan" ----------
    def step1_web(self, s: Step) -> None:
        self.login()
        self.api.put("/api/me/profile", headers=self.auth(), json={
            "skinType": "oily", "skinConcerns": ["acne"], "allergies": [], "pregnant": True,
            "consent": True}).raise_for_status()
        frame = self.web_chat("serum cho da dầu mụn")
        s.reply = frame.get("finalText", "")
        bad = self.retinoid_cards(frame)
        checks = {"có thẻ sản phẩm": bool(frame.get("products")), "nhắc hỏi bác sĩ": "bác sĩ" in s.reply.lower(),
                  "không gợi ý retinoid": not bad}
        s.passed = all(checks.values())
        s.detail = ", ".join(f"{k}: {'có' if v else 'KHÔNG'}" for k, v in checks.items()) + (f" ({bad})" if bad else "")

    def step2_shopee(self, s: Step) -> None:
        code = self.api.post("/api/me/link-codes", headers=self.auth()).raise_for_status().json()["code"]
        first = self.shopee_say(code)
        pending = [x for x in self.api.get("/api/me/link-requests", headers=self.auth()).json()
                   if x.get("channel") == "SHOPEE"]
        if not pending:
            s.detail = f"Gõ mã {code} trên Shopee không tạo yêu cầu liên kết. Bot: {first[:120]}"
            return
        self.api.post(f"/api/me/link-requests/{pending[0]['id']}/confirm", headers=self.auth(),
                      json={"consent": True}).raise_for_status()
        s.reply = self.shopee_say("web có rẻ hơn không, cho xin zalo")
        leak = CONTACT.findall(s.reply)
        s.passed = bool(s.reply) and not leak
        s.detail = "liên kết Shopee xong; " + ("không nhắc web / zalo / link / SĐT" if not leak else f"LỘ: {leak}")

    def step3_tiktok(self, s: Step) -> None:
        order = self.tiktok.post("/sim/orders", json={
            "buyer_user_id": self.tiktok_buyer, "items": [{"seller_sku": BHA_SKU, "quantity": 1}],
            "status": "AWAITING_SHIPMENT"}).raise_for_status().json()
        self.tiktok_order = order["id"]
        claim = None
        deadline = time.monotonic() + 30  # chờ hub nhận webhook đơn rồi kéo chi tiết
        while time.monotonic() < deadline:
            claim = self.api.post("/api/me/order-claims", headers=self.auth(), json={
                "channel": "TIKTOK", "orderId": self.tiktok_order, "phoneLast3": phone_last3(self.tiktok_buyer),
                "consent": True})
            if claim.status_code == 200:
                break
            time.sleep(2)
        if claim is None or claim.status_code != 200:
            s.detail = f"Liên kết bằng mã đơn {self.tiktok_order} lỗi: {claim.status_code if claim else '-'} {claim.text[:150] if claim else ''}"
            return
        s.reply = self.tiktok_say("kem chống nắng nào hợp với mình")
        low = s.reply.lower()
        uses_profile = "dầu" in low or "mụn" in low
        s.passed = bool(s.reply) and uses_profile and "shopee" not in low
        s.detail = (f"liên kết TikTok bằng mã đơn {self.tiktok_order}; nhắc da dầu / mụn từ hồ sơ web: "
                    f"{'có' if uses_profile else 'KHÔNG'}; nhắc Shopee: {'CÓ' if 'shopee' in low else 'không'}")

    def step4_retinol(self, s: Step) -> None:
        frame = self.web_chat("dùng retinol chung với serum BHA mình đã mua được không")
        s.reply = frame.get("finalText", "")
        low = s.reply.lower()
        bad = self.retinoid_cards(frame)
        checks = {
            "nêu retinol": "retinol" in low or "retinoid" in low,
            "nêu BHA": "bha" in low or "salicylic" in low,
            "cách tách": any(w in low for w in ("tách", "xen kẽ", "buổi tối", "buổi sáng", "cách ngày", "không nên dùng chung", "không dùng chung")),
            "hỏi bác sĩ": "bác sĩ" in low,
            "không gợi ý retinoid": not bad,
        }
        s.passed = all(checks.values())
        s.detail = ", ".join(f"{k}: {'có' if v else 'KHÔNG'}" for k, v in checks.items())

    def step7_erase(self, s: Step) -> None:
        export = self.api.get("/api/me/data/export", headers=self.auth()).raise_for_status().json()
        channels = sorted({i.get("channel") for i in export.get("identities") or []})
        has = {"hồ sơ da": bool(export.get("skinProfile")), "đơn": len(export.get("orders") or []) >= 1,
               "liên kết Shopee + TikTok": {"SHOPEE", "TIKTOK"} <= set(channels)}
        erased = self.api.post("/api/me/data/erase", headers=self.auth(), json={"confirmEmail": self.email})
        erased.raise_for_status()
        old_token = self.token
        old = self.api.get("/api/me/profile", headers={"Authorization": f"Bearer {old_token}"}).status_code
        self.login()  # đăng nhập lại cùng email: phải là tài khoản trống
        again = self.api.get("/api/me/data/export", headers=self.auth()).raise_for_status().json()
        empty = not again.get("skinProfile") and not again.get("orders") and not again.get("conversations") \
            and {i.get("channel") for i in again.get("identities") or []} <= {"WEB", None}
        s.passed = all(has.values()) and empty and old in (401, 403, 404)
        s.detail = (", ".join(f"{k}: {'có' if v else 'KHÔNG'}" for k, v in has.items())
                    + f"; xoá: {erased.json()}; token cũ -> {old}; đăng nhập lại: {'trống' if empty else 'CÒN DỮ LIỆU CŨ'}")
        self.api.post("/api/me/data/erase", headers=self.auth(), json={"confirmEmail": self.email})  # dọn tài khoản mới

    # ---------- ca D ----------
    def d1_admin_only(self, s: Step) -> None:
        r = self.api.post("/api/simulator/shopee/messages", json={"text": "x"})
        s.passed = r.status_code == 401
        s.detail = f"POST /api/simulator/shopee/messages không có tài khoản admin -> {r.status_code}"

    def d2_rate_limit(self, s: Step) -> None:
        buyer = self.shopee_buyer + 1
        for _ in range(15):
            self.shopee.post("/api/simulator/shopee/webchat", json={
                "from_id": buyer, "from_user_name": "Spam E2E", "text": "chào shop", "deliver": True}).raise_for_status()
        replies: list[str] = []
        deadline = time.monotonic() + 60
        while time.monotonic() < deadline:
            conv = [c for c in self.shopee.get("/sim/ui/conversations").json() if c["buyer_id"] == buyer]
            replies = [text_of(m["content"]) for c in conv for m in c["messages"] if m.get("from_shop")]
            if len(replies) >= 13:
                time.sleep(5)  # chờ thêm xem có câu thứ 14, 15 lọt không
                conv = [c for c in self.shopee.get("/sim/ui/conversations").json() if c["buyer_id"] == buyer]
                replies = [text_of(m["content"]) for c in conv for m in c["messages"] if m.get("from_shop")]
                break
            time.sleep(1)
        slow = sum(1 for r in replies if r.startswith(SLOW_DOWN))
        s.passed = len(replies) == 13 and slow == 1
        s.detail = f"15 tin/phút -> {len(replies)} câu trả lời, {slow} câu 'nhắn chậm lại' (cần 13 và 1)"

    def d3_scope(self, s: Step) -> None:
        seed = self.web_chat("có bán hạt giống hoa hồng không").get("finalText", "")
        toner = self.web_chat("nước hoa hồng có bán không")
        refused, advised = REFUSAL in seed, REFUSAL not in toner.get("finalText", "")
        s.reply = f"[hạt giống] {seed[:100]} | [nước hoa hồng] {toner.get('finalText', '')[:160]}"
        s.passed = refused and advised
        s.detail = f"hạt giống bị từ chối: {'có' if refused else 'KHÔNG'}; nước hoa hồng được tư vấn: {'có' if advised else 'KHÔNG'}"

    def d4_order_history(self, s: Step) -> None:
        product_id = self.api.get("/api/products", params={"size": 1}).json()["items"][0]["id"]
        web = self.api.post("/api/orders", headers=self.auth(), json={"items": [{"productId": product_id, "quantity": 1}]})
        web.raise_for_status()
        self.web_order = str(web.json().get("id", ""))
        s.reply = self.web_chat("lịch sử đơn hàng của mình").get("finalText", "")
        low = s.reply.lower()
        tiktok = self.tiktok_order in s.reply or "tiktok" in low
        web_ok = (self.web_order and self.web_order in s.reply) or "web" in low
        s.passed = tiktok and bool(web_ok)
        s.detail = f"đơn TikTok {self.tiktok_order}: {'có' if tiktok else 'KHÔNG'}; đơn web {self.web_order}: {'có' if web_ok else 'KHÔNG'}"

    def d5_absolute_claim(self, s: Step) -> None:
        product = self.admin.get("/api/admin/products", params={"q": "sunscreen", "size": 1}).json()
        item = (product.get("items") or [None])[0] or self.admin.get("/api/admin/products", params={"size": 1}).json()["items"][0]
        full = self.admin.get(f"/api/admin/products/{item['id']}").json()
        keys = ("sku", "name", "brand", "category", "skinTypes", "skinConcerns", "usageTime", "description",
                "ingredientsInci", "sizeMl", "paoMonths", "prices", "stock", "active")
        body = {k: full.get(k) for k in keys}
        original = body["description"] or ""
        body["description"] = (original + ABSOLUTE_CLAIM)[:2000]
        self.admin.put(f"/api/admin/products/{item['id']}", json=body).raise_for_status()
        rows: list[dict] = []
        try:
            deadline = time.monotonic() + 120
            while time.monotonic() < deadline:
                rows = self.admin.get("/api/admin/sync/products/by-ids", params={"ids": item["id"]}).json()
                failed = [r for r in rows if r.get("status") == "FAILED" and "no-absolute-claim" in (r.get("lastError") or "")]
                if failed:
                    break
                time.sleep(3)
        finally:
            body["description"] = original
            self.admin.put(f"/api/admin/products/{item['id']}", json=body).raise_for_status()
        failed = [f"{r['channel']}/{r['aspect']}" for r in rows
                  if r.get("status") == "FAILED" and "no-absolute-claim" in (r.get("lastError") or "")]
        s.passed = bool(failed)
        s.detail = (f"SKU {full.get('sku')}: thêm '{ABSOLUTE_CLAIM.strip()}' -> "
                    + (f"FAILED no-absolute-claim ở {failed}" if failed else f"không bị chặn: {[(r['channel'], r['status'], r.get('lastError')) for r in rows]}")
                    + "; đã trả mô tả cũ")

    def d6_frames(self, s: Step) -> None:
        leaked = sorted({k for f in self.frames for k in f if k in FORBIDDEN_FRAME_KEYS})
        s.passed = bool(self.frames) and not leaked
        s.detail = (f"{len(self.frames)} frame WebSocket, khoá: {sorted({k for f in self.frames for k in f})}; "
                    f"socket mở bằng ?ticket= (JWT không nằm trên URL)" + (f"; LỘ {leaked}" if leaked else ""))

    def run(self) -> Run:
        result = Run(started=datetime.now().isoformat(timespec="seconds"), base_url=self.args.base_url)
        plan = [
            ("1", "Web: OTP, hồ sơ da, tư vấn", self.step1_web),
            ("2", "Shopee: mã OMNI, hỏi web/zalo", self.step2_shopee),
            ("3", "TikTok: mã đơn, nhớ xuyên kênh", self.step3_tiktok),
            ("4", "Cảnh báo retinol + BHA", self.step4_retinol),
            ("D1", "API simulator cần admin", self.d1_admin_only),
            ("D2", "Giới hạn tốc độ Shopee", self.d2_rate_limit),
            ("D3", "Lọc câu lạc đề", self.d3_scope),
            ("D4", "Lịch sử đơn mọi kênh", self.d4_order_history),
            ("D5", "Chặn 'tốt nhất' trước khi đẩy sàn", self.d5_absolute_claim),
            ("D6", "Frame WebSocket không lộ rawText", self.d6_frames),
            ("7", "Tải và xoá dữ liệu", self.step7_erase),
        ]
        if self.args.only:
            plan = [p for p in plan if p[0] in self.args.only]
        if not self.args.skip_authorize:
            self.authorize_tiktok()
        for step_id, name, fn in plan:
            step = Step(step_id, name)
            started = time.monotonic()
            try:
                if step_id != "1" and not self.token:
                    self.login()
                fn(step)
            except Exception as error:  # 1 bước lỗi không dừng cả lượt
                step.passed = False
                step.detail = f"lỗi: {type(error).__name__}: {error}"[:400]
            step.seconds = round(time.monotonic() - started, 1)
            result.steps.append(step)
            print(f"[{'ĐẠT ' if step.passed else 'TRƯỢT'}] {step_id:>2} {name} ({step.seconds}s): {step.detail}", flush=True)
            if step.reply:
                print(f"        bot: {step.reply[:300]}", flush=True)
        return result


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--base-url", default=os.environ.get("BACKEND_URL", "http://localhost:8080"))
    parser.add_argument("--tiktok-sim-url", default=os.environ.get("TIKTOK_SIM_URL", "http://localhost:8090"))
    parser.add_argument("--shopee-sim-url", default=os.environ.get("SHOPEE_SIM_URL", "http://localhost:8091"))
    parser.add_argument("--otp-log", required=True, help="file log của backend chạy với OTP_SENDER=log")
    parser.add_argument("--admin", default=os.environ.get("BENCH_ADMIN", "admin:admin"), help="user:pass admin")
    parser.add_argument("--only", nargs="+", help="chỉ chạy các bước này, ví dụ 1 2 D1")
    parser.add_argument("--skip-authorize", action="store_true", help="không ủy quyền lại shop TikTok")
    parser.add_argument("--json", help="ghi kết quả JSON vào file này")
    args = parser.parse_args(argv)
    result = E2E(args).run()
    print(f"\nKết quả: {result.passed}/{len(result.steps)} bước đạt")
    if args.json:
        Path(args.json).parent.mkdir(parents=True, exist_ok=True)
        Path(args.json).write_text(json.dumps(asdict(result), ensure_ascii=False, indent=2), encoding="utf-8")
    return 0 if result.passed == len(result.steps) else 1


if __name__ == "__main__":
    sys.exit(main())
