"""Tool get_promotions + khuyên mua ngay hay đợi (US-34, T-34.1, UC-17).

Đọc `GET {BACKEND_URL}/api/promotions?channel=&sku=&upcomingDays=7` (công khai). Kênh owned (WEB) đọc cả 3 kênh để
so giá; kênh sàn chỉ đọc đúng kênh đó và không nhắc kênh khác. Mọi con số và quyết định do code (C-07), LLM không
tham gia: câu trả lời ghép từ JSON.

Luật "đợi" (BR của UC-17): chỉ khuyên đợi khi có khuyến mãi của đúng kênh đang xét, bắt đầu trong ≤ 7 ngày, và giá
sau khuyến mãi thấp hơn giá hiện tại ≥ 10%. Trên kênh owned, "giá hiện tại" là giá thấp nhất đang có ở các kênh
(chặt hơn: không khuyên đợi nếu kênh khác đã rẻ ngang). Còn lại khuyên mua ngay.
"""

import re
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone

import httpx

from app.agent.followup import _products_named
from app.rag.search import ProductRow, _vnd, channel_price
from app.tools.internal_api import _base

UPCOMING_DAYS = 7
WAIT_THRESHOLD = 0.10
# 2 s → 5 s (T-58.1): backend trên Supabase (Sydney, ~170 ms mỗi câu SQL) trả API public mất 1–2 s; 2 s làm
# brain báo "chưa xem được khuyến mãi" (bench 08/12). Hub chờ brain tối đa 10 s.
TIMEOUT_S = 5.0
VN = timezone(timedelta(hours=7))
CHANNEL_LABELS = {"WEB": "web", "SHOPEE": "Shopee", "TIKTOK": "TikTok Shop"}
OWNED_CHANNELS = ("WEB", "SHOPEE", "TIKTOK")

_ASK = re.compile(
    r"khuyến mãi|khuyến mại|\bsale\b|giảm giá|voucher|mã giảm|\bdeal\b|flash ?sale|ưu đãi|"
    r"mua ngay|nên đợi|có nên chờ|nên chờ|đợi sale|chờ sale|kênh nào rẻ|mua ở đâu rẻ|ở đâu rẻ"
)
UNAVAILABLE = "Shop chưa xem được khuyến mãi lúc này, bạn nhắn lại sau ít phút giúp shop nhé."


@dataclass(frozen=True)
class Promo:
    channel: str
    type: str
    name: str
    starts: datetime
    ends: datetime
    status: str
    voucher_code: str | None
    discount_amount: int | None
    min_order: int
    sale_prices: dict[str, int]  # sku → giá sale (flash sale)


class PromotionsUnavailable(Exception):
    pass


def asks_promotions(text: str) -> bool:
    return bool(_ASK.search(text.lower()))


def _time(value: str) -> datetime:
    return datetime.fromisoformat(value.replace("Z", "+00:00"))


def fetch_promotions(channel: str, sku: str | None = None, client: httpx.Client | None = None) -> list[Promo]:
    params = {"channel": channel, "upcomingDays": UPCOMING_DAYS}
    if sku:
        params["sku"] = sku
    url = _base() + "/api/promotions"
    try:
        response = (client.get(url, params=params) if client is not None
                    else httpx.get(url, params=params, timeout=TIMEOUT_S))
    except httpx.HTTPError as error:
        raise PromotionsUnavailable(type(error).__name__) from None
    if response.status_code >= 300:
        raise PromotionsUnavailable(f"HTTP {response.status_code}")
    promos = []
    for raw in response.json():
        promos.append(Promo(
            channel=str(raw.get("channel")),
            type=str(raw.get("type")),
            name=str(raw.get("name") or ""),
            starts=_time(raw["startsAt"]),
            ends=_time(raw["endsAt"]),
            status=str(raw.get("status")),
            voucher_code=raw.get("voucherCode"),
            discount_amount=raw.get("discountAmount"),
            min_order=int(raw.get("minOrderAmount") or 0),
            sale_prices={str(item["sku"]): int(item["salePrice"]) for item in raw.get("items") or []},
        ))
    return promos


def _when(moment: datetime) -> str:
    local = moment.astimezone(VN)
    return local.strftime("%Hh%M %d/%m").replace("h00", "h")


def _effective(price: int, promo: Promo, sku: str) -> int | None:
    """Giá sau khuyến mãi cho 1 sản phẩm, None nếu khuyến mãi không áp được."""
    if promo.type == "FLASH_SALE":
        return promo.sale_prices.get(sku)
    if promo.type == "VOUCHER" and promo.discount_amount and price >= promo.min_order:
        return max(price - int(promo.discount_amount), 0)
    return None


@dataclass(frozen=True)
class ChannelOffer:
    channel: str
    list_price: int
    now_price: int
    now_promo: Promo | None
    upcoming: tuple[tuple[Promo, int], ...]  # (khuyến mãi sắp tới, giá sau khuyến mãi)


