"""Sản phẩm khách quan tâm gần đây ở mọi kênh đã liên kết (US-59, T-59.2).

Đọc `GET /api/internal/customers/{id}/interests?limit=`: hub ghi 1 dòng mỗi khi brain trả `focus_sku` cho khách đã
biết là ai, và khi hub lên đơn thay khách. Mới nhất trước. Brain chỉ đọc, không ghi. Lỗi gọi API thì coi như không có,
vì đây chỉ là gợi ý để đoán "sản phẩm đó" là sản phẩm nào.
"""

from dataclasses import dataclass

import httpx

from app.tools.internal_api import InternalApiError, get_json

INTEREST_LIMIT = 5


@dataclass(frozen=True)
class Interest:
    sku: str
    channel: str
    kind: str


def fetch_interests(customer_id: int | None, limit: int = INTEREST_LIMIT,
                    client: httpx.Client | None = None) -> list[Interest]:
    if customer_id is None:
        return []
    try:
        body = get_json(f"/api/internal/customers/{customer_id}/interests", params={"limit": limit}, client=client)
    except InternalApiError:
        return []
    if not body:
        return []
    return [
        Interest(str(item.get("sku") or ""), str(item.get("channel") or ""), str(item.get("kind") or ""))
        for item in body.get("interests") or []
        if item.get("sku")
    ]
