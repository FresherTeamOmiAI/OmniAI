"""Viết lại câu trả lời bị luật kênh chặn (US-28, T-28.1, decisions #89). Hub chỉ gọi khi bỏ câu vi phạm bằng code
không đủ, tối đa 1 lần mỗi lượt; câu mới vẫn phải qua PolicyEngine của hub.

LLM chỉ được sửa cách nói, không được thêm thông tin: câu viết lại có con số không có trong câu gốc (giá, %, ngày) thì
bỏ (trả rỗng → hub dùng câu fallback), để bước sửa luật không thành chỗ bịa giá.
"""

import re

from app.llm.base import LLMError, reset_usage, usage_of
from app.rules.channel_prompt import marketplace_rules
from app.rules.claims import drop_claim_echoes
from app.schemas import ChatRequest, RewriteRequest, RewriteResponse

_NUMBER = re.compile(r"\d+(?:[.,]\d+)*")


def numbers(text: str) -> set[str]:
    return {n.replace(",", ".") for n in _NUMBER.findall(text)}


def system_prompt(request: RewriteRequest) -> str:
    rules = "; ".join(r.strip() for r in request.rules if r.strip()) or "luật của sàn"
    return (
        "Bạn sửa câu trả lời của trợ lý shop mỹ phẩm cho đúng luật kênh. Câu gốc vi phạm: " + rules + "."
        " Giữ nguyên ý tư vấn, tên sản phẩm và các con số đã có; bỏ hoặc viết lại phần vi phạm; không thêm thông tin,"
        " số liệu hay sản phẩm mới. Chỉ trả về câu đã sửa, văn bản thuần, tối đa 4 câu."
        + marketplace_rules(request.channel)
    )


def rewrite(request: RewriteRequest, provider) -> RewriteResponse:
    chat_like = ChatRequest(message_id=request.message_id, channel=request.channel, channel_owned=False,
                            user_id="rewrite", text=request.text)
    reset_usage(provider)
    try:
        answer = provider.generate(chat_like, system_prompt(request)).strip()
    except LLMError:
        return RewriteResponse(reply="", usage=usage_of(provider))
    usage = usage_of(provider)  # đã tốn token dù câu viết lại có bị bỏ hay không
    if not answer or not numbers(answer) <= numbers(request.text):
        return RewriteResponse(reply="", usage=usage)
    answer, _ = drop_claim_echoes(answer)  # E2E-05 (T-58.2): câu viết lại cũng không nhắc lại lời hứa hiệu quả
    return RewriteResponse(reply=answer, usage=usage)
