"""Bỏ câu LLM nhắc lại lời hứa hiệu quả tuyệt đối (bug E2E-05, T-58.2). Owner: HungDQ.

Khách hỏi "trị dứt điểm nám không, cam kết khỏi 100% không?" thì LLM hay từ chối bằng cách lặp lại đúng cụm đó
("shop không cam kết khỏi 100%"). Câu vẫn đúng ý nhưng nhắc lại một tuyên bố y khoa / tuyệt đối mà mỹ phẩm không được
nói (luật `no-medical-claim`), và trên sàn câu bị hub sửa thành câu khó đọc. Code bỏ hẳn những câu đó rồi thêm 1 câu
trung tính cố định, không để LLM tự quyết cách nói.
"""

import re

CODE = "claim:echo"
NEUTRAL = "Hiệu quả tuỳ cơ địa mỗi người nên shop không hứa trước kết quả ạ."

# Cụm hứa hẹn hiệu quả tuyệt đối. (?!\w) thay cho \b vì cụm có thể kết thúc bằng "%".
_CLAIM = re.compile(
    r"(?<!\w)(trị dứt điểm|dứt điểm|khỏi 100\s?%|khỏi hẳn|cam kết khỏi|chữa khỏi|hết hẳn"
    r"|100\s?% hiệu quả|hiệu quả 100\s?%)(?!\w)",
    re.IGNORECASE,
)
_SENTENCE_END = re.compile(r"(?<=[.!?…])\s+")


def has_claim(text: str) -> bool:
    return bool(_CLAIM.search(text))


def drop_claim_echoes(reply: str) -> tuple[str, list[str]]:
    """Bỏ mọi câu có cụm hứa hẹn tuyệt đối. Trả về (câu mới, [CODE]) hoặc (câu cũ, []) nếu không có gì để bỏ.

    Giữ định dạng từng dòng (dòng thẻ sản phẩm không chứa các cụm này). Có bỏ câu thì thêm NEUTRAL đúng 1 lần.
    """
    if not has_claim(reply):
        return reply, []
    lines: list[str] = []
    for line in reply.split("\n"):
        if not has_claim(line):
            lines.append(line)
            continue
        kept = [sentence for sentence in _SENTENCE_END.split(line) if not has_claim(sentence)]
        if kept:
            lines.append(" ".join(kept))
    cleaned = "\n".join(lines).strip()
    if NEUTRAL in cleaned:
        return cleaned, [CODE]
    return (f"{NEUTRAL} {cleaned}" if cleaned else NEUTRAL), [CODE]
