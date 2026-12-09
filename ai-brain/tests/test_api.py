import re

from fastapi.testclient import TestClient

from app.agent.graph import system_prompt_for
from app.main import app
from app.schemas import ChatRequest

client = TestClient(app)


def chat(text: str, channel: str = "WEB", owned: bool = True, history: list | None = None) -> dict:
    response = client.post(
        "/chat",
        json={
            "message_id": "m1",
            "channel": channel,
            "channel_owned": owned,
            "user_id": "u1",
            "text": text,
            "history": history or [],
        },
    )
    assert response.status_code == 200
    return response.json()


def test_health():
    assert client.get("/health").json()["status"] == "ok"


def test_chat_returns_reply():
    body = chat("Kem chống nắng cho da dầu")
    assert body["reply"]
    assert body["provider"] == "stub"


def test_pregnancy_with_retinol_adds_warning():
    body = chat("Mình đang mang thai, dùng serum retinol được không?")
    assert "pregnancy:retinoid" in body["warnings"]
    assert body["reply"].startswith("Lưu ý:")


def test_prompt_lists_public_product_names_only():
    request = ChatRequest(
        message_id="m1",
        channel="WEB",
        channel_owned=True,
        user_id="u1",
        text="Da dầu buổi tối dùng gì?",
    )
    prompt = system_prompt_for(request, ["Lumi Lab — Dung dịch BHA 2% làm sạch lỗ chân lông"])
    assert "Lumi Lab — Dung dịch BHA 2%" in prompt
    assert "289000" not in prompt
    assert "email" not in prompt


def test_shopee_prompt_forbids_off_platform_contact():
    request = ChatRequest(
        message_id="m-shopee",
        channel="SHOPEE",
        channel_owned=False,
        user_id="u1",
        text="Có Zalo không shop?",
    )
    prompt = system_prompt_for(request)
    assert "zalo" in prompt.lower()
    assert "http" in prompt
    assert "1000" in prompt
    assert "tiktok" in prompt.lower()


def test_tiktok_prompt_forbids_shopee_not_tiktok():
    """T-21.7: luật trong prompt lấy từ tiktok.yaml, không dùng lại câu viết cho Shopee."""
    request = ChatRequest(message_id="m-tt", channel="TIKTOK", channel_owned=False, user_id="u1", text="hi")
    prompt = system_prompt_for(request)
    forbidden = prompt.split("Tuyệt đối không viết các từ:")[1].split(";")[0].lower()
    assert "shopee" in forbidden
    assert "tiktok" not in forbidden
    assert "TikTok Shop" in prompt
    assert "1000 ký tự" in prompt


def test_owned_channel_prompt_has_no_marketplace_rules():
    request = ChatRequest(message_id="m-web", channel="WEB", channel_owned=True, user_id="u1", text="hi")
    assert "Tuyệt đối không viết" not in system_prompt_for(request)


def test_price_question_does_not_invent_a_number():
    body = chat("Kem chống nắng giá bao nhiêu shop?")
    assert "450.000" not in body["reply"]
    assert "mã hoặc tên" in body["reply"]
    assert "grounding:price" not in body["warnings"]


def test_product_question_prefixes_catalog_suggestions(monkeypatch):
    from app.rag.search import ProductRow

    monkeypatch.setattr(
        "app.agent.graph.load_search_rows",
        lambda: [
            ProductRow(
                sku="LUMI-SUN-01",
                brand="Lumi Lab",
                name="Kem chống nắng kiềm dầu SPF50+ PA++++",
                category="sunscreen",
                skin_types="oily,combination",
                skin_concerns="oil-control",
                usage_time="am",
                price_web=289_000,
                price_shopee=299_000,
                price_tiktok=279_000,
            )
        ],
    )
    body = chat("kem chống nắng cho da dầu dưới 300k")
    assert body["reply"].startswith("Gợi ý trong shop:")
    assert "Kem chống nắng kiềm dầu" in body["reply"]


def test_unmatched_request_does_not_invent_a_name(monkeypatch):
    from app.rag.search import ProductRow

    monkeypatch.setattr(
        "app.agent.graph.load_search_rows",
        lambda: [
            ProductRow(
                sku="LUMI-SUN-01",
                brand="Lumi Lab",
                name="Kem chống nắng kiềm dầu SPF50+ PA++++",
                category="sunscreen",
                skin_types="oily",
                skin_concerns="",
                usage_time="am",
                price_web=289_000,
                price_shopee=299_000,
                price_tiktok=279_000,
            )
        ],
    )
    body = chat("nước hoa nam dưới 10k")
    assert "chưa có sản phẩm" in body["reply"]
    assert "Lumi Lab" not in body["reply"]


