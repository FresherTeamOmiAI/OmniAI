"""Luật thành phần TẤT ĐỊNH (không để LLM tự quyết). LLM chỉ diễn giải kết quả. US-27 (T-27.1, T-27.3).

BẢN MẪU: danh sách nhóm hoạt chất, cặp xung đột và cách tách buổi lấy theo khuyến cáo phổ biến, cần người có chuyên
môn (dược sĩ / bác sĩ da liễu) review trước khi dùng cho khách thật.

Hai nguồn thành phần:
- INCI của sản phẩm (view `chatbot_catalog_search.ingredients_inci`, V35): so **đúng tên INCI chuẩn** (decisions #54),
  không so chuỗi con, để "Ethylhexyl Salicylate" (lọc UV) không bị hiểu là BHA, "3-O-Ethyl Ascorbic Acid" (dẫn xuất)
  không bị hiểu là vitamin C nguyên chất.
- Câu chat của khách: từ khoá thường gặp ("retinol", "AHA", "vitamin C", "BPO"...).

Xung đột chỉ tính giữa **hai món khác nhau** (2 sản phẩm, hoặc 2 hoạt chất khách nhắc). Một sản phẩm tự phối AHA + BHA
là công thức của hãng, không cảnh báo.
"""

import re
from dataclasses import dataclass
from itertools import combinations

# Tên INCI chuẩn (viết thường) → nhóm. Khớp nhóm `ingredient.active_group` của DB (V15) cho các tên DB đã gắn.
INCI_GROUPS: dict[str, str] = {
    "retinol": "retinoid",
    "retinal": "retinoid",
    "retinaldehyde": "retinoid",
    "tretinoin": "retinoid",
    "adapalene": "retinoid",
    "retinyl palmitate": "retinoid",
    "retinyl propionate": "retinoid",
    "retinyl linoleate": "retinoid",
    "retinyl acetate": "retinoid",
    "hydroxypinacolone retinoate": "retinoid",
    "glycolic acid": "aha",
    "lactic acid": "aha",
    "mandelic acid": "aha",
    "salicylic acid": "bha",
    "capryloyl salicylic acid": "bha",
    "betaine salicylate": "bha",
    "benzoyl peroxide": "bpo",
    "ascorbic acid": "vitamin_c",
    "azelaic acid": "azelaic",
}

# Từ khoá trong câu chat → nhóm. Từ ngắn ("aha", "bha", "bpo") phải đứng riêng.
TEXT_KEYWORDS: dict[str, tuple[str, ...]] = {
    "retinoid": ("retinol", "retinal", "retinoid", "tretinoin", "adapalene", "differin", "retin-a", "retinyl",
                 "hydroxypinacolone retinoate", "hpr"),
    "aha": ("aha", "glycolic", "lactic acid", "axit lactic", "mandelic"),
    "bha": ("bha", "salicylic", "axit salicylic"),
    "bpo": ("benzoyl peroxide", "benzoyl", "bpo"),
    "vitamin_c": ("vitamin c", "vit c", "ascorbic"),
    "azelaic": ("azelaic",),
}
_TEXT_PATTERNS = {
    group: re.compile(r"(?<![\w-])(?:" + "|".join(re.escape(word) for word in words) + r")(?![\w])")
    for group, words in TEXT_KEYWORDS.items()
}

LABELS: dict[str, str] = {
    "retinoid": "retinol (nhóm retinoid)",
    "aha": "AHA",
    "bha": "BHA",
    "bpo": "benzoyl peroxide (BPO)",
    "vitamin_c": "vitamin C",
    "azelaic": "axit azelaic",
}


@dataclass(frozen=True)
class Conflict:
    reason: str
    # Cách tách buổi (T-27.3): luôn nói rõ buổi sáng / buổi tối.
    split: str


# Cặp nhóm không nên dùng cùng một buổi.
CONFLICTS: dict[frozenset[str], Conflict] = {
    frozenset({"retinoid", "aha"}): Conflict(
        "cùng buổi dễ gây kích ứng: da khô, bong tróc, châm chích",
        "dùng AHA và retinol vào buổi tối của những ngày khác nhau (xen kẽ ngày), buổi sáng chỉ dưỡng ẩm và chống nắng",
    ),
    frozenset({"retinoid", "bha"}): Conflict(
        "cùng buổi dễ làm da khô, kích ứng",
        "BHA dùng buổi sáng (hoặc buổi tối xen kẽ ngày), retinol dùng buổi tối",
    ),
    frozenset({"retinoid", "bpo"}): Conflict(
        "benzoyl peroxide có thể làm giảm tác dụng của một số retinoid và cộng dồn kích ứng",
        "benzoyl peroxide dùng buổi sáng, retinol dùng buổi tối",
    ),
    frozenset({"retinoid", "vitamin_c"}): Conflict(
        "cùng buổi dễ kích ứng với da nhạy cảm",
        "vitamin C dùng buổi sáng (trước kem chống nắng), retinol dùng buổi tối",
    ),
    frozenset({"bpo", "vitamin_c"}): Conflict(
        "benzoyl peroxide oxy hoá vitamin C, làm vitamin C mất tác dụng",
        "vitamin C dùng buổi sáng, benzoyl peroxide dùng buổi tối",
    ),
    frozenset({"aha", "bha"}): Conflict(
        "hai loại tẩy da chết hoá học cùng buổi dễ làm da bị tẩy quá mức",
        "BHA dùng buổi sáng, AHA dùng buổi tối, hoặc dùng mỗi loại vào buổi tối của những ngày khác nhau",
    ),
    frozenset({"aha", "vitamin_c"}): Conflict(
        "cùng buổi dễ châm chích và làm vitamin C kém ổn định",
        "vitamin C dùng buổi sáng, AHA dùng buổi tối",
    ),
    frozenset({"bha", "vitamin_c"}): Conflict(
        "cùng buổi dễ châm chích, kích ứng",
        "vitamin C dùng buổi sáng, BHA dùng buổi tối",
    ),
}

