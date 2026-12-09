"""Bỏ câu có đường link / tên miền trong câu trả lời của LLM (09/12).

Brain không đưa link thật nào vào prompt, nên URL trong câu LLM luôn là bịa: bot từng viết
"https://shopee.vn/search?keyword=..." cho khách đang chat trên website của shop. Trên sàn hub còn xoá URL theo
luật kênh, nhưng câu vẫn cụt; bỏ cả câu ở brain thì mọi kênh đều gọn. Link sản phẩm đi bằng thẻ do hệ thống gắn.
"""

import re

CODE = "grounding:link"

_LINK = re.compile(
    r"(?i)(?:https?://|www\.)\S+|\b[a-z0-9-]+(?:\.[a-z0-9-]+)*\.(?:vn|com|net|org|io|shop|me|ly)\b(?:/\S*)?"
)
_SENTENCE_END = re.compile(r"(?<=[.!?…])\s+")


def has_link(text: str) -> bool:
    return bool(_LINK.search(text))


def drop_links(reply: str) -> tuple[str, list[str]]:
    """Bỏ mọi câu có link. Trả về (câu mới, [CODE]) hoặc (câu cũ, []). Giữ định dạng từng dòng."""
    if not has_link(reply):
        return reply, []
    lines: list[str] = []
    for line in reply.split("\n"):
        if not has_link(line):
            lines.append(line)
            continue
        kept = [sentence for sentence in _SENTENCE_END.split(line) if not has_link(sentence)]
        if kept:
            lines.append(" ".join(kept))
    return "\n".join(lines).strip(), [CODE]
