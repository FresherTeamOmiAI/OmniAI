"""Trích hồ sơ da từ câu chat và hỏi khách xác nhận trước khi lưu (US-19, T-19.1, UC-13).

Tất định, không gọi LLM: luật từ khoá cho loại da, vấn đề da, dị ứng, mang thai / cho con bú. Loại da và vấn đề da
chỉ tính khi khách nói về chính mình ("da mình dầu", "em bị mụn"), để câu hỏi chung như "da dầu dùng gì" không thành
hồ sơ. Hồ sơ trích ra chỉ dùng trong cuộc chat; chỉ lưu khi bot đã hỏi lại và khách trả lời đồng ý (BR của UC-13).
Brain không giữ trạng thái: lượt bot hỏi lưu được nhận ra bằng câu ASK_SAVE trong history.
"""

import re
import unicodedata

from app.schemas import HistoryTurn
from app.tools.customer_profile import SkinProfile

# T-58.8 (decisions #107): nói rõ nơi xử lý. Hồ sơ đã lưu chỉ gửi cho LLM phần cần để tư vấn (không gửi trạng thái mang thai).
ASK_SAVE = (
    'Bạn trả lời "đồng ý" để shop lưu hồ sơ này, lần sau hỏi ở kênh nào đã liên kết shop cũng tư vấn theo hồ sơ.'
    " Shop dùng dịch vụ AI Google Gemini (máy chủ ở nước ngoài) để soạn câu trả lời và chỉ gửi sang đó phần hồ sơ cần cho tư vấn."
)
SAVED = "Shop đã lưu hồ sơ da của bạn: {summary}. Bạn sửa hoặc xoá được trong mục Hồ sơ da trên web của shop."
SAVED_MARKETPLACE = "Shop đã lưu hồ sơ da của bạn: {summary}."
NOT_SAVED = "Dạ shop không lưu, chỉ dùng thông tin này trong cuộc trò chuyện hôm nay ạ."
SAVE_FAILED = "Shop chưa lưu được hồ sơ lúc này, bạn nhắn lại sau giúp shop nhé."

_SELF = re.compile(r"\b(mình|em|tôi|tớ|tui|tao|da mình|da em|da tôi|da tớ|bị|hay bị|đang bị|của mình)\b")
_SKIN = (
    ("hỗn hợp", "combination"),
    ("nhạy cảm", "sensitive"),
    ("dầu", "oily"),
    ("nhờn", "oily"),
    ("khô", "dry"),
    ("thường", "normal"),
)
_SKIN_PHRASE = re.compile(
    r"\bda\s+(?:(?:mình|em|tôi|tớ|tui)\s+)?(?:là\s+|thuộc\s+|bị\s+|hơi\s+|rất\s+|khá\s+)?(?:da\s+)?"
    r"(hỗn hợp|nhạy cảm|dầu|nhờn|khô|thường)\b"
)
_CONCERNS = (
    ("acne", ("mụn",)),
    ("oil-control", ("đổ dầu", "bóng dầu", "tiết nhiều dầu", "nhiều dầu")),
    ("pores", ("lỗ chân lông",)),
    ("hydration", ("khô ráp", "thiếu ẩm", "mất nước", "bong tróc", "căng rát")),
    ("dullness", ("xỉn màu", "sạm", "kém sáng", "không đều màu")),
    ("dark-spots", ("thâm", "nám", "tàn nhang", "đốm nâu")),
    ("aging", ("nếp nhăn", "lão hoá", "lão hóa", "chảy xệ")),
    ("sensitivity", ("kích ứng", "mẩn đỏ", "đỏ rát", "ửng đỏ")),
    ("barrier", ("hàng rào bảo vệ", "da mỏng yếu", "da yếu")),
)
_NEGATION = re.compile(r"(không|chẳng|chưa|hết|đâu có)\s+(?:\S+\s+){0,2}$")
_ALLERGY = re.compile(r"dị ứng\s+(?:với\s+|vs\s+|cả\s+)?([^.,;!?\n]+)")
_ALLERGY_STOP = re.compile(
    r"\s+(?:nên|thì|ạ|nha|nhé|nhe|á|ấy|lắm|quá|đó|mà|nữa|hay|vậy|shop|có|không|dùng|được|cho|khi)\b.*$"
)
_PREGNANT = ("đang mang thai", "mang thai", "có bầu", "đang bầu", "bầu bí", "cho con bú", "mẹ bỉm", "đang mang bầu")
_NOT_PREGNANT = ("không mang thai", "không có bầu", "chưa có bầu", "hết cho con bú", "không cho con bú", "cai sữa rồi")

