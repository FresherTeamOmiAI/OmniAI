import threading
from typing import Protocol

from app.schemas import ChatRequest, Usage


class LLMError(RuntimeError):
    """Gemini hoặc Groq lỗi HTTP, trả nội dung rỗng, hoặc lỗi mạng/timeout."""


class LLMProvider(Protocol):
    """Mọi provider (API free tier, model local) cùng 1 interface để bench so sánh được.

    App chỉ có provider thật. pytest dùng stub trong tests/stubs.py (decisions #25).
    """

    name: str

    def generate(self, request: ChatRequest, system_prompt: str) -> str: ...


class UsageTracker:
    """Token của lần ``generate`` gần nhất **trong luồng hiện tại** (US-42, T-42.1).

    Provider dùng chung cho mọi request, FastAPI chạy endpoint sync trên nhiều luồng: giữ theo luồng để request này
    không đọc nhầm token của request khác. ``last_usage()`` trả None nếu luồng chưa gọi LLM.
    """

    def __init__(self) -> None:
        self._local = threading.local()

    def reset(self) -> None:
        self._local.usage = None

    def record(self, model: str, input_tokens: int | None, output_tokens: int | None) -> None:
        self._local.usage = Usage(model=model, input_tokens=input_tokens or 0, output_tokens=output_tokens or 0)

    def last_usage(self) -> Usage | None:
        return getattr(self._local, "usage", None)


def usage_of(provider: object) -> Usage | None:
    """Token của lần gọi LLM vừa xong; provider không đo (stub) thì None."""
    tracker = getattr(provider, "usage", None)
    return tracker.last_usage() if isinstance(tracker, UsageTracker) else None


def reset_usage(provider: object) -> None:
    tracker = getattr(provider, "usage", None)
    if isinstance(tracker, UsageTracker):
        tracker.reset()
