"""Gọi `/api/internal/**` của backend (hồ sơ da US-19, đơn mọi kênh US-23).

Header `X-Internal-Token` = env `INTERNAL_API_TOKEN`, cùng giá trị với backend (decisions #48). Thiếu token thì không
gọi (backend sẽ trả 401). Đường `/api/internal/customers/{id}/**` còn cần `X-Customer-Context`: token hub ký cho đúng
khách của lượt chat đang chạy (T-24.6, decisions #86), lấy từ `ChatRequest.customer_context` và giữ trong
`CUSTOMER_CONTEXT` suốt lượt chat. Không log token, không log nội dung hồ sơ.
"""

import logging
import os
from contextvars import ContextVar

import httpx

log = logging.getLogger(__name__)
# 2 s → 5 s (T-58.1): backend trên Supabase (Sydney, ~170 ms mỗi câu SQL) trả API public mất 1–2 s; 2 s làm
# brain báo "chưa xem được khuyến mãi" (bench 08/12). Hub chờ brain tối đa 10 s.
TIMEOUT_S = 5.0


CUSTOMER_CONTEXT: ContextVar[str | None] = ContextVar("customer_context", default=None)


class InternalApiError(Exception):
    """Backend không trả lời, trả lỗi, hoặc ai-brain thiếu INTERNAL_API_TOKEN."""


def _base() -> str:
    return os.getenv("BACKEND_URL", "http://localhost:8080").rstrip("/")


def _headers() -> dict[str, str]:
    token = os.getenv("INTERNAL_API_TOKEN", "").strip()
    if not token:
        raise InternalApiError("thiếu INTERNAL_API_TOKEN")
    headers = {"X-Internal-Token": token}
    context = CUSTOMER_CONTEXT.get()
    if context:
        headers["X-Customer-Context"] = context
    return headers


def get_json(path: str, params: dict | None = None, client: httpx.Client | None = None) -> dict | None:
    """GET path. 404 → None (khách chưa có dữ liệu); lỗi khác → InternalApiError."""
    return _call("GET", path, params=params, client=client)


def put_json(path: str, body: dict, client: httpx.Client | None = None) -> dict | None:
    return _call("PUT", path, json=body, client=client)


def _call(method: str, path: str, client: httpx.Client | None = None, **kwargs) -> dict | None:
    url = _base() + path
    try:
        headers = _headers()
        if client is not None:
            response = client.request(method, url, headers=headers, **kwargs)
        else:
            response = httpx.request(method, url, headers=headers, timeout=TIMEOUT_S, **kwargs)
    except httpx.HTTPError as error:
        log.warning("Gọi %s %s lỗi: %s", method, path, type(error).__name__)
        raise InternalApiError(type(error).__name__) from None
    if response.status_code == 404:
        return None
    if response.status_code >= 300:
        log.warning("Gọi %s %s trả HTTP %d", method, path, response.status_code)
        raise InternalApiError(f"HTTP {response.status_code}")
    return response.json()
