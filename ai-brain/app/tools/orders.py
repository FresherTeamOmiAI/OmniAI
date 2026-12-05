"""Tool get_orders_all_channels (US-23, T-23.2).

Đọc `GET /api/internal/customers/{id}/orders?limit=` (OrderHistoryView, T-23.1): đơn ở mọi kênh khách đã liên kết,
mới nhất trước. Backend đã lọc đơn của kênh chưa liên kết, brain chỉ định dạng. Câu trả lời ghép tất định từ JSON,
LLM không đụng vào. Kênh sàn (Shopee, TikTok) không được nhắc kênh khác, nên ở đó chỉ liệt kê sản phẩm và ngày, không
ghi tên kênh của đơn (decisions #77).
"""

from dataclasses import dataclass
from datetime import datetime

import httpx

from app.tools.internal_api import InternalApiError, get_json

ORDER_LIMIT = 5
CHANNEL_LABELS = {"WEB": "web", "SHOPEE": "Shopee", "TIKTOK": "TikTok Shop"}
NOT_LINKED = (
    "Shop chưa biết bạn là ai nên chưa xem được đơn. Bạn đăng nhập trên web của shop, hoặc liên kết tài khoản "
    "bằng mã OMNI để shop xem đơn ở mọi kênh nhé."
)
NOT_LINKED_MARKETPLACE = (
    "Shop chưa xem được lịch sử mua của bạn vì tài khoản chưa được liên kết. Bạn gửi mã liên kết OMNI (lấy trong "
    "tài khoản của bạn ở shop) để shop xem giúp nhé."
)
UNAVAILABLE = "Shop chưa xem được đơn hàng lúc này, bạn nhắn lại sau ít phút giúp shop nhé."
NO_ORDERS = "Shop chưa thấy đơn nào của bạn ở các kênh đã liên kết."

_ASK_ORDERS = (
    "đã mua gì", "mua gì rồi", "mua những gì", "từng mua", "đã mua những", "lịch sử mua", "lịch sử đơn",
    "đơn hàng của mình", "đơn của mình", "đơn hàng của em", "đơn của em", "đơn hàng của tôi", "đơn của tôi",
    "đơn gần nhất", "đơn mới nhất", "mua lần trước", "lần trước mua", "đơn cũ",
)


@dataclass(frozen=True)
class OrderLine:
    name: str
    quantity: int
    sku: str = ""


@dataclass(frozen=True)
class Order:
    channel: str
    created_at: str
    lines: tuple[OrderLine, ...]


def asks_for_orders(text: str) -> bool:
    lowered = text.lower()
    return any(phrase in lowered for phrase in _ASK_ORDERS)


def fetch_orders(customer_id: int, limit: int = ORDER_LIMIT, client: httpx.Client | None = None):
    """(đơn, kênh đã liên kết, còn đơn cũ hơn) hoặc None nếu khách không có ở backend."""
    body = get_json(f"/api/internal/customers/{customer_id}/orders", params={"limit": limit}, client=client)
    if body is None:
        return None
    orders = tuple(
        Order(
            channel=str(order.get("channel") or ""),
            created_at=str(order.get("createdAt") or ""),
            lines=tuple(
                OrderLine(
                    str(item.get("name") or item.get("sku") or ""),
                    int(item.get("quantity") or 0),
                    str(item.get("sku") or ""),
                )
                for item in order.get("items") or []
            ),
        )
        for order in body.get("orders") or []
    )
    return orders, tuple(body.get("linkedChannels") or ()), bool(body.get("hasMore"))


def _date(value: str) -> str:
    try:
        return datetime.fromisoformat(value.replace("Z", "+00:00")).strftime("%d/%m/%Y")
    except ValueError:
        return ""


def format_orders(orders, linked: tuple[str, ...], has_more: bool, owned: bool) -> str:
    if not orders:
        return NO_ORDERS
    lines = []
    for index, order in enumerate(orders, 1):
        items = ", ".join(f"{line.name} x{line.quantity}" for line in order.lines) or "(không có dòng hàng)"
        when = _date(order.created_at)
        where = f" · {CHANNEL_LABELS.get(order.channel, order.channel)}" if owned else ""
        lines.append(f"{index}. {when}{where}: {items}".replace(". :", ".:"))
    head = "Các đơn gần đây của bạn"
    if owned and linked:
        head += " (kênh đã liên kết: " + ", ".join(CHANNEL_LABELS.get(c, c) for c in linked) + ")"
    text = head + ":\n" + "\n".join(lines)
    if has_more:
        text += "\nCòn đơn cũ hơn, bạn xem đủ trong mục Đơn hàng của tài khoản." if owned else "\nCòn đơn cũ hơn nữa."
    return text


def answer_orders(customer_id: int | None, owned: bool, client: httpx.Client | None = None) -> str:
    if customer_id is None:
        return NOT_LINKED if owned else NOT_LINKED_MARKETPLACE
    try:
        found = fetch_orders(customer_id, client=client)
    except InternalApiError:
        return UNAVAILABLE
    if found is None:
        return NO_ORDERS
    orders, linked, has_more = found
    return format_orders(orders, linked, has_more, owned)
