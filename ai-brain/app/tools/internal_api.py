"""Gọi `/api/internal/**` của backend (hồ sơ da US-19, đơn mọi kênh US-23).

Header `X-Internal-Token` = env `INTERNAL_API_TOKEN`, cùng giá trị với backend (decisions #48). Thiếu token thì không
gọi (backend sẽ trả 401). Không log token, không log nội dung hồ sơ.
"""

import logging
import os

import httpx

log = logging.getLogger(__name__)
TIMEOUT_S = 2.0


class InternalApiError(Exception):
    """Backend không trả lời, trả lỗi, hoặc ai-brain thiếu INTERNAL_API_TOKEN."""


def _base() -> str:
    return os.getenv("BACKEND_URL", "http://localhost:8080").rstrip("/")


def _headers() -> dict[str, str]:
    token = os.getenv("INTERNAL_API_TOKEN", "").strip()
    if not token:
        raise InternalApiError("thiếu INTERNAL_API_TOKEN")
    return {"X-Internal-Token": token}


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
