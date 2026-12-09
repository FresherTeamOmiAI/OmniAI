"""Câu hỏi nêu hoạt chất thì gợi ý sản phẩm có đúng hoạt chất đó (bug M-03, T-58.2). Owner: HungDQ.

Trước đây "Dùng 2 serum niacinamide cùng lúc có sao không" chỉ lọc theo nhóm hàng (serum) rồi xếp theo độ gần câu chữ,
nên gợi ý cả serum retinoid. Code đọc hoạt chất khách nêu và ưu tiên sản phẩm có hoạt chất đó trong INCI (view V35).
Không có sản phẩm nào chứa hoạt chất đó thì giữ cách xếp cũ (không trả về rỗng vì lọc quá chặt).

Nhóm có trong luật xung đột (retinoid, AHA, BHA, BPO, vitamin C, azelaic) khớp **đúng tên INCI chuẩn** như
`ingredients.py`; các hoạt chất còn lại khớp theo tên INCI có chứa từ khoá (vd. mọi "ceramide ...").
"""

import re
import unicodedata

from app.rules.ingredients import INCI_GROUPS, TEXT_KEYWORDS

# Hoạt chất không nằm trong luật xung đột: (từ khoá trong câu khách, chuỗi có trong tên INCI chuẩn, viết thường).
_EXTRA: dict[str, tuple[tuple[str, ...], tuple[str, ...]]] = {
    "niacinamide": (("niacinamide", "niacinamid", "vitamin b3", "vit b3"), ("niacinamide",)),
    "hyaluronic": (("hyaluronic", "hyaluronate", "axit hyaluronic", "acid hyaluronic"), ("hyaluron",)),
    "ceramide": (("ceramide", "ceramid"), ("ceramide",)),
    "centella": (("centella", "rau má", "cica", "madecassoside"), ("centella", "madecassoside", "asiaticoside")),
    "panthenol": (("panthenol", "vitamin b5", "vit b5", "b5"), ("panthenol",)),
    "tranexamic": (("tranexamic", "axit tranexamic"), ("tranexamic",)),
    "arbutin": (("arbutin",), ("arbutin",)),
    "peptide": (("peptide",), ("peptide",)),
    "squalane": (("squalane",), ("squalane",)),
    "urea": (("urea",), ("urea",)),
    "tea_tree": (("tea tree", "tràm trà"), ("melaleuca alternifolia",)),
}


def _fold(text: str) -> str:
    decomposed = unicodedata.normalize("NFD", text.lower()).replace("đ", "d")
    return "".join(ch for ch in decomposed if unicodedata.category(ch) != "Mn")


def _word_pattern(words: tuple[str, ...]) -> re.Pattern[str]:
    alternation = "|".join(re.escape(_fold(word)) for word in sorted(words, key=len, reverse=True))
    return re.compile(r"(?<![\w-])(?:" + alternation + r")(?![\w])")


_TEXT = {group: _word_pattern(words) for group, words in TEXT_KEYWORDS.items()}
_TEXT.update({group: _word_pattern(words) for group, (words, _) in _EXTRA.items()})


def mentioned_actives(text: str) -> set[str]:
    """Nhóm hoạt chất khách nêu trong câu (khớp cả câu không dấu)."""
    folded = _fold(text)
    return {group for group, pattern in _TEXT.items() if pattern.search(folded)}


def _inci_names(ingredients: str) -> list[str]:
    return [name.strip().lower() for name in ingredients.split(",") if name.strip()]


# Khi khách HỎI vitamin C thì sản phẩm có dẫn xuất (ascorbyl glucoside, ethyl ascorbic acid, SAP...) cũng đúng ý.
# Luật xung đột (ingredients.py) vẫn chỉ tính ascorbic acid nguyên chất (decisions #54).
_FOCUS_FRAGMENTS: dict[str, tuple[str, ...]] = {"vitamin_c": ("ascorb",)}


def has_active(ingredients: str, group: str) -> bool:
    names = _inci_names(ingredients)
    if group in _FOCUS_FRAGMENTS:
        if any(fragment in name for name in names for fragment in _FOCUS_FRAGMENTS[group]):
            return True
    if group in _EXTRA:
        fragments = _EXTRA[group][1]
        return any(fragment in name for name in names for fragment in fragments)
    return any(INCI_GROUPS.get(name) == group for name in names)


def focus_on_actives(text: str, rows: list, keep: list | None = None) -> list:
    """Sản phẩm có ít nhất 1 hoạt chất khách nêu, cộng các sản phẩm `keep` (khách nêu đích danh, luôn giữ: bench 08/12
    "so giá Garnier ... Vitamin C Booster" từng bị loại mất chính món khách hỏi). Khách không nêu hoạt chất, hoặc không
    món nào có, thì trả nguyên rows."""
    groups = mentioned_actives(text)
    if not groups:
        return rows
    kept = list(keep or [])
    focused = [row for row in rows if row in kept or any(has_active(row.ingredients, group) for group in groups)]
    return focused or rows
