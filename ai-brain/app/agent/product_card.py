"""Gắn thẻ sản phẩm để web hiện ảnh. Owner: ChienPX.

Widget chỉ vẽ ảnh khi câu có dòng "1. Thương hiệu — Tên — 1.290.000đ". Từ T-43.3 brain trả thêm danh sách sản phẩm
của các dòng đó (card_products) để widget không phải tải cả catalog.
"""

import re

from app.rag.search import ProductRow, channel_price, fold, suggestion_lines
from app.schemas import HistoryTurn, SuggestedProduct
from app.tools.price_stock import SKU

_IMAGE = ("ảnh", "hình ảnh", "hình sản phẩm", "xem hình")
_CARD_LINE = re.compile(r"(?m)^\d+\.\s+.+\s—\s+.+\s—\s+\d")
# Cùng mẫu với PRODUCT_LINE ở web/src/features/chat/suggestionCards.tsx.
_CARD_PARTS = re.compile(r"^\d+\.\s+(.+?)\s+—\s+(.+?)\s+—\s+\d{1,3}(?:\.\d{3})*đ$")
MAX_CARD_PRODUCTS = 5
_AMOUNT = re.compile(r"(\d{1,3}(?:\.\d{3})+)\s*đ")
ASK_WHICH = "Bạn gửi giúp shop mã hoặc tên sản phẩm để shop lấy đúng ảnh."
NOT_ON_CHANNEL = "Sản phẩm này hiện chưa bán trên kênh này ạ."


# M-02 (T-58.2): tên ngắn hơn ngưỡng này chỉ khớp khi câu nhắc cả hãng (tránh gắn nhầm thẻ cho chữ chung chung).
SHORT_NAME = 12


def _compact(text: str) -> str:
    """Bỏ dấu, khoảng trắng, dấu câu: "Sensibio H2O" và "Sensibioh2o" cùng thành "sensibioh2o"."""
    return re.sub(r"[^0-9a-z]", "", fold(text))


def mentions(row: ProductRow, folded: str, compact: str) -> bool:
    """Câu (đã bỏ dấu `folded`, đã gọn `compact`) có nhắc sản phẩm này không (M-02, T-58.2).

    Tên dài: khớp nguyên tên bỏ dấu, hoặc bản gọn (bỏ khoảng trắng, dấu câu). Tên ngắn (< SHORT_NAME): phải có cả hãng
    trong câu và tên đứng thành từ riêng, hoặc "hãng + tên" viết liền. Tên trùng đúng tên hãng ("garnier") không khớp.
    """
    name = fold(row.name).strip()
    brand = fold(row.brand).strip()
    if not name or name == brand:
        return False
    compact_name = _compact(row.name)
    if len(name) >= SHORT_NAME:
        return name in folded or (len(compact_name) >= 10 and compact_name in compact)
    if not brand or brand not in folded:
        return _compact(row.brand + row.name) in compact if len(compact_name) >= 4 else False
    return bool(re.search(r"(?<!\w)" + re.escape(name) + r"(?!\w)", folded)) or (
        len(compact_name) >= 6 and compact_name in compact
    )


def mentioned_rows(text: str, rows: list[ProductRow]) -> list[ProductRow]:
    """Sản phẩm được nhắc đích danh trong câu (cùng cách khớp với thẻ)."""
    folded, compact = fold(text), _compact(text)
    return [row for row in rows if mentions(row, folded, compact)]


# Câu hỏi kiến thức / cách phối (09/12): không phải xin gợi ý nên không gắn thẻ sản phẩm. So trên bản bỏ dấu.
_KNOWLEDGE = re.compile(
    r"\b(la gi|la sao|tac dung|cong dung|dung (chung|cung|ket hop|xen ke)|ket hop|phoi|vi sao|tai sao"
    r"|khac (nhau|gi)|co hai|co an toan|co gay|co bi|bao lau|thu tu|truoc hay sau|hoat dong the nao)\b"
)
# Khách vẫn đang xin gợi ý / hỏi mua thì không tính là câu hỏi kiến thức.
_ASKS_PRODUCTS = re.compile(
    r"\b(goi y|de xuat|recommend|nen (dung|mua|chon) (gi|san pham|loai|mon|hang|cai)|san pham nao|loai nao|mon nao"
    r"|hang nao|mua (gi|loai|san pham)|tu van (san pham|giup|cho)|shop co (san pham|loai|mon))\b"
)


def asks_knowledge(text: str) -> bool:
    """Câu hỏi kiến thức ("retinol dùng chung AHA được không", "niacinamide là gì"), không kèm ý xin gợi ý."""
    folded = fold(text)
    return bool(_KNOWLEDGE.search(folded)) and not _ASKS_PRODUCTS.search(folded)


def asks_for_image(text: str) -> bool:
    lowered = text.lower()
    return any(phrase in lowered for phrase in _IMAGE)


