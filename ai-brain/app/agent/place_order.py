"""Khách nhờ lên đơn trong chat ("tạo đơn mua cho tôi", "chốt đơn 2 hộp"). US-59, T-59.3.

Brain chỉ nhận ra ý định, chọn sản phẩm và số lượng bằng code tất định, rồi trả `order_request` cho hub. Hub mới là
bên lên đơn trên sàn (giữ danh tính kênh, giá, khuyến mãi) và ghép câu tóm tắt đơn (decisions #110). Brain không nói
số tiền ở đây để không lệch với đơn thật.

Chọn sản phẩm theo thứ tự: nêu trong câu → câu trước của khách trong cùng cuộc chat → câu bot vừa nói về đúng 1 sản
phẩm → sản phẩm khách quan tâm gần nhất ở kênh khác (khách đã liên kết, T-59.2). Không ra thì hỏi lại.
"""

import re
from dataclasses import dataclass

from app.agent.product_card import mentioned_rows, product_named
from app.rag.search import ProductRow, channel_price, fold, suggestion_lines
from app.schemas import HistoryTurn
from app.tools.interests import fetch_interests
from app.tools.price_stock import resolve_sku

MAX_QUANTITY = 20
# So trên câu đã bỏ dấu. "đặt hàng" nằm trong "đã đặt hàng", "đặt hàng thế nào" nên có danh sách loại trừ.
_ASK = re.compile(
    r"\b(tao|len|chot|dat) don\b|\bdat (hang|mua)\b|\bmua (luon|giup|ho)\b|"
    r"\bmua (cho|giup|ho) (minh|toi|em|tui|chi|anh)\b|\b(lay|gui) (cho|giup) (minh|toi|em|tui) \d+ (hop|chai|tuyp|lo|cai|goi)\b"
)
_NOT_ASK = re.compile(
    r"\b(lam sao|nhu the nao|the nao|cach|huong dan|da dat|dat roi|huy|chua nhan|chua giao|bao gio|khi nao|"
    r"o dau|duoc khong ha|co can|nen|phi ship bao nhieu)\b"
)
_QUANTITY = re.compile(r"\b(\d{1,2})\s*(hop|chai|tuyp|lo|cai|goi|san pham|sp|bo|tube|lon)\b")

ASK_WHICH = "Bạn muốn đặt sản phẩm nào ạ? Bạn gửi giúp shop tên hoặc mã sản phẩm để shop lên đơn đúng món nhé."
OUT_OF_STOCK = "{name} hiện hết hàng nên shop chưa lên đơn được ạ. Bạn muốn shop gợi ý món tương tự không?"
NOT_ON_CHANNEL = "{name} hiện chưa bán trên kênh này nên shop chưa lên đơn được ạ."
PLACING = "Shop đang lên đơn {name} x{quantity} cho bạn, bạn chờ shop xíu nhé."
WEB_GUIDE = (
    "Trên web bạn bấm vào thẻ sản phẩm bên dưới rồi chọn Đặt thử để lên đơn {name} nhé. "
    "Shop giữ đúng giá và khuyến mãi đang chạy lúc bạn đặt."
)


@dataclass(frozen=True)
class OrderPick:
    row: ProductRow
    quantity: int
    # text | history | interest: lấy sản phẩm từ đâu (ghi vào warnings để soát).
    source: str


def asks_place_order(text: str) -> bool:
    folded = fold(text)
    return bool(_ASK.search(folded)) and not _NOT_ASK.search(folded)


def quantity_of(text: str) -> int:
    found = _QUANTITY.search(fold(text))
    if not found:
        return 1
    return max(1, min(MAX_QUANTITY, int(found.group(1))))


def _by_sku(rows: list[ProductRow], sku: str | None) -> ProductRow | None:
    if not sku:
        return None
    wanted = sku.upper()
    return next((row for row in rows if row.sku.upper() == wanted), None)


def pick_product(
    text: str,
    history: list[HistoryTurn],
    rows: list[ProductRow],
    customer_id: int | None,
    fetch=None,
) -> OrderPick | None:
    quantity = quantity_of(text)
    row = product_named(text, rows) or _by_sku(rows, resolve_sku(text, rows))
    if row is not None:
        return OrderPick(row, quantity, "text")
    for turn in reversed(history):
        if turn.role == "user":
            row = product_named(turn.content, rows)
        else:
            # Câu bot hay liệt kê nhiều món: chỉ tin khi nó nói về đúng 1 sản phẩm.
            named = {r.sku for r in mentioned_rows(turn.content, rows)}
            row = _by_sku(rows, next(iter(named))) if len(named) == 1 else None
        if row is not None:
            return OrderPick(row, quantity, "history")
    for interest in (fetch or fetch_interests)(customer_id):
        row = _by_sku(rows, interest.sku)
        if row is not None:
            return OrderPick(row, quantity, "interest")
    return None


def display_name(row: ProductRow) -> str:
    """"CeraVe Foaming Cleanser" chứ không "CeraVe CeraVe Foaming Cleanser" khi tên đã có hãng."""
    if row.brand and fold(row.name).startswith(fold(row.brand)):
        return row.name
    return f"{row.brand} {row.name}".strip()


def place_order_reply(pick: OrderPick | None, channel: str, owned: bool) -> tuple[str, bool]:
    """(câu trả lời, có gửi order_request cho hub không). Kênh web không lên đơn hộ, chỉ hướng dẫn đặt."""
    if pick is None:
        return ASK_WHICH, False
    name = display_name(pick.row)
    if channel.upper() == "WEB" or owned:
        lines = suggestion_lines([pick.row], channel, owned)
        guide = WEB_GUIDE.format(name=name)
        return (f"{lines[0]}\n{guide}" if lines else guide), False
    if channel_price(pick.row, channel, owned) is None:
        return NOT_ON_CHANNEL.format(name=name), False
    if not pick.row.in_stock:
        return OUT_OF_STOCK.format(name=name), False
    return PLACING.format(name=name, quantity=pick.quantity), True
