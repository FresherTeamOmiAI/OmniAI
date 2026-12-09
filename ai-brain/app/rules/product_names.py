"""Bỏ câu LLM nêu hãng / sản phẩm không có trong các dòng sản phẩm vừa đưa cho nó (US-10, T-10.4).

Tất định, cùng cách làm với grounding.py: tách câu, câu nào nhắc một hãng "biết tới" mà hãng đó không nằm trong
các dòng sản phẩm của prompt lượt này thì bỏ câu đó, thêm mã cảnh báo và một câu nhắc. "Hãng biết tới" là mọi hãng
trong catalog của shop cộng danh sách hãng hay gặp ở Việt Nam mà shop không bán (EXTERNAL_BRANDS). Tên sản phẩm bịa
của một hãng có trong prompt thì chưa bắt được (cần so tên đầy đủ, để sau).
"""

import re
import unicodedata
from collections.abc import Iterable

CODE = "grounding:product"
NOTE = "Shop chỉ tư vấn các sản phẩm đang bán trong shop ạ."

# Hãng mỹ phẩm phổ biến ở VN không có trong catalog (shared/catalog/products.csv, 2026-12). Thêm khi gặp trong bench.
EXTERNAL_BRANDS = (
    "Innisfree", "Laneige", "Senka", "Sunplay", "Skin Aqua", "Anessa", "Obagi", "SkinCeuticals", "Murad", "Clinique",
    "Estee Lauder", "SK-II", "Cocoon", "Hatomugi", "Melano CC", "Naruko", "Emmié", "Kose", "Muji", "Dr.Ceuracle",
    "Goodal", "Axis-Y", "Beplain", "Rohto", "Mamonde", "Hera", "Whoo", "The Face Shop", "Nature Republic", "Etude",
    "Missha", "3CE", "Romand", "Maybelline", "Lancôme", "Dior", "Chanel", "Bobbi Brown", "Drunk Elephant", "Tatcha",
    "Glow Recipe", "Sunday Riley", "First Aid Beauty", "Neogen", "Jumiso", "Medicube", "Dr.Jart+", "Banila Co",
    "Heimish", "Huxley", "Thorakao", "Eveline", "Bioaqua",
)

_SENTENCE_END = re.compile(r"(?<=[.!?…])\s+")
# M-01 (T-58.2): mã sản phẩm kiểu "XYZ-999" khách chép từ nơi khác. Không khớp SKU / tên nào của shop thì shop không có.
_PRODUCT_CODE = re.compile(r"(?<![\w-])([A-Za-z]{2,}-\d{2,})(?![\w-])")
_NOT_A_CODE = ("spf", "pa-", "uv")
UNKNOWN_CODE = "Shop không tìm thấy sản phẩm có mã bạn nêu trong shop ạ."
UNKNOWN_BRAND = "Shop hiện chưa bán sản phẩm của {brand} ạ."
_ONLY_LIST_MARKER = re.compile(r"^\s*(?:\d+[.)]|[-*•])?\s*$")


def _fold(text: str) -> str:
    """Bỏ dấu, chữ thường, gộp khoảng trắng: "Avène" ~ "avene", "L'Oréal Paris" ~ "l'oreal paris"."""
    decomposed = unicodedata.normalize("NFD", text)
    plain = "".join(ch for ch in decomposed if unicodedata.category(ch) != "Mn").replace("đ", "d").replace("Đ", "D")
    return re.sub(r"\s+", " ", plain.lower()).strip()


def _pattern(brand: str) -> re.Pattern[str]:
    return re.compile(r"(?<![\w])" + re.escape(_fold(brand)) + r"(?![\w])")


def _mentions(sentence: str, brands: Iterable[str]) -> list[str]:
    folded = _fold(sentence)
    return [brand for brand in brands if _pattern(brand).search(folded)]


def requested_unknown(text: str, rows: Iterable) -> str | None:
    """Câu báo khi khách hỏi đích danh sản phẩm shop không có (bug M-01, T-58.2), hoặc None.

    - Hãng phổ biến shop không bán (EXTERNAL_BRANDS, trừ hãng có trong catalog) → nói rõ shop chưa bán hãng đó.
    - Mã sản phẩm kiểu "XYZ-999" không có trong SKU / tên của catalog → nói không tìm thấy, KHÔNG nhắc lại mã
      (tránh làm như mã bịa là thật).
    """
    rows = list(rows)
    folded = _fold(text)
    sold = {_fold(row.brand) for row in rows if row.brand}
    for brand in EXTERNAL_BRANDS:
        if _fold(brand) not in sold and _pattern(brand).search(folded):
            return UNKNOWN_BRAND.format(brand=brand)
    return UNKNOWN_CODE if unknown_codes(text, rows) else None


def unknown_codes(text: str, rows: Iterable) -> list[str]:
    """Mã sản phẩm kiểu "XYZ-999" trong câu khách mà không SKU / tên nào của catalog có (M-01, T-58.2)."""
    known = [_fold(f"{row.sku} {row.brand} {row.name}") for row in rows]
    codes = []
    for match in _PRODUCT_CODE.finditer(text):
        code = _fold(match.group(1))
        if not code.startswith(_NOT_A_CODE) and not any(code in item for item in known):
            codes.append(match.group(1))
    return codes


def drop_sentences_mentioning(reply: str, tokens: Iterable[str]) -> str:
    """Bỏ câu nhắc lại mã bịa của khách, để câu trả lời không làm như sản phẩm đó có thật (M-01, T-58.2)."""
    folded_tokens = [_fold(token) for token in tokens if token]
    if not folded_tokens:
        return reply
    lines = []
    for line in reply.split("\n"):
        kept = [s for s in _SENTENCE_END.split(line) if not any(token in _fold(s) for token in folded_tokens)]
        if kept:
            lines.append(" ".join(kept))
    return "\n".join(lines).strip()


def strip_unknown_products(
    reply: str, allowed_brands: Iterable[str], catalog_brands: Iterable[str]
) -> tuple[str, list[str]]:
    """Bỏ câu nhắc hãng ngoài allowed_brands. Trả về (câu trả lời mới, [CODE] hoặc []).

    allowed_brands: hãng của các dòng sản phẩm trong prompt lượt này. catalog_brands: mọi hãng của shop.
    Dòng không nhắc hãng lạ giữ nguyên định dạng. Có bỏ câu thì thêm NOTE ở cuối.
    """
    allowed = {_fold(brand) for brand in allowed_brands if brand}
    known = {brand for brand in (*catalog_brands, *EXTERNAL_BRANDS) if brand and _fold(brand) not in allowed}
    if not known:
        return reply, []

    dropped = False
    lines: list[str] = []
    for line in reply.split("\n"):
        if not _mentions(line, known):
            lines.append(line)
            continue
        kept = [sentence for sentence in _SENTENCE_END.split(line) if not _mentions(sentence, known)]
        dropped = True
        text = " ".join(kept)
        if kept and not _ONLY_LIST_MARKER.match(text):
            lines.append(text)
    if not dropped:
        return reply, []
    cleaned = "\n".join(lines).strip()
    return (f"{cleaned}\n{NOTE}" if cleaned else NOTE), [CODE]