def product_named(text: str, rows: list[ProductRow]) -> ProductRow | None:
    folded, compact = fold(text), _compact(text)
    found = SKU.search(text.upper())
    if found:
        sku = found.group(0)
        for row in rows:
            if row.sku.upper() == sku:
                return row
    named = [row for row in rows if mentions(row, folded, compact)]
    if not named:
        return None
    named.sort(key=lambda row: len(row.name), reverse=True)
    return named[0]


def product_from_history(history: list[HistoryTurn], rows: list[ProductRow]) -> ProductRow | None:
    for turn in reversed(history):
        row = product_named(turn.content, rows)
        if row is not None:
            return row
    return None


def image_reply(text: str, history: list[HistoryTurn], rows: list[ProductRow], channel: str, owned: bool) -> str:
    row = product_named(text, rows) or product_from_history(history, rows)
    if row is None:
        return ASK_WHICH
    lines = suggestion_lines([row], channel, owned)
    if not lines:
        return NOT_ON_CHANNEL
    return f"{lines[0]}\nĐây là ảnh sản phẩm ạ."


def ensure_product_cards(reply: str, rows: list[ProductRow], channel: str, owned: bool) -> str:
    """Thêm dòng thẻ cho sản phẩm được nhắc, để widget hiện ảnh. Không đụng câu đã có thẻ."""
    if "Gợi ý trong shop:" in reply or _CARD_LINE.search(reply):
        return reply
    found: list[ProductRow] = []
    folded, compact = fold(reply), _compact(reply)
    # T-45.5: catalog có nhiều SKU cùng / gần trùng tên mà khác giá ("Bioderma Sébium Sensitive" 399k và "Sébium
    # sensitive" 326k; 5 SKU "Nivea Creme"). Câu có nêu giá thì chỉ lấy SKU có giá đó, để thẻ khớp đúng giá trong câu.
    first_at: dict[int, int] = {}
    for match in _AMOUNT.finditer(reply):
        first_at.setdefault(int(match.group(1).replace(".", "")), match.start())
    amounts = set(first_at)

    def mentioned_at(row: ProductRow) -> int:
        """Vị trí giá đầu tiên của SKU này trong câu (không có thì cuối cùng)."""
        prices = (row.price_web, row.price_shopee, row.price_tiktok)
        return min((first_at[p] for p in prices if p in first_at), default=len(reply))

    # Cùng tên (dài trước), SKU có giá được nhắc sớm nhất trước: câu nêu giá cả 3 SKU "Cetaphil Gentle Skin Cleanser"
    # (420k, 328k, 289k) thì thẻ theo SKU câu nói đầu tiên, không theo thứ tự catalog (09/12).
    for row in sorted(rows, key=lambda item: (-len(item.name), mentioned_at(item))):
        if not mentions(row, folded, compact):
            continue
        if amounts and not amounts & {row.price_web, row.price_shopee, row.price_tiktok}:
            continue
        if any(row.name.casefold() in earlier.name.casefold() for earlier in found):
            continue
        found.append(row)
        if len(found) == 3:
            break
    lines = suggestion_lines(found, channel, owned)
    if not lines:
        return reply
    return "Gợi ý trong shop:\n" + "\n".join(lines) + "\n" + reply


def card_products(reply: str, rows: list[ProductRow], channel: str, owned: bool) -> list[SuggestedProduct]:
    """Sản phẩm của các dòng thẻ trong reply, đúng thứ tự, bỏ trùng, tối đa MAX_CARD_PRODUCTS (T-43.3).

    Đọc lại chính dòng thẻ brain vừa viết nên bắt đủ mọi nguồn (gợi ý, ensure_product_cards, ảnh). Dòng không khớp
    hãng + tên của catalog thì bỏ, không đoán.
    """
    by_identity: dict[tuple[str, str], list[ProductRow]] = {}
    for row in rows:
        by_identity.setdefault((row.brand.casefold(), row.name.casefold()), []).append(row)
    found: list[SuggestedProduct] = []
    seen: set[str] = set()
    for raw in reply.splitlines():
        match = _CARD_PARTS.match(raw.strip().replace("**", ""))
        if not match:
            continue
        same_name = by_identity.get((match.group(1).strip().casefold(), match.group(2).strip().casefold()), [])
        # Cùng hãng + tên mà nhiều SKU: lấy SKU có giá kênh này đúng bằng giá trên dòng thẻ (T-45.5).
        line_price = int(_AMOUNT.search(raw).group(1).replace(".", ""))
        row = next((r for r in same_name if channel_price(r, channel, owned) == line_price and r.sku not in seen),
                   None)
        if row is None or row.sku in seen:
            continue
        price = channel_price(row, channel, owned)
        if price is None:
            continue
        seen.add(row.sku)
        found.append(SuggestedProduct(sku=row.sku, brand=row.brand, name=row.name, price=price, category=row.category))
        if len(found) == MAX_CARD_PRODUCTS:
            break
    return found
