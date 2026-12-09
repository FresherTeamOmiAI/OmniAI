"""Phần luật kênh sàn trong system prompt, sinh từ YAML của đúng kênh (US-21, T-21.7).

Trước đây mọi kênh sàn dùng chung một câu viết cho Shopee: cấm chữ "TikTok" mà không cấm "Shopee", nên trên TikTok
model hay nhắc Shopee rồi bị policy của hub chặn. Giờ đọc `shared/policies/<kênh>.yaml` (cùng file hub dùng để
chặn): mô tả các luật, các từ bị cấm của luật `no-other-channel`, `max_length`. Kênh không có YAML thì dùng câu chung.
"""

import re
from functools import lru_cache
from pathlib import Path

import yaml

_POLICY_DIR = Path(__file__).resolve().parents[3] / "shared" / "policies"
# Từ trong pattern `\b(a|b|c)\b` của luật no-other-channel. Chỉ lấy chữ, bỏ nhóm regex lồng nhau.
_ALTERNATION = re.compile(r"\(([^()]*)\)")
DEFAULT_MAX_LENGTH = 1000


@lru_cache(maxsize=8)
def _policy(channel: str) -> dict | None:
    path = _POLICY_DIR / f"{channel.lower()}.yaml"
    if not path.is_file():
        return None
    return yaml.safe_load(path.read_text(encoding="utf-8"))


def max_length(channel: str) -> int:
    """Độ dài tối đa (ký tự) hub cắt câu trả lời của kênh, cùng `max_length` trong YAML hub dùng."""
    doc = _policy(channel) or {}
    return int(doc.get("max_length") or DEFAULT_MAX_LENGTH)


def forbidden_words(channel: str) -> list[str]:
    """Các từ luật no-other-channel của kênh chặn, giữ thứ tự trong YAML."""
    doc = _policy(channel) or {}
    words: list[str] = []
    for rule in doc.get("rules") or []:
        if rule.get("id") != "no-other-channel":
            continue
        for group in _ALTERNATION.findall(str(rule.get("pattern", ""))):
            words += [word.strip() for word in group.split("|") if word.strip() and word.strip() not in words]
    return words


def marketplace_rules(channel: str) -> str:
    """Câu luật thêm vào cuối system prompt cho kênh sàn."""
    doc = _policy(channel)
    if doc is None:
        return (
            f" Đây là kênh sàn {channel}: tuyệt đối không nhắc kênh khác, không gửi link, "
            f"không cho/xin số điện thoại. Câu trả lời dưới {DEFAULT_MAX_LENGTH} ký tự."
        )
    name = str(doc.get("display_name") or channel)
    descriptions = [str(rule["description"]).strip() for rule in doc.get("rules") or [] if rule.get("description")]
    words = forbidden_words(channel)
    max_length = int(doc.get("max_length") or DEFAULT_MAX_LENGTH)
    text = f" Đây là kênh sàn {name}, chỉ tư vấn và bán trong {name}."
    if descriptions:
        text += " Luật của sàn: " + "; ".join(d[0].lower() + d[1:] for d in descriptions) + "."
    if words:
        text += (
            " Tuyệt đối không viết các từ: " + ", ".join(words) + "; không viết http hay www."
            # T-45.5: khi từ chối, model hay lặp lại đúng chữ khách dùng ("không chia sẻ Zalo"), hub phải thay cả câu.
            " Kể cả khi từ chối cũng không lặp lại các từ đó: chỉ nói shop hỗ trợ ngay trong khung chat này."
        )
    return text + f" Câu trả lời dưới {max_length} ký tự."
