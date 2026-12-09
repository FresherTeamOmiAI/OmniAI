"""Routine sáng / tối theo hồ sơ da, TẤT ĐỊNH (US-31, T-31.1, UC-15).

1. Đọc hồ sơ (đã lưu + khai trong phiên). Chưa biết loại da thì hỏi thêm (luồng phụ của UC-15).
2. Bỏ sản phẩm chống chỉ định (`rules/safety.py`: mang thai, dị ứng).
3. Mỗi bước chọn 1 sản phẩm active, có giá ở kênh này, đúng buổi (`usage_time`), hợp loại da; ưu tiên khớp nhiều vấn
   đề da nhất, rồi rẻ hơn. Món mới tạo xung đột hoạt chất với món đã chọn **cùng buổi** thì bỏ, lấy món kế tiếp.
4. Trả routine kèm lưu ý. Mọi sản phẩm lấy từ catalog đang bán; LLM không tham gia.
"""

from dataclasses import dataclass

from app.rag.search import ProductRow, _vnd, channel_price
from app.rules.ingredients import Item, check_items, groups_in_inci
from app.rules.safety import PREGNANCY_NOTE, safe_rows
from app.tools.customer_profile import CONCERN_LABELS, SKIN_LABELS, SkinProfile

_ASK_ROUTINE = ("routine", "rutin", "chu trình", "quy trình chăm sóc", "các bước chăm sóc", "các bước skincare",
                "skincare sáng tối", "skincare buổi sáng", "skincare buổi tối", "lộ trình chăm sóc")

# (bước, các danh mục được chọn). Bước điều trị chọn theo vấn đề da.
MORNING = (("Làm sạch", ("cleanser",)), ("Serum", ("serum",)), ("Dưỡng ẩm", ("moisturizer",)),
           ("Chống nắng", ("sunscreen",)))
# Không dùng chữ "đặc trị": luật no-medical-claim của hub thay chữ đó.
EVENING = (("Làm sạch", ("cleanser",)), ("Hoạt chất", ("serum", "exfoliant", "spot-treatment")),
           ("Dưỡng ẩm", ("moisturizer",)))
# Sản phẩm riêng cho mắt / môi không dùng làm bước chung cho cả mặt.
_NOT_FACE = ("eye", "mắt", "yeux", "olho", "olheira", "augen", "göz", "ojos", "lip", "môi", "lèvres", "dudak")
# Bước chỉ chọn 1 lần cho cả 2 buổi nếu sản phẩm dùng được sáng lẫn tối.
_SHARED_STEPS = {"Làm sạch", "Dưỡng ẩm"}
ASK_SKIN = ("Shop cần biết loại da của bạn (dầu, khô, hỗn hợp, nhạy cảm hay thường) và vấn đề da chính (mụn, thâm, "
            "lỗ chân lông, thiếu ẩm...) để lên routine sáng tối cho đúng nhé.")


@dataclass(frozen=True)
class Step:
    session: str  # "am" | "pm"
    name: str
    row: ProductRow


@dataclass(frozen=True)
class Routine:
    steps: tuple[Step, ...]
    removed: tuple[tuple[ProductRow, str], ...]
    pregnant: bool


def asks_routine(text: str) -> bool:
    lowered = text.lower()
    return any(phrase in lowered for phrase in _ASK_ROUTINE)


def _fits(row: ProductRow, session: str, skin: str, channel: str, owned: bool) -> bool:
    return (
        row.active
        and channel_price(row, channel, owned) is not None
        and session in {part.strip() for part in row.usage_time.split(",")}
        and skin in {part.strip() for part in row.skin_types.split(",")}
    )


def _overlap(row: ProductRow, concerns: tuple[str, ...]) -> int:
    have = {part.strip() for part in row.skin_concerns.split(",")}
    return sum(1 for concern in concerns if concern in have)


