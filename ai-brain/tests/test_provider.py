import json

import httpx
import pytest
from fastapi.testclient import TestClient

from app.catalog_access import require_config
from app.llm.base import LLMError
from app.llm.factory import get_provider
from app.llm.gemini import GeminiProvider
from app.llm.groq import GroqProvider
from app.main import app
from app.schemas import ChatRequest


def _request() -> ChatRequest:
    return ChatRequest(
        message_id="m1",
        channel="WEB",
        channel_owned=True,
        user_id="u1",
        text="Da dầu dùng kem chống nắng nào?",
    )


def test_default_provider_is_gemini(monkeypatch):
    monkeypatch.setenv("LLM_API_KEY", "test-key")
    monkeypatch.delenv("LLM_MODEL", raising=False)
    for unset in (None, "", "  "):
        if unset is None:
            monkeypatch.delenv("LLM_PROVIDER", raising=False)
        else:
            monkeypatch.setenv("LLM_PROVIDER", unset)
        provider = get_provider()
        assert isinstance(provider, GeminiProvider)
        assert provider.model == "gemini-3.6-flash"


def test_fake_provider_is_gone(monkeypatch):
    monkeypatch.setenv("LLM_PROVIDER", "fake")
    with pytest.raises(ValueError, match="đã bị bỏ"):
        get_provider()


def test_default_provider_requires_api_key(monkeypatch):
    monkeypatch.delenv("LLM_PROVIDER", raising=False)
    monkeypatch.delenv("LLM_API_KEY", raising=False)
    with pytest.raises(ValueError, match="LLM_API_KEY"):
        get_provider()


def test_brain_requires_catalog_database_url(monkeypatch):
    monkeypatch.delenv("CHATBOT_DB_URL", raising=False)
    with pytest.raises(ValueError, match="CHATBOT_DB_URL"):
        require_config()
    monkeypatch.setenv("CHATBOT_DB_URL", "postgresql://chatbot_reader:x@localhost:5432/omniai")
    require_config()


def test_provider_switches_with_env(monkeypatch):
    monkeypatch.setenv("LLM_API_KEY", "test-key")
    monkeypatch.setenv("LLM_PROVIDER", "GEMINI")
    monkeypatch.delenv("LLM_MODEL", raising=False)
    gemini = get_provider()
    assert isinstance(gemini, GeminiProvider)
    assert gemini.name == "gemini"
    assert gemini.model == "gemini-3.6-flash"

    monkeypatch.setenv("LLM_PROVIDER", "groq")
    monkeypatch.setenv("LLM_MODEL", "qwen/qwen3.8-27b")
    groq = get_provider()
    assert isinstance(groq, GroqProvider)
    assert groq.name == "groq"
    assert groq.model == "qwen/qwen3.8-27b"


def test_real_provider_requires_api_key(monkeypatch):
    monkeypatch.setenv("LLM_PROVIDER", "gemini")
    monkeypatch.delenv("LLM_API_KEY", raising=False)
    with pytest.raises(ValueError, match="LLM_API_KEY"):
        get_provider()


def test_unknown_provider_is_rejected(monkeypatch):
    monkeypatch.setenv("LLM_PROVIDER", "openai")
    with pytest.raises(ValueError, match="chưa được hỗ trợ"):
        get_provider()


def test_gemini_generate_sends_prompt_and_skips_thoughts():
    seen = {}

    def handler(request: httpx.Request) -> httpx.Response:
        seen["url"] = str(request.url)
        seen["key"] = request.headers["x-goog-api-key"]
        seen["body"] = json.loads(request.content)
        return httpx.Response(
            200,
            json={
                "candidates": [
                    {
                        "content": {
                            "parts": [
                                {"thought": True, "text": "suy nghĩ nội bộ"},
                                {"text": "Dạ da dầu nên chọn kem chống nắng kiềm dầu ạ."},
                            ]
                        }
                    }
                ]
            },
        )

    provider = GeminiProvider("gemini-3.6-flash", "test-key", transport=httpx.MockTransport(handler))
    answer = provider.generate(_request(), "Bạn là trợ lý của shop.")

    assert answer == "Dạ da dầu nên chọn kem chống nắng kiềm dầu ạ."
    assert seen["key"] == "test-key"
    assert "gemini-3.6-flash:generateContent" in seen["url"]
    assert seen["body"]["systemInstruction"]["parts"][0]["text"] == "Bạn là trợ lý của shop."
    assert seen["body"]["contents"][0]["parts"][0]["text"] == "Da dầu dùng kem chống nắng nào?"
    assert seen["body"]["generationConfig"]["thinkingConfig"] == {"thinkingLevel": "minimal"}  # mặc định, decisions #83
    assert "test-key" not in answer


def test_groq_gpt_oss_lowers_reasoning_effort():
    seen = {}

    def handler(request: httpx.Request) -> httpx.Response:
        seen["body"] = json.loads(request.content)
        seen["auth"] = request.headers["authorization"]
        return httpx.Response(200, json={"choices": [{"message": {"content": "Dạ shop đã nhận câu hỏi."}}]})

    provider = GroqProvider("openai/gpt-oss-20b", "test-key", transport=httpx.MockTransport(handler))
    answer = provider.generate(_request(), "prompt kênh")

    assert answer == "Dạ shop đã nhận câu hỏi."
    assert seen["body"]["reasoning_effort"] == "low"
    assert seen["body"]["tool_choice"] == "none"
    assert seen["body"]["messages"][0]["content"] == "prompt kênh"
    assert seen["auth"] == "Bearer test-key"


