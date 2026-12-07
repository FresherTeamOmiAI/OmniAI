package com.omniai.channel.tiktok;

import com.omniai.channel.tiktok.TiktokModels.WebhookEnvelope;
import com.omniai.inbox.InboxHandler;
import org.springframework.stereotype.Component;

/**
 * Xử lý webhook TikTok lấy từ inbox (T-29.4) bằng {@link TiktokWebhookProcessor#handle}. Lỗi ném ra để inbox thử lại;
 * gửi câu trả lời lỗi sau khi Brain đã trả lời thì {@link TiktokWebhookProcessor} tự thử lại riêng (T-25.4), không
 * ném ra đây. Gọi lại cùng tin: khoá {@code tiktok:answered} và {@code MessageRouter} chặn trả lời 2 lần.
 */
@Component
public class TiktokInboxHandler implements InboxHandler {

    private final TiktokWebhookProcessor processor;

    public TiktokInboxHandler(TiktokWebhookProcessor processor) {
        this.processor = processor;
    }

    @Override
    public String channel() {
        return "TIKTOK";
    }

    @Override
    public void handle(String payload) {
        WebhookEnvelope envelope;
        try {
            envelope = TiktokModels.JSON.readValue(payload, WebhookEnvelope.class);
        } catch (RuntimeException e) {
            throw new Permanent("Payload TikTok hỏng", e);
        }
        processor.handle(envelope);
    }
}
