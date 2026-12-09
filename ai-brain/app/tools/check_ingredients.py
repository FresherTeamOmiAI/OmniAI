"""Tool check_ingredients (US-27, T-27.2, UC-14).

Gom các "món" khách đang hỏi rồi chạy luật tất định của `app/rules/ingredients.py`:
- hoạt chất khách nhắc trong câu ("retinol", "AHA", "vitamin C"...);
- sản phẩm khách nhắc theo SKU hoặc đúng tên, nhóm hoạt chất đọc từ INCI của catalog (V35);
- khi khách hỏi về việc dùng chung / đang dùng: sản phẩm khách đã mua ở mọi kênh đã liên kết (đơn từ T-23.2).
LLM không quyết định có xung đột hay không; nó chỉ được giải thích lại các cảnh báo này.
"""

import re
from dataclasses import dataclass, field

from app.agent.followup import _products_named
from app.rag.search import ProductRow
from app.rules.ingredients import LABELS, Item, RuleWarning, check_items, groups_in_inci, groups_in_text
from app.tools.internal_api import InternalApiError
from app.tools.orders import fetch_orders

# Câu hỏi về việc phối / dùng cùng: khi đó tính cả đồ khách đã mua.
_COMBINE = re.compile(
    r"dùng chung|dùng cùng|dùng với|kết hợp|phối|đi chung|chung với|cùng với|cùng lúc|layer|"
    r"đang dùng|đang xài|đã mua|routine|chu trình"
)


@dataclass(frozen=True)
class IngredientCheck:
    items: tuple[Item, ...] = ()
    warnings: list[RuleWarning] = field(default_factory=list)

    @property
    def called(self) -> bool:
        return bool(self.items)


def asks_combination(text: str) -> bool:
    return bool(_COMBINE.search(text.lower()))


def _without_names(text: str, named: list[ProductRow]) -> str:
    """Bỏ tên sản phẩm khỏi câu, để "Some By Mi AHA BHA PHA ..." không bị hiểu là khách nhắc AHA, BHA riêng."""
    for row in named:
        text = re.sub(re.escape(row.name), " ", text, flags=re.IGNORECASE)
    return text


def mentions_ingredients(text: str, rows: list[ProductRow], pregnant: bool = False) -> bool:
    """Agent gọi tool khi khách nhắc hoạt chất, hoặc nhắc sản phẩm và hỏi chuyện dùng chung / đang mang thai."""
    named = _products_named(text, rows)
    if groups_in_text(_without_names(text, named)):
        return True
    # Nhắc từ 2 sản phẩm trở lên là đang hỏi dùng chung.
    return len(named) >= 2 or ((asks_combination(text) or pregnant) and bool(named))


def _product_item(row: ProductRow, suffix: str = "") -> Item:
    return Item(f"{row.name}{suffix}", frozenset(groups_in_inci(row.ingredients)), is_product=True)


def purchased_rows(customer_id: int | None, rows: list[ProductRow]) -> list[ProductRow]:
    """Sản phẩm trong các đơn gần đây ở mọi kênh đã liên kết. Lỗi backend thì coi như chưa mua gì."""
    if customer_id is None:
        return []
    try:
        found = fetch_orders(customer_id)
    except InternalApiError:
        return []
    if found is None:
        return []
    by_sku = {row.sku.upper(): row for row in rows}
    bought: list[ProductRow] = []
    for order in found[0]:
        for line in order.lines:
            row = by_sku.get(line.sku.upper())
            if row is not None and row not in bought:
                bought.append(row)
    return bought


def check_ingredients(
    text: str,
    rows: list[ProductRow],
    *,
    pregnant: bool = False,
    customer_id: int | None = None,
) -> IngredientCheck:
    if not mentions_ingredients(text, rows, pregnant):
        return IngredientCheck()
    items: list[Item] = []
    named = _products_named(text, rows)
    covered: set[str] = set()
    for row in named:
        item = _product_item(row)
        items.append(item)
        covered |= item.groups
    # Hoạt chất khách nói riêng (không nằm sẵn trong sản phẩm vừa nhắc) là 1 món riêng.
    for group in sorted(groups_in_text(_without_names(text, named)) - covered):
        items.append(Item(LABELS[group], frozenset({group})))
    if asks_combination(text):
        for row in purchased_rows(customer_id, rows):
            if row not in named:
                items.append(_product_item(row, " (bạn đã mua)"))
    items = [item for item in items if item.groups]
    return IngredientCheck(tuple(items), check_items(items, pregnant=pregnant))
