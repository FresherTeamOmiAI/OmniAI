package com.omniai.common;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.omniai.catalog.ProductCard;
import com.omniai.policy.PolicyViolation;

import java.util.List;

/**
 * Câu trả lời gửi ra kênh.
 *
 * @param rawText    câu trả lời gốc của AI Brain (trước policy)
 * @param finalText  câu trả lời sau khi qua policy của kênh (cái khách thực sự nhận)
 * @param violations các luật đã bị kích hoạt
 * @param blocked    true nếu cả câu bị thay bằng fallback của kênh
 * @param handoff    true nếu cần chuyển nhân viên (vd. AI Brain lỗi)
 * @param products   thẻ sản phẩm (ảnh, SKU, giá các kênh) cho các dòng gợi ý trong câu. Chỉ kênh WEB và chỉ khi
 *                   câu không bị chặn; kênh sàn luôn rỗng (T-43.3)
 * @param orderId    mã đơn hub vừa lên thay khách trên sàn (T-59.4): kênh gửi thêm thẻ đơn sau câu chữ (TikTok
 *                   ORDER_CARD, Shopee {@code message_type=order}). Null khi không có (decisions #111).
 */
public record BotReply(
        String messageId,
        ChannelType channel,
        String rawText,
        String finalText,
        List<PolicyViolation> violations,
        boolean blocked,
        boolean handoff,
        List<ProductCard> products,
        String orderId) {

    @JsonCreator
    public BotReply {
        products = products == null ? List.of() : List.copyOf(products);
    }

    public BotReply(String messageId, ChannelType channel, String rawText, String finalText,
                    List<PolicyViolation> violations, boolean blocked, boolean handoff, List<ProductCard> products) {
        this(messageId, channel, rawText, finalText, violations, blocked, handoff, products, null);
    }

    public BotReply(String messageId, ChannelType channel, String rawText, String finalText,
                    List<PolicyViolation> violations, boolean blocked, boolean handoff) {
        this(messageId, channel, rawText, finalText, violations, blocked, handoff, List.of());
    }

    /**
     * Bot không trả lời vì nhân viên đang lo hội thoại (US-35): {@code finalText} rỗng, {@code handoff = true}.
     * Kênh sàn không gửi gì; widget WEB bỏ qua câu rỗng.
     */
    public static BotReply silent(String messageId, ChannelType channel) {
        return new BotReply(messageId, channel, "", "", List.of(), false, true);
    }

    /** true khi không có gì để gửi cho khách. */
    @JsonIgnore
    public boolean isSilent() {
        return finalText == null || finalText.isBlank();
    }
}
