"""Hợp đồng API giữa backend (Java) và AI Brain. Khớp với BrainRequest/BrainResponse bên Java."""

from pydantic import BaseModel, Field


class HistoryTurn(BaseModel):
    role: str
    content: str


class ChatRequest(BaseModel):
    message_id: str
    channel: str = Field(description="WEB | SHOPEE | TIKTOK")
    channel_owned: bool = Field(description="True nếu là kênh shop sở hữu (được so sánh kênh, gửi link)")
    user_id: str
    customer_id: int | None = None
    text: str
    # Các lượt trước của đúng cuộc chat này, cũ đến mới, không gồm câu hiện tại.
    history: list[HistoryTurn] = Field(default_factory=list)


class SuggestedProduct(BaseModel):
    """Một thẻ sản phẩm trong câu trả lời (dòng "1. Hãng — Tên — giá"). Backend tra theo sku để gắn id, ảnh (T-43.3)."""

    sku: str
    brand: str
    name: str
    price: int = Field(description="Giá của kênh hiện tại, VND")
    category: str


class Usage(BaseModel):
    """Token của lượt gọi LLM trong 1 câu trả lời (US-42, T-42.1). Backend tính chi phí theo bảng giá của model."""

    model: str
    input_tokens: int = 0
    # Gồm cả token suy nghĩ (Gemini tính tiền như token ra).
    output_tokens: int = 0


class ChatResponse(BaseModel):
    reply: str
    provider: str
    # None khi câu trả lời không gọi LLM (luật, tool tất định, hồ sơ da...).
    usage: Usage | None = None
    warnings: list[str] = []
    handoff: bool = False
    # Sản phẩm có dòng thẻ trong reply, đúng thứ tự xuất hiện. Kênh nào cũng trả; backend chỉ gửi xuống widget WEB.
    products: list[SuggestedProduct] = []