def test_llm_naming_a_brand_outside_the_catalog_does_not_reach_the_customer(monkeypatch):
    """T-10.4: câu LLM viết sau danh sách gợi ý không được nêu hãng ngoài catalog."""
    from app.main import provider

    monkeypatch.setattr("app.agent.graph.load_search_rows", _sun_rows)
    monkeypatch.setattr(
        provider,
        "generate",
        lambda request, prompt: "Lumi Lab hợp da dầu. Anessa Perfect UV cũng rất tốt nhé. Thoa lại sau 2 giờ.",
    )
    body = chat("kem chống nắng cho da dầu dưới 300k")
    assert "Anessa" not in body["reply"]
    assert "Thoa lại sau 2 giờ." in body["reply"]
    assert "grounding:product" in body["warnings"]


def test_one_million_budget_is_not_read_as_one_thousand(monkeypatch):
    """T-10.4: "dưới 1 triệu" trước đây thành 1.000đ và bot trả "chưa có sản phẩm"."""
    monkeypatch.setattr("app.agent.graph.load_search_rows", _sun_rows)
    body = chat("kem chống nắng cho da dầu dưới 1 triệu")
    assert body["reply"].startswith("Gợi ý trong shop:")
    assert "chưa có sản phẩm" not in body["reply"]


def _sun_rows():
    from app.rag.search import ProductRow

    def row(sku, brand, name, price, description):
        return ProductRow(
            sku=sku,
            brand=brand,
            name=name,
            category="sunscreen",
            skin_types="oily",
            skin_concerns="sun-protection",
            usage_time="am",
            price_web=price,
            price_shopee=price,
            price_tiktok=price,
            description=description,
        )

    return [
        row("LUMI-SUN-01", "Lumi Lab", "Kem chống nắng kiềm dầu SPF50+ PA++++", 289_000, "Thoa hai đốt ngón tay buổi sáng."),
        row("SEN-SUN-58", "Sen Việt", "Kem chống nắng rau má SPF50", 279_000, "Thoa rau má buổi sáng, làm dịu."),
        row("LUMI-SUN-56", "Lumi Lab", "Xịt chống nắng kiềm dầu SPF50", 255_000, "Xịt lại trong ngày, không xịt mặt."),
        row("VAN-SUN-55", "Vân Khê", "Kem chống nắng lai SPF50+ PA++++", 349_000, "Không được gợi ý khi khách hỏi cách dùng."),
    ]


def test_usage_followup_stays_on_the_suggested_products(monkeypatch):
    monkeypatch.setattr("app.agent.graph.load_search_rows", lambda: _sun_rows())
    suggestion = (
        "Gợi ý trong shop:\n"
        "1. Lumi Lab — Kem chống nắng kiềm dầu SPF50+ PA++++ — 289.000đ\n"
        "2. Sen Việt — Kem chống nắng rau má SPF50 — 279.000đ\n"
        "3. Lumi Lab — Xịt chống nắng kiềm dầu SPF50 — 255.000đ"
    )
    history = [
        {"role": "user", "content": "kem chống nắng cho da dầu dưới 300k"},
        {"role": "assistant", "content": suggestion},
    ]
    group = chat("cách sử dụng của bọn này là gì", history=history)
    assert "Gợi ý trong shop" not in group["reply"]
    assert "Thoa hai đốt ngón tay" in group["reply"]
    assert "Thoa rau má" in group["reply"]
    assert "không xịt mặt" in group["reply"]
    assert "VAN-SUN-55" not in group["reply"]

    named = chat(
        "SEN-SUN-58 Kem chống nắng rau má SPF50",
        history=history + [{"role": "user", "content": "cách sử dụng của bọn này là gì"}],
    )
    assert named["reply"].startswith("Cách dùng:")
    assert "SEN-SUN-58" in named["reply"]
    assert "Thoa rau má" in named["reply"]
    assert "VAN-SUN-55" not in named["reply"]
    assert "LUMI-SUN-01" not in named["reply"]

    again = chat(
        "là cách sử dụng của nó ấy",
        history=history
        + [
            {"role": "user", "content": "cách sử dụng của bọn này là gì"},
            {"role": "user", "content": "SEN-SUN-58 Kem chống nắng rau má SPF50"},
        ],
    )
    assert "SEN-SUN-58" in again["reply"]
    assert "Thoa rau má" in again["reply"]
    assert "VAN-SUN-55" not in again["reply"]


