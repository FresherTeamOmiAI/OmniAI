package com.omniai.channel.shopee;

import com.omniai.inbox.InboxHandler;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Xử lý tin chữ Shopee lấy từ inbox (T-29.4): gọi Brain rồi {@code send_message} qua {@link ShopeePushProcessor}.
 * {@code send_message} đã tự thử lại lỗi tạm 3 lần; còn lỗi thì inbox thử lại cả event sau. Sàn từ chối vĩnh viễn
 * (sai tham số, không có quyền) thì DEAD ngay. Gọi lại sau khi Brain đã trả lời: {@code MessageRouter} trả câu đã lưu
 * theo mã tin, không gọi Brain lần 2.
 */
@Component
public class ShopeeInboxHandler implements InboxHandler {

    private final ShopeePushProcessor processor;
    private final JsonMapper json = JsonMapper.builder().build();

    public ShopeeInboxHandler(ShopeePushProcessor processor) {
        this.processor = processor;
    }

    @Override
    public String channel() {
        return "SHOPEE";
    }

    @Override
    public void handle(String payload) {
        JsonNode push;
        try {
            push = json.readTree(payload);
        } catch (RuntimeException e) {
            throw new Permanent("Payload Shopee hỏng", e);
        }
        try {
            processor.onPush(push);
        } catch (ShopeeApiClient.ShopeeApiException e) {
            if (!e.retryable()) {
                throw new Permanent("Shopee từ chối: " + e.error(), e);
            }
            throw e;
        }
    }
}
