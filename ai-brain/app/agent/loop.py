"""Vòng agent một lượt: chọn tool rồi dừng. Owner: ChienPX. US-15.

LangGraph giữ vòng chọn tool. Chọn giá/tồn hay tìm sản phẩm là code tất định, vì gọi nhầm tool
thì câu trả lời bịa số. LLM chỉ diễn giải ở các lối không cần số liệu.
"""

import re
from typing import TypedDict

from langgraph.graph import END, START, StateGraph

from app.agent.place_order import asks_place_order
from app.rag.search import parse_constraints
from app.tools.orders import asks_for_orders
from app.tools.promotions import asks_promotions

_STOCK = ("còn hàng", "còn không", "còn mấy", "còn bao nhiêu", "tồn kho", "hết hàng")
_PRICE = ("giá bao nhiêu", "bao nhiêu tiền", "bán bao nhiêu", "bán giá")
# "So giá X giữa web, Shopee, TikTok" (T-58.2): đi tool giá khi câu nêu đích danh sản phẩm (graph kiểm), vì giá phải
# lấy từ API chứ không để LLM viết.
_COMPARE = ("so giá", "so sánh giá", "so sanh gia", "so gia")


def asks_price_compare(text: str) -> bool:
    lowered = text.lower()
    return any(phrase in lowered for phrase in _COMPARE)
# Khách đưa 1 số tiền rồi hỏi lại ("X có 99.000đ đúng không"): là hỏi giá thật của món đó, không phải ngân sách
# (T-15.3). Câu có "dưới / tầm / từ" vẫn là điều kiện tìm vì parse_constraints bắt trước.
_PRICE_CHECK = re.compile(r"\d[\d.,]*\s*(?:k|đ|₫|nghìn|ngàn|triệu)\b.*\b(?:đúng không|phải không|thật không|đúng giá)",
                          re.IGNORECASE)


class TurnState(TypedDict, total=False):
    text: str
    tool: str


def route_tool(text: str) -> str:
    """Một trong place_order, get_orders_all_channels, get_promotions, get_price_and_stock, search_product, none.

    "giá bao nhiêu" là hỏi giá một món. "dưới 300k" là điều kiện tìm, nên vẫn đi search_product.
    """
    # T-59.3: "tạo đơn / chốt đơn / mua luôn" xét trước hết: "chốt đơn có voucher không" vẫn là nhờ lên đơn.
    if asks_place_order(text):
        return "place_order"
    if asks_for_orders(text):
        return "get_orders_all_channels"
    # Hỏi khuyến mãi / nên đợi sale (US-34) xét trước giá: "đang sale giá bao nhiêu" cần giá sau khuyến mãi.
    if asks_promotions(text):
        return "get_promotions"
    lowered = text.lower()
    if any(phrase in lowered for phrase in _STOCK) or any(phrase in lowered for phrase in _PRICE):
        return "get_price_and_stock"
    if _PRICE_CHECK.search(lowered) and not parse_constraints(text).active:
        return "get_price_and_stock"
    if parse_constraints(text).active or "gợi ý" in lowered:
        return "search_product"
    return "none"


def _choose(state: TurnState) -> TurnState:
    return {"text": state.get("text", ""), "tool": route_tool(state.get("text", ""))}


_GRAPH = None


def choose_tool(text: str) -> str:
    global _GRAPH
    if _GRAPH is None:
        graph = StateGraph(TurnState)
        graph.add_node("choose", _choose)
        graph.add_edge(START, "choose")
        graph.add_edge("choose", END)
        _GRAPH = graph.compile()
    result = _GRAPH.invoke({"text": text})
    return result["tool"]