# Hai món cùng nhóm hoạt chất mạnh dùng chồng.
DUPLICATE_GROUPS = frozenset({"retinoid", "aha", "bha", "bpo"})

# Nhóm cần tránh / hỏi ý kiến bác sĩ khi mang thai hoặc cho con bú.
PREGNANCY_AVOID: dict[str, str] = {
    "retinoid": "Nhóm retinoid thường được khuyên tránh khi mang thai/cho con bú, bạn nên hỏi ý kiến bác sĩ.",
}


@dataclass(frozen=True)
class RuleWarning:
    code: str
    message: str


@dataclass(frozen=True)
class Item:
    """Một món trong routine: 1 sản phẩm (nhóm lấy từ INCI) hoặc 1 hoạt chất khách nhắc trong câu chat."""

    label: str
    groups: frozenset[str]
    is_product: bool = False


def groups_in_inci(inci: str) -> set[str]:
    """Nhóm hoạt chất của 1 sản phẩm từ chuỗi INCI "Aqua, Retinol, ..." (so đúng tên)."""
    return {INCI_GROUPS[name] for name in (part.strip().lower() for part in inci.split(",")) if name in INCI_GROUPS}


def groups_in_text(text: str) -> set[str]:
    """Nhóm hoạt chất khách nhắc trong câu chat."""
    lowered = text.lower()
    return {group for group, pattern in _TEXT_PATTERNS.items() if pattern.search(lowered)}


def detect_groups(text: str) -> set[str]:
    """Nhóm trong một đoạn bất kỳ: tên INCI đúng hoặc từ khoá."""
    return groups_in_inci(text) | groups_in_text(text)


def conflict_message(a: str, b: str, conflict: Conflict, where: dict[str, str] | None = None) -> str:
    first, second = sorted((a, b), key=lambda group: list(LABELS).index(group))
    names = f"{LABELS[first]} và {LABELS[second]}"
    if where:
        names += " (" + ", ".join(f"{where[group]} có {LABELS[group]}" for group in (first, second)) + ")"
    return f"{names} không nên dùng cùng một buổi: {conflict.reason}. Cách dùng: {conflict.split}."


def check_items(items: list[Item], pregnant: bool = False) -> list[RuleWarning]:
    """Xung đột giữa các món khác nhau, trùng nhóm mạnh giữa 2 sản phẩm, nhóm cần tránh khi mang thai."""
    warnings: list[RuleWarning] = []
    seen: set[str] = set()

    def add(code: str, message: str) -> None:
        if code not in seen:
            seen.add(code)
            warnings.append(RuleWarning(code, message))

    for first, second in combinations(items, 2):
        for a in sorted(first.groups):
            for b in sorted(second.groups):
                if a == b:
                    if a in DUPLICATE_GROUPS and first.is_product and second.is_product:
                        add(
                            f"duplicate:{a}",
                            f"{first.label} và {second.label} cùng có {LABELS[a]}: dùng chồng dễ kích ứng, "
                            "mỗi buổi chỉ chọn một sản phẩm.",
                        )
                    continue
                conflict = CONFLICTS.get(frozenset({a, b}))
                if conflict is None:
                    continue
                where = {a: first.label, b: second.label} if first.is_product or second.is_product else None
                add("conflict:" + "+".join(sorted((a, b))), conflict_message(a, b, conflict, where))
    if pregnant:
        groups = set().union(*(item.groups for item in items)) if items else set()
        for group, message in PREGNANCY_AVOID.items():
            if group in groups:
                add(f"pregnancy:{group}", message)
    return warnings


def check_routine(ingredients_text: str, pregnant: bool = False) -> list[RuleWarning]:
    """Kiểm 1 đoạn (INCI hoặc câu chat): mỗi nhóm tìm thấy là 1 món."""
    items = [Item(LABELS[group], frozenset({group})) for group in sorted(detect_groups(ingredients_text))]
    return check_items(items, pregnant=pregnant)