_YES = ("đồng ý", "ok", "oke", "okay", "ừ", "uh", "ừm", "có", "lưu", "được", "yes", "đúng rồi", "chuẩn")
_NO = ("không", "khong", "thôi", "khỏi", "no", "đừng", "chưa")


def _fold(text: str) -> str:
    return unicodedata.normalize("NFC", text).lower().strip()


def _negated(text: str, start: int) -> bool:
    return bool(_NEGATION.search(text[max(0, start - 20):start]))


def extract_profile(text: str) -> SkinProfile | None:
    """Hồ sơ khách tự khai trong 1 câu, None nếu câu không có gì."""
    lowered = _fold(text)
    personal = bool(_SELF.search(lowered))

    skin = None
    if personal:
        for match in _SKIN_PHRASE.finditer(lowered):
            if not _negated(lowered, match.start()):
                skin = next(code for phrase, code in _SKIN if phrase == match.group(1))
                break

    concerns: list[str] = []
    if personal:
        for code, phrases in _CONCERNS:
            for phrase in phrases:
                index = lowered.find(phrase)
                if index >= 0 and not _negated(lowered, index) and code not in concerns:
                    concerns.append(code)
                    break

    allergies: list[str] = []
    for match in _ALLERGY.finditer(lowered):
        if _negated(lowered, match.start()):
            continue
        raw = _ALLERGY_STOP.sub("", match.group(1)).strip()
        if not raw or raw in {"gì", "gì cả", "gì hết"}:
            continue
        for part in re.split(r"\s*(?:,|\bvà\b|\bvới\b|/)\s*", raw):
            part = part.strip()[:60]
            if part and part.lower() not in [a.lower() for a in allergies]:
                allergies.append(part)

    pregnant = None
    if any(phrase in lowered for phrase in _NOT_PREGNANT):
        pregnant = False
    elif any(phrase in lowered for phrase in _PREGNANT):
        pregnant = True

    profile = SkinProfile(skin, tuple(concerns), tuple(allergies[:10]), pregnant)
    return None if profile.empty else profile


def session_profile(history: list[HistoryTurn], text: str) -> SkinProfile:
    """Hồ sơ khách khai trong cuộc chat này (các lượt của khách trong history + câu hiện tại), cũ trước mới sau."""
    profile = SkinProfile()
    for turn in history:
        if turn.role.lower() in {"user", "customer"}:
            profile = profile.merged(extract_profile(turn.content))
    return profile.merged(extract_profile(text))


def asked_to_save(history: list[HistoryTurn]) -> bool:
    """Lượt bot ngay trước có hỏi lưu hồ sơ không."""
    for turn in reversed(history):
        if turn.role.lower() in {"assistant", "bot"}:
            return ASK_SAVE in turn.content
    return False


def consent_answer(text: str) -> bool | None:
    """True = đồng ý lưu, False = không, None = khách nói chuyện khác."""
    lowered = re.sub(r"[.!?,~…]+", " ", _fold(text)).strip()
    if len(lowered) > 40:
        return None
    if any(lowered == word or lowered.startswith(word + " ") for word in _NO) and "đồng ý" not in lowered:
        return False
    if any(lowered == word or lowered.startswith(word + " ") or lowered.endswith(" " + word) for word in _YES):
        return True
    return None


def append_within(reply: str, tail: str, limit: int) -> str:
    """Nối `tail` vào cuối `reply` mà tổng không quá `limit` ký tự: thiếu chỗ thì cắt bớt phần trước (ở xuống dòng
    hoặc dấu cách gần nhất, thêm "…"). Hub cắt câu dài ở cuối (policy `max_length`), nên câu hỏi lưu hồ sơ đặt cuối
    sẽ mất trên kênh sàn (1000 ký tự) nếu không chừa chỗ trước."""
    if len(reply) + 1 + len(tail) <= limit:
        return reply + "\n" + tail
    budget = limit - len(tail) - 2  # "…" + xuống dòng
    if budget <= 0:
        return tail[:limit]
    head = reply[:budget]
    cut = max(head.rfind("\n"), head.rfind(" "))
    if cut >= budget // 2:
        head = head[:cut]
    return head.rstrip() + "…\n" + tail


def ask_to_save(profile: SkinProfile) -> str:
    return f"Shop ghi nhận hồ sơ da của bạn: {profile.summary()}. {ASK_SAVE}"