def build_routine(
    profile: SkinProfile, rows: list[ProductRow], *, channel: str = "WEB", owned: bool = True
) -> Routine | None:
    """None khi chưa biết loại da."""
    if not profile.skin_type:
        return None
    pregnant = bool(profile.pregnant)
    usable, removed = safe_rows(rows, pregnant=pregnant, allergies=profile.allergies)
    steps: list[Step] = []
    used: set[str] = set()
    shared: dict[str, ProductRow] = {}
    for session, plan in (("am", MORNING), ("pm", EVENING)):
        chosen: list[Item] = []
        for name, categories in plan:
            candidates = [
                row for row in usable
                if row.category in categories and row.sku not in used
                and _fits(row, session, profile.skin_type, channel, owned)
                and not any(word in row.name.lower() for word in _NOT_FACE)
            ]
            previous = shared.get(name)
            if previous is not None and previous in candidates:
                # Sáng đã chọn và sản phẩm dùng được buổi tối: tối dùng lại, routine gọn hơn.
                candidates = [previous] + [row for row in candidates if row is not previous]
            # Bước đặc trị / serum không khớp vấn đề nào thì bỏ qua, routine ngắn còn hơn món vô ích.
            if name in {"Serum", "Hoạt chất"}:
                candidates = [row for row in candidates if _overlap(row, profile.concerns)]
            candidates.sort(key=lambda row: (-_overlap(row, profile.concerns), channel_price(row, channel, owned), row.sku))
            for row in candidates:
                item = Item(row.name, frozenset(groups_in_inci(row.ingredients)), is_product=True)
                if check_items([*chosen, item]):
                    continue
                chosen.append(item)
                if name in _SHARED_STEPS:
                    shared.setdefault(name, row)
                else:
                    used.add(row.sku)
                steps.append(Step(session, name, row))
                break
    return Routine(tuple(steps), tuple(removed), pregnant)


def routine_text(routine: Routine, profile: SkinProfile, channel: str = "WEB", owned: bool = True) -> str:
    head = "Routine gợi ý cho " + SKIN_LABELS.get(profile.skin_type or "", "da của bạn")
    if profile.concerns:
        head += " (" + ", ".join(CONCERN_LABELS.get(code, code) for code in profile.concerns) + ")"
    lines = [head + ", toàn sản phẩm đang bán trong shop:"]
    number = 0
    for session, title in (("am", "Buổi sáng"), ("pm", "Buổi tối")):
        steps = [step for step in routine.steps if step.session == session]
        if not steps:
            continue
        # Dòng thẻ phải đúng mẫu "N. Hãng — Tên — giáđ" (product_card), nên thứ tự bước ghi ở dòng tiêu đề.
        lines.append(f"{title} (" + " → ".join(step.name.lower() for step in steps) + "):")
        for step in steps:
            if any(other.row is step.row for other in routine.steps if other.session == "am") and session == "pm":
                continue
            number += 1
            price = channel_price(step.row, channel, owned)
            lines.append(f"{number}. {step.row.brand} — {step.row.name} — {_vnd(price)}")
        reused = [step.name.lower() for step in steps if session == "pm"
                  and any(other.row is step.row for other in routine.steps if other.session == "am")]
        if reused:
            lines.append("(" + ", ".join(reused) + ": dùng lại sản phẩm buổi sáng)")
    if not routine.steps:
        lines = ["Shop chưa tìm được sản phẩm đang bán hợp với hồ sơ của bạn cho routine này."]
    notes = []
    if routine.pregnant:
        notes.append("Shop đã bỏ các sản phẩm có retinoid. " + PREGNANCY_NOTE)
    if profile.allergies:
        notes.append("Shop đã bỏ các sản phẩm có thành phần bạn dị ứng (" + ", ".join(profile.allergies) + ").")
    notes.append("Bạn thử sản phẩm mới trên một vùng da nhỏ trước, và dùng chống nắng mỗi sáng.")
    return "\n".join(lines) + "\nLưu ý: " + " ".join(notes)