def test_usage_without_history_does_not_reuse_another_chat(monkeypatch):
    monkeypatch.setattr("app.agent.graph.load_search_rows", lambda: _sun_rows())
    body = chat("cách sử dụng của bọn này là gì")
    assert "mã hoặc tên" in body["reply"]
    assert "LUMI-SUN-01" not in body["reply"]


def test_price_from_the_backend_is_kept(monkeypatch):
    from app.tools.price_stock import PriceStock

    monkeypatch.setattr(
        "app.tools.price_stock.fetch_price_stock",
        lambda sku, client=None: PriceStock(
            "LUMI-SUN-01", "Lumi Lab", "Kem chống nắng kiềm dầu SPF50+", "sunscreen", {"WEB": 289000}, 12
        ),
    )
    monkeypatch.setattr("app.agent.graph.load_search_rows", lambda: [])
    body = chat("LUMI-SUN-01 giá bao nhiêu shop?")
    assert "289.000đ" in body["reply"]
    assert "còn 12" in body["reply"]
    assert "450.000" not in body["reply"]
    assert "grounding:price" not in body["warnings"]


def test_prompt_tells_llm_not_to_repeat_cards(monkeypatch):
    # T-44.1: thẻ gợi ý đã có tên + giá; LLM chép lại cả danh sách làm câu dài, vượt mốc 5 giây.
    import app.agent.graph as graph
    from tests.test_search import catalog_rows

    rows = catalog_rows()
    monkeypatch.setattr(graph, "load_search_rows", lambda: rows)
    seen = {}

    def capture(request, system_prompt):
        seen["prompt"] = system_prompt
        return "Dạ các sản phẩm này hợp da dầu ạ."

    monkeypatch.setattr("app.main.provider.generate", capture)
    body = chat("Kem chống nắng cho da dầu")
    assert body["reply"].startswith("Gợi ý trong shop:")
    assert "Không liệt kê lại danh sách" in seen["prompt"]
    # Thẻ đã có giá: dòng sản phẩm trong prompt không còn giá, LLM không có giá để chép lại.
    assert body["products"] and not re.search(r"\d{2,3}\.000đ", seen["prompt"])

    request = ChatRequest(message_id="m", channel="WEB", channel_owned=True, user_id="u", text="chào shop")
    assert "Không liệt kê lại" not in system_prompt_for(request, ["Lumi Lab — A — 100.000đ"])


def test_llm_repeating_card_price_is_kept(monkeypatch):
    # Prompt không có giá nhưng LLM lỡ nêu đúng giá trên thẻ thì giữ; giá bịa vẫn bị bỏ.
    import app.agent.graph as graph
    from tests.test_search import catalog_rows

    rows = catalog_rows()
    monkeypatch.setattr(graph, "load_search_rows", lambda: rows)
    monkeypatch.setattr("app.main.provider.generate", lambda request, system_prompt: "Dạ ạ.")
    price = chat("Kem chống nắng cho da dầu")["reply"].split("\n")[1].rsplit("— ", 1)[1]

    monkeypatch.setattr(
        "app.main.provider.generate",
        lambda request, system_prompt: f"Sản phẩm đầu giá {price}. Sản phẩm khác giá 123.000đ.",
    )
    text = chat("Kem chống nắng cho da dầu")["reply"]
    assert f"Sản phẩm đầu giá {price}." in text and "123.000đ" not in text


def test_chat_returns_llm_usage_only_when_llm_was_called(monkeypatch):
    """US-42 (T-42.1): backend tính chi phí từ `usage`; câu không qua LLM thì `usage` null."""
    import app.main
    from app.llm.base import UsageTracker
    from tests.stubs import StubProvider

    class MeteredStub(StubProvider):
        def __init__(self) -> None:
            self.usage = UsageTracker()

        def generate(self, request, system_prompt):
            self.usage.record("stub-model", 500, 42)
            return super().generate(request, system_prompt)

    monkeypatch.setattr(app.main, "provider", MeteredStub())
    body = chat("Kem chống nắng cho da dầu")
    assert body["usage"] == {"model": "stub-model", "input_tokens": 500, "output_tokens": 42}
    # Câu bị luật phạm vi chặn: không gọi LLM.
    assert chat("1 + 1 bằng mấy")["usage"] is None
