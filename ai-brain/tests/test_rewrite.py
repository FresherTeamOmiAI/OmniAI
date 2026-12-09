"""US-28 (T-28.1, T-28.2): /rewrite sửa câu bị luật kênh chặn, không được thêm số liệu, chỉ hub gọi được."""

from fastapi.testclient import TestClient

import app.main
from app.llm.base import LLMError
from app.main import app as api

client = TestClient(api)
BODY = {"message_id": "m1", "channel": "SHOPEE", "text": "Serum BHA 2% giá 250.000đ, mua trên website rẻ hơn nhé",
        "rules": ["Không nhắc tới kênh bán/liên hệ khác"]}


class Rewriter:
    def __init__(self, answer=None, error=False):
        self.answer = answer
        self.error = error
        self.prompts = []

    def generate(self, request, system_prompt):
        self.prompts.append(system_prompt)
        if self.error:
            raise LLMError("hết quota")
        return self.answer


def test_rewrite_returns_the_fixed_sentence_and_tells_the_model_the_rules(monkeypatch):
    rewriter = Rewriter("Serum BHA 2% giá 250.000đ, bạn đặt ngay trên Shopee nhé")
    monkeypatch.setattr(app.main, "provider", rewriter)

    body = client.post("/rewrite", json=BODY).json()

    assert body["reply"] == "Serum BHA 2% giá 250.000đ, bạn đặt ngay trên Shopee nhé"
    assert "Không nhắc tới kênh bán/liên hệ khác" in rewriter.prompts[0]
    assert "Shopee" in rewriter.prompts[0]  # luật của đúng kênh được thêm vào prompt


def test_rewrite_that_invents_numbers_is_dropped(monkeypatch):
    monkeypatch.setattr(app.main, "provider", Rewriter("Serum BHA 2% chỉ còn 199.000đ trên Shopee nhé"))
    assert client.post("/rewrite", json=BODY).json()["reply"] == ""


def test_llm_error_means_no_rewrite(monkeypatch):
    monkeypatch.setattr(app.main, "provider", Rewriter(error=True))
    assert client.post("/rewrite", json=BODY).json()["reply"] == ""


def test_only_the_hub_can_ask_for_a_rewrite(monkeypatch):
    monkeypatch.setattr(app.main, "provider", Rewriter("Dạ bạn đặt trên Shopee nhé"))
    monkeypatch.setenv("INTERNAL_API_TOKEN", "hub-secret")
    assert client.post("/rewrite", json=BODY).status_code == 401
    assert client.post("/rewrite", json=BODY, headers={"X-Internal-Token": "hub-secret"}).status_code == 200


class MeteredRewriter(Rewriter):
    """Rewriter có đo token như provider thật (UsageTracker)."""

    def __init__(self, answer):
        super().__init__(answer)
        from app.llm.base import UsageTracker

        self.usage = UsageTracker()

    def generate(self, request, system_prompt):
        self.usage.record("gemini-test", 300, 20)
        return super().generate(request, system_prompt)


def test_rewrite_reports_tokens_even_when_the_rewrite_is_dropped(monkeypatch):
    # T-42.1 bổ sung: hub cộng token của lượt viết lại vào chi phí câu trả lời.
    monkeypatch.setattr(app.main, "provider", MeteredRewriter("Serum BHA 2% giá 250.000đ, đặt trên Shopee nhé"))
    body = client.post("/rewrite", json=BODY).json()
    assert body["usage"] == {"model": "gemini-test", "input_tokens": 300, "output_tokens": 20}

    monkeypatch.setattr(app.main, "provider", MeteredRewriter("Chỉ còn 199.000đ trên Shopee nhé"))
    body = client.post("/rewrite", json=BODY).json()
    assert body["reply"] == ""
    assert body["usage"]["input_tokens"] == 300


def test_rewrite_without_metering_has_no_usage(monkeypatch):
    monkeypatch.setattr(app.main, "provider", Rewriter("Dạ bạn đặt trên Shopee nhé"))
    assert client.post("/rewrite", json=BODY).json()["usage"] is None
