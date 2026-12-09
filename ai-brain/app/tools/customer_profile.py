"""Tool get_customer_profile (US-19, T-19.2) và lưu hồ sơ khai qua chat (T-19.1).

Hồ sơ ở backend: `GET/PUT /api/internal/customers/{id}/profile` (SkinProfileView, api-contracts mục "Hồ sơ da").
Chỉ có khi `customer_id` khác null (khách đăng nhập web hoặc danh tính sàn đã liên kết).
"""

import logging
import re
from dataclasses import dataclass, field

import httpx

from app.tools.internal_api import InternalApiError, get_json, put_json

log = logging.getLogger(__name__)

SKIN_LABELS = {
    "oily": "da dầu",
    "dry": "da khô",
    "combination": "da hỗn hợp",
    "sensitive": "da nhạy cảm",
    "normal": "da thường",
}
# Mã trong bảng skin_concern (V15).
CONCERN_LABELS = {
    "acne": "mụn",
    "oil-control": "đổ dầu",
    "pores": "lỗ chân lông to",
    "hydration": "thiếu ẩm",
    "dullness": "da xỉn màu",
    "dark-spots": "thâm, nám",
    "aging": "lão hoá, nếp nhăn",
    "sensitivity": "dễ kích ứng",
    "barrier": "hàng rào da yếu",
    "sun-protection": "cần chống nắng",
}


@dataclass(frozen=True)
class SkinProfile:
    skin_type: str | None = None
    concerns: tuple[str, ...] = ()
    allergies: tuple[str, ...] = ()
    pregnant: bool | None = None

    @property
    def empty(self) -> bool:
        return self.skin_type is None and not self.concerns and not self.allergies and self.pregnant is None

    def merged(self, newer: "SkinProfile | None") -> "SkinProfile":
        """Giá trị mới đè giá trị cũ; vấn đề da và dị ứng cộng dồn, bỏ trùng, giữ thứ tự."""
        if newer is None:
            return self
        return SkinProfile(
            skin_type=newer.skin_type or self.skin_type,
            concerns=_union(self.concerns, newer.concerns),
            allergies=_union(self.allergies, newer.allergies, key=str.lower),
            pregnant=newer.pregnant if newer.pregnant is not None else self.pregnant,
        )

    def adds_to(self, stored: "SkinProfile | None") -> bool:
        """True nếu hồ sơ này có thông tin mà hồ sơ đã lưu chưa có (đáng hỏi khách để lưu)."""
        base = stored or SkinProfile()
        return base.merged(self) != base

    def summary(self) -> str:
        parts = []
        if self.skin_type:
            parts.append(SKIN_LABELS.get(self.skin_type, self.skin_type))
        if self.concerns:
            parts.append("vấn đề: " + ", ".join(CONCERN_LABELS.get(code, code) for code in self.concerns))
        if self.allergies:
            parts.append("dị ứng: " + ", ".join(self.allergies))
        if self.pregnant:
            parts.append("đang mang thai hoặc cho con bú")
        elif self.pregnant is False:
            parts.append("không mang thai")
        return "; ".join(parts)


    def prompt_summary(self) -> str:
        """Bản đưa vào system prompt (T-24.6, decisions #86). Dị ứng là chữ khách tự gõ (chat hoặc form web) nên có
        thể chứa câu lệnh nhằm điều khiển bot: chỉ giữ chữ, số, khoảng trắng, gạch nối; tối đa 5 mục × 30 ký tự.
        Sản phẩm có chất khách dị ứng đã bị loại bằng code trước khi tới LLM (rules/safety.safe_rows), nên LLM chỉ
        cần biết tên để giải thích, không cần nguyên văn.

        T-58.8 (decisions #107, giảm dữ liệu sức khoẻ gửi LLM bên ngoài): KHÔNG có trạng thái mang thai / cho con bú;
        dị ứng ghi thành "thành phần cần tránh". Ràng buộc do mang thai được đưa riêng dưới dạng đã suy ra
        (graph.system_prompt_for)."""
        clean = []
        for allergy in self.allergies[:5]:
            text = " ".join(_UNSAFE_PROMPT_CHARS.sub(" ", allergy).split())[:30]
            if text:
                clean.append(text)
        parts = []
        if self.skin_type:
            parts.append(SKIN_LABELS.get(self.skin_type, self.skin_type))
        if self.concerns:
            parts.append("vấn đề: " + ", ".join(CONCERN_LABELS.get(code, code) for code in self.concerns))
        if clean:
            parts.append("thành phần cần tránh: " + ", ".join(clean))
        return "; ".join(parts)


_UNSAFE_PROMPT_CHARS = re.compile(r"[^\w\s-]", re.UNICODE)


def _union(first: tuple[str, ...], second: tuple[str, ...], key=lambda value: value) -> tuple[str, ...]:
    seen, out = set(), []
    for value in (*first, *second):
        if key(value) not in seen:
            seen.add(key(value))
            out.append(value)
    return tuple(out)


def _path(customer_id: int) -> str:
    return f"/api/internal/customers/{customer_id}/profile"


def fetch_profile(customer_id: int | None, client: httpx.Client | None = None) -> SkinProfile | None:
    """Hồ sơ đã lưu của khách, None nếu chưa có / không có khách / backend lỗi (tư vấn tiếp như khách mới)."""
    if customer_id is None:
        return None
    try:
        body = get_json(_path(customer_id), client=client)
    except InternalApiError:
        return None
    if body is None:
        return None
    return SkinProfile(
        skin_type=(body.get("skinType") or None),
        concerns=tuple(body.get("skinConcerns") or ()),
        allergies=tuple(body.get("allergies") or ()),
        # Backend lưu false khi khách chưa khai, nên false được coi là "chưa biết".
        pregnant=True if body.get("pregnant") else None,
    )


def save_profile(customer_id: int, profile: SkinProfile, client: httpx.Client | None = None) -> bool:
    """PUT hồ sơ (thay toàn bộ, source = CHAT). Chỉ gọi sau khi khách xác nhận và đồng ý trong chat (UC-13)."""
    body = {
        "skinType": profile.skin_type,
        "skinConcerns": list(profile.concerns),
        "allergies": list(profile.allergies),
        "pregnant": bool(profile.pregnant),
        "consent": True,
    }
    try:
        put_json(_path(customer_id), body, client=client)
    except InternalApiError:
        return False
    return True
