package com.omniai.channel.shopee;

import com.omniai.channel.MessageRouter;
import com.omniai.common.BotReply;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Push code 10 của khách → luật Shopee → trả lời qua {@code v2.sellerchat.send_message} (T-21.6). Owner: ChienPX.
 * Gửi lỗi thì ném lỗi để push trả 500, simulator sẽ gửi lại push.
 */
@Component
public class ShopeePushProcessor {

    private static final Logger log = LoggerFactory.getLogger(ShopeePushProcessor.class);

    private final ShopeeChatAdapter adapter = new ShopeeChatAdapter();
    private final MessageRouter router;
    private final ShopeeChatClient chat;
    private final ShopeeOrderConnector orders;
    private final ShopeeReviewConnector reviews;

    @Autowired
    public ShopeePushProcessor(MessageRouter router, ShopeeChatClient chat, ShopeeOrderConnector orders,
                               ShopeeReviewConnector reviews) {
        this.router = router;
        this.chat = chat;
        this.orders = orders;
        this.reviews = reviews;
    }

    /** Test chỉ có chat. */
    public ShopeePushProcessor(MessageRouter router, ShopeeChatClient chat) {
        this(router, chat, null, null);
    }

    /**
     * Câu khách nhận, hoặc null nếu push không phải tin chữ của khách. Push code 3 (đơn đổi trạng thái) thì lưu đơn
     * về hub (T-51.3, TuTM); push vi phạm sản phẩm thì lưu trạng thái duyệt (T-54.3); lỗi thì ném để push trả 500 và
     * simulator gửi lại.
     */
    public String onPush(JsonNode push) {
        if (orders != null && ShopeeOrderConnector.isOrderPush(push)) {
            orders.onOrderPush(push);
            return null;
        }
        if (reviews != null && ShopeeReviewConnector.isViolationPush(push)) {
            reviews.onViolationPush(push);
            return null;
        }
        if (!ShopeeChatAdapter.isBuyerText(push)) {
            log.debug("Shopee: bỏ qua push code {}", push.path("code").asInt());
            return null;
        }
        BotReply reply = router.handle(adapter.toCanonical(push));
        if (reply.isSilent()) {
            // US-35: nhân viên đang lo hội thoại, bot không gửi gì.
            return null;
        }
        long buyerId = push.path("data").path("content").path("from_id").asLong();
        chat.sendText(buyerId, reply.finalText());
        return reply.finalText();
    }
}