def offers_for(row: ProductRow, promos: list[Promo], channels: tuple[str, ...], now: datetime) -> list[ChannelOffer]:
    offers = []
    for channel in channels:
        list_price = channel_price(row, channel, owned=channel == "WEB")
        if list_price is None:
            continue
        mine = [promo for promo in promos if promo.channel == channel]
        now_price, now_promo = list_price, None
        for promo in mine:
            if promo.starts <= now < promo.ends:
                price = _effective(list_price, promo, row.sku)
                if price is not None and price < now_price:
                    now_price, now_promo = price, promo
        upcoming = []
        for promo in mine:
            if now < promo.starts <= now + timedelta(days=UPCOMING_DAYS):
                price = _effective(list_price, promo, row.sku)
                if price is not None:
                    upcoming.append((promo, price))
        upcoming.sort(key=lambda pair: (pair[1], pair[0].starts))
        offers.append(ChannelOffer(channel, list_price, now_price, now_promo, tuple(upcoming)))
    return offers


@dataclass(frozen=True)
class Advice:
    wait: bool
    channel: str
    price: int
    promo: Promo | None


def advise(offers: list[ChannelOffer]) -> Advice | None:
    """Mua ngay ở kênh rẻ nhất lúc này, trừ khi có khuyến mãi sắp tới rẻ hơn ≥ 10% (luật UC-17)."""
    if not offers:
        return None
    best = min(offers, key=lambda offer: (offer.now_price, OWNED_CHANNELS.index(offer.channel)))
    waits = [
        (price, promo, offer.channel)
        for offer in offers
        for promo, price in offer.upcoming
        if price <= best.now_price * (1 - WAIT_THRESHOLD)
    ]
    if waits:
        price, promo, channel = min(waits, key=lambda wait: (wait[0], wait[1].starts))
        return Advice(True, channel, price, promo)
    return Advice(False, best.channel, best.now_price, best.now_promo)


def _promo_phrase(promo: Promo) -> str:
    if promo.type == "VOUCHER":
        cond = f" cho đơn từ {_vnd(promo.min_order)}" if promo.min_order else ""
        return f"voucher {promo.voucher_code} giảm {_vnd(int(promo.discount_amount or 0))}{cond}"
    return f"flash sale \"{promo.name}\"" if promo.name else "flash sale"


def product_answer(row: ProductRow, offers: list[ChannelOffer], owned: bool, now: datetime) -> str:
    advice = advise(offers)
    if advice is None:
        return f"{row.name} hiện chưa bán trên kênh này ạ."
    lines = [f"{row.brand} — {row.name}:"]
    for offer in offers:
        where = f"{CHANNEL_LABELS[offer.channel]}: " if owned else "Giá hiện tại: "
        text = where + _vnd(offer.list_price)
        if offer.now_promo is not None:
            text += (f", đang có {_promo_phrase(offer.now_promo)} còn {_vnd(offer.now_price)}"
                     f" (đến {_when(offer.now_promo.ends)})")
        for promo, price in offer.upcoming:
            text += f"; sắp có {_promo_phrase(promo)} từ {_when(promo.starts)}, còn {_vnd(price)}"
        lines.append("- " + text)
    place = f" trên {CHANNEL_LABELS[advice.channel]}" if owned else ""
    if advice.wait:
        lines.append(
            f"Shop khuyên bạn nên đợi: từ {_when(advice.promo.starts)}{place} giá còn {_vnd(advice.price)},"
            f" rẻ hơn giá thấp nhất hiện tại ít nhất {round(WAIT_THRESHOLD * 100)}%."
        )
    else:
        reason = ("không có khuyến mãi nào trong 7 ngày tới rẻ hơn từ 10% trở lên"
                  if any(offer.upcoming for offer in offers)
                  else "7 ngày tới chưa có khuyến mãi mới cho sản phẩm này")
        lines.append(f"Shop khuyên bạn mua ngay{place} với giá {_vnd(advice.price)}: {reason}.")
    return "\n".join(lines)


def list_answer(promos: list[Promo], owned: bool, now: datetime) -> str:
    if not promos:
        return "Hiện shop chưa có khuyến mãi nào trong 7 ngày tới ạ."
    promos = sorted(promos, key=lambda promo: (promo.starts > now, promo.starts))[:6]
    lines = ["Khuyến mãi của shop:"]
    for promo in promos:
        where = f"[{CHANNEL_LABELS.get(promo.channel, promo.channel)}] " if owned else ""
        when = (f"đang chạy đến {_when(promo.ends)}" if promo.starts <= now
                else f"từ {_when(promo.starts)} đến {_when(promo.ends)}")
        detail = _promo_phrase(promo)
        if promo.type == "FLASH_SALE" and promo.sale_prices:
            detail += f" ({len(promo.sale_prices)} sản phẩm)"
        lines.append(f"- {where}{detail}, {when}")
    lines.append("Bạn hỏi tên sản phẩm cụ thể, shop tính giá sau khuyến mãi và khuyên mua ngay hay nên đợi.")
    return "\n".join(lines)


def answer_promotions(
    text: str,
    rows: list[ProductRow],
    *,
    channel: str,
    owned: bool,
    now: datetime | None = None,
    client: httpx.Client | None = None,
) -> str:
    now = now or datetime.now(timezone.utc)
    channels = OWNED_CHANNELS if owned else (channel.upper(),)
    named = _products_named(text, rows)
    row = named[0] if named else None
    try:
        promos = [promo for ch in channels for promo in fetch_promotions(ch, row.sku if row else None, client)]
    except PromotionsUnavailable:
        return UNAVAILABLE
    if row is None:
        return list_answer(promos, owned, now)
    return product_answer(row, offers_for(row, promos, channels, now), owned, now)