def test_groq_qwen_does_not_set_reasoning_effort():
    seen = {}

    def handler(request: httpx.Request) -> httpx.Response:
        seen["body"] = json.loads(request.content)
        return httpx.Response(200, json={"choices": [{"message": {"content": "Dạ được ạ."}}]})

    provider = GroqProvider("qwen/qwen3.8-27b", "test-key", transport=httpx.MockTransport(handler))
    assert provider.generate(_request(), "prompt") == "Dạ được ạ."
    assert "reasoning_effort" not in seen["body"]


def test_gemini_http_500_raises_llm_error():
    def handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(500, text="upstream down")

    provider = GeminiProvider("gemini-3.6-flash", "test-key", transport=httpx.MockTransport(handler))
    with pytest.raises(LLMError, match="HTTP 500"):
        provider.generate(_request(), "prompt")


def test_gemini_connect_error_raises_llm_error():
    def handler(request: httpx.Request) -> httpx.Response:
        raise httpx.ConnectError("connection refused")

    provider = GeminiProvider("gemini-3.6-flash", "test-key", transport=httpx.MockTransport(handler))
    with pytest.raises(LLMError, match="ConnectError") as error:
        provider.generate(_request(), "prompt")
    assert "test-key" not in str(error.value)


def test_chat_returns_502_when_provider_fails(monkeypatch):
    class Broken:
        name = "gemini"

        def generate(self, request, system_prompt):
            raise LLMError("gemini HTTP 500")

    monkeypatch.setattr("app.main.provider", Broken())
    client = TestClient(app, raise_server_exceptions=False)
    response = client.post(
        "/chat",
        json={"message_id": "m1", "channel": "WEB", "channel_owned": True, "user_id": "u1", "text": "giá kem"},
    )

    assert response.status_code == 502
    assert response.json() == {"error": "llm_unavailable"}


def test_provider_error_does_not_include_api_key():
    def handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(401, text="invalid key")

    provider = GeminiProvider("gemini-3.6-flash", "test-key", transport=httpx.MockTransport(handler))
    with pytest.raises(RuntimeError, match="HTTP 401") as error:
        provider.generate(_request(), "prompt")
    assert "test-key" not in str(error.value)


def test_gemini_thinking_level_from_env(monkeypatch):
    # T-44.1: mặc định "minimal" (PO chốt, decisions #83); LLM_THINKING_LEVEL đổi được, giá trị lạ thì app không khởi động.
    monkeypatch.setenv("LLM_PROVIDER", "gemini")
    monkeypatch.setenv("LLM_API_KEY", "test-key")
    monkeypatch.delenv("LLM_THINKING_LEVEL", raising=False)
    assert get_provider().thinking_level == "minimal"
    monkeypatch.setenv("LLM_THINKING_LEVEL", " Low ")
    provider = get_provider()
    assert provider.thinking_level == "low"
    seen = {}

    def handler(request):
        seen["body"] = json.loads(request.content)
        return httpx.Response(200, json={"candidates": [{"content": {"parts": [{"text": "ok"}]}}]})

    GeminiProvider("m", "k", transport=httpx.MockTransport(handler), thinking_level="minimal").generate(_request(), "p")
    assert seen["body"]["generationConfig"]["thinkingConfig"] == {"thinkingLevel": "minimal"}
    monkeypatch.setenv("LLM_THINKING_LEVEL", "none")
    with pytest.raises(ValueError, match="LLM_THINKING_LEVEL"):
        get_provider()


def test_prompt_does_not_name_internal_tools():
    # T-44.1: model từng chép "Tool get_price_and_stock" ra cho khách.
    from app.agent.graph import system_prompt_for

    assert "get_" not in system_prompt_for(_request(), ["A — B — 100.000đ"])


# ---------- US-42 (T-42.1): token của mỗi lần gọi LLM ----------


def test_gemini_records_usage_with_thought_tokens_as_output():
    def handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(
            200,
            json={
                "candidates": [{"content": {"parts": [{"text": "Dạ được ạ."}]}}],
                "usageMetadata": {"promptTokenCount": 812, "candidatesTokenCount": 40, "thoughtsTokenCount": 25},
            },
        )

    from app.llm.base import usage_of

    provider = GeminiProvider("gemini-3.6-flash", "test-key", transport=httpx.MockTransport(handler))
    assert usage_of(provider) is None
    provider.generate(_request(), "prompt")
    usage = usage_of(provider)
    assert usage is not None
    assert (usage.model, usage.input_tokens, usage.output_tokens) == ("gemini-3.6-flash", 812, 65)


def test_groq_records_usage_and_missing_usage_counts_zero():
    bodies = [
        {"choices": [{"message": {"content": "Dạ."}}], "usage": {"prompt_tokens": 300, "completion_tokens": 20}},
        {"choices": [{"message": {"content": "Dạ."}}]},
    ]

    def handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(200, json=bodies.pop(0))

    from app.llm.base import usage_of

    provider = GroqProvider("qwen/qwen3.8-27b", "test-key", transport=httpx.MockTransport(handler))
    provider.generate(_request(), "prompt")
    assert usage_of(provider).input_tokens == 300
    provider.generate(_request(), "prompt")
    assert (usage_of(provider).input_tokens, usage_of(provider).output_tokens) == (0, 0)


def test_usage_is_per_thread():
    import threading

    from app.llm.base import UsageTracker

    tracker = UsageTracker()
    tracker.record("m", 1, 2)
    seen = {}
    thread = threading.Thread(target=lambda: seen.setdefault("other", tracker.last_usage()))
    thread.start()
    thread.join()
    assert seen["other"] is None
    assert tracker.last_usage().input_tokens == 1
