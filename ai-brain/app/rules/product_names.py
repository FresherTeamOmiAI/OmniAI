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
