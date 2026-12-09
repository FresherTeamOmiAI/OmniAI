"""Loại sản phẩm chống chỉ định theo hồ sơ khách, TẤT ĐỊNH (US-31, T-31.2, UC-15).

- Mang thai / cho con bú: loại sản phẩm có nhóm retinoid (BR của UC-15) và nhắc hỏi ý kiến bác sĩ.
- Dị ứng: hồ sơ ghi chữ tự do ("cồn", "hương liệu", "paraben", "BHA"...). Mỗi mục được đổi thành luật trên danh sách
  INCI của sản phẩm (V35); mục lạ thì tìm đúng chuỗi đó trong INCI. Sản phẩm không có INCI thì không chứng minh được
  an toàn, nên cũng bị loại khi khách có dị ứng.

BẢN MẪU như `ingredients.py`: danh sách chất trong từng nhóm dị ứng cần chuyên môn review. Nghiêng về loại thừa.
"""

import re
import unicodedata
from dataclasses import dataclass

from app.rules.ingredients import LABELS, groups_in_inci, groups_in_text

PREGNANCY_AVOID_GROUPS = frozenset({"retinoid"})
PREGNANCY_NOTE = "Khi mang thai hoặc cho con bú, bạn nên hỏi ý kiến bác sĩ trước khi dùng sản phẩm mới."

# Cồn khô da: chỉ các tên này, KHÔNG gồm cồn béo (Cetearyl/Cetyl/Stearyl Alcohol) vốn là chất làm mềm.
_DRYING_ALCOHOL = {"alcohol", "alcohol denat.", "alcohol denat", "denatured alcohol", "sd alcohol", "sd alcohol 40-b",
                   "ethanol", "isopropyl alcohol"}
# Hương liệu + các chất gây dị ứng hương liệu phải ghi nhãn theo EU.
_FRAGRANCE = {"parfum", "fragrance", "aroma", "limonene", "linalool", "citronellol", "geraniol", "citral", "eugenol",
              "isoeugenol", "coumarin", "hexyl cinnamal", "benzyl salicylate", "benzyl benzoate", "benzyl cinnamate",
              "benzyl alcohol", "cinnamyl alcohol", "cinnamal", "hydroxycitronellal", "alpha-isomethyl ionone",
              "farnesol", "amyl cinnamal", "amylcinnamyl alcohol", "anise alcohol", "butylphenyl methylpropional",
              # Đủ 26 chất của danh sách EU cũ (T-58.14); danh sách mở rộng của EU 2023/1545 chờ dược sĩ review.
              "evernia prunastri extract", "evernia furfuracea extract", "methyl 2-octynoate",
              "hydroxyisohexyl 3-cyclohexene carboxaldehyde"}


def _is_paraben(name: str) -> bool:
    return name.endswith("paraben")


def _is_essential_oil(name: str) -> bool:
    return bool(re.search(r"(leaf|peel|flower|bark|herb|needle|rind) oil\b", name))


def _is_silicone(name: str) -> bool:
    return name.endswith(("methicone", "siloxane"))


def _is_harsh_sulfate(name: str) -> bool:
    return "sulfate" in name and ("lauryl" in name or "laureth" in name)


@dataclass(frozen=True)
class AllergenRule:
    label: str
    match: object  # callable(name) -> bool


# Từ khoá trong hồ sơ (đã bỏ dấu, viết thường) → luật.
_RULES: tuple[tuple[tuple[str, ...], AllergenRule], ...] = (
    (("con", "alcohol", "ethanol"), AllergenRule("cồn khô", lambda n: n in _DRYING_ALCOHOL)),
    (("huong lieu", "nuoc hoa", "fragrance", "parfum", "mui huong", "chat tao mui"),
     AllergenRule("hương liệu", lambda n: n in _FRAGRANCE)),
    (("paraben",), AllergenRule("paraben", _is_paraben)),
    (("tinh dau", "essential oil"), AllergenRule("tinh dầu", _is_essential_oil)),
    (("silicone",), AllergenRule("silicone", _is_silicone)),
    (("sulfate", "sls"), AllergenRule("sulfate", _is_harsh_sulfate)),
    (("luu huynh", "sulfur"), AllergenRule("lưu huỳnh", lambda n: n == "sulfur")),
    (("lanolin",), AllergenRule("lanolin", lambda n: "lanolin" in n)),
)


def _plain(text: str) -> str:
    text = unicodedata.normalize("NFD", text.lower()).replace("đ", "d")
    return "".join(ch for ch in text if unicodedata.category(ch) != "Mn").strip()


def _inci_names(inci: str) -> list[str]:
    return [part.strip().lower() for part in inci.split(",") if part.strip()]


def allergen_hit(inci: str, allergy: str) -> str | None:
    """Tên chất trong INCI khớp mục dị ứng của khách, None nếu không có."""
    names = _inci_names(inci)
    key = _plain(allergy)
    for words, rule in _RULES:
        if any(re.search(rf"\b{re.escape(word)}\b", key) for word in words):
            hit = next((name for name in names if rule.match(name)), None)
            if hit:
                return hit
            # Đã nhận ra nhóm thì không rơi xuống so chuỗi, để "cồn" không khớp "Cetearyl Alcohol".
            return None
    groups = groups_in_text(allergy)
    if groups:
        product_groups = groups_in_inci(inci)
        return next((LABELS[group] for group in sorted(groups & product_groups)), None)
    literal = allergy.strip().lower()
    if len(literal) >= 3:
        return next((name for name in names if literal in name), None)
    return None


def contraindication(inci: str, *, pregnant: bool, allergies: tuple[str, ...] = ()) -> str | None:
    """Lý do sản phẩm không hợp với khách, None nếu dùng được."""
    if pregnant:
        avoid = groups_in_inci(inci) & PREGNANCY_AVOID_GROUPS
        if avoid:
            return f"có {LABELS[sorted(avoid)[0]]}, nên tránh khi mang thai/cho con bú"
    if allergies and not inci.strip():
        return "chưa có bảng thành phần để kiểm dị ứng"
    for allergy in allergies:
        hit = allergen_hit(inci, allergy)
        if hit:
            return f"có {hit} (bạn dị ứng {allergy})"
    return None


def safe_rows(rows, *, pregnant: bool, allergies: tuple[str, ...] = ()):
    """(sản phẩm dùng được, [(sản phẩm bị loại, lý do)]). Không có gì để kiểm thì trả nguyên danh sách."""
    if not pregnant and not allergies:
        return list(rows), []
    kept, removed = [], []
    for row in rows:
        reason = contraindication(row.ingredients, pregnant=pregnant, allergies=allergies)
        if reason is None:
            kept.append(row)
        else:
            removed.append((row, reason))
    return kept, removed
