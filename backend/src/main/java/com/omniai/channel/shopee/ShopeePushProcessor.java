package com.omniai.channel.shopee;

import com.omniai.common.Retry;
import com.omniai.channel.MessageRouter;
import com.omniai.common.BotReply;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.Duration;

/**
 * Push code 10 của khách → luật Shopee → trả lời qua {@code v2.sellerchat.send_message} (T-21.6). Owner: ChienPX.
 * Tin chat chạy nền sau khi push đã được trả 200 nên Shopee không gửi lại: {@code send_message} lỗi tạm thời (mạng,
 * 5xx) thì tự thử lại {@value #SEND_ATTEMPTS} lần, cách 1 s, 2 s; vẫn lỗi thì ném ra để controller ghi log.
 */
@Component
public class ShopeePushProcessor {

    private static final Logger log = LoggerFactory.getLogger(ShopeePushProcessor.class);
    static final int SEND_ATTEMPTS = 3;

    private final ShopeeChatAdapter adapter = new ShopeeChatAdapter();
    private final MessageRouter router;
    private final ShopeeChatClient chat;
    private final ShopeeOrderConnector orders;
    private final ShopeeReviewConnector reviews;
    private final Duration retryBackoff;

    @Autowired
    public ShopeePushProcessor(MessageRouter router, ShopeeChatClient chat, ShopeeOrderConnector orders,
                               ShopeeReviewConnector reviews) {
        this(router, chat, orders, reviews, Duration.ofSeconds(1));
    }

    /** Test chỉ có chat, thử lại send_message không chờ. */
    public ShopeePushProcessor(MessageRouter router, ShopeeChatClient chat) {
        this(router, chat, null, null, Duration.ZERO);
    }

    private ShopeePushProcessor(MessageRouter router, ShopeeChatClient chat, ShopeeOrderConnector orders,
                                ShopeeReviewConnector reviews, Duration retryBackoff) {
        this.router = router;
        this.chat = chat;
        this.orders = orders;
        this.reviews = reviews;
        this.retryBackoff = retryBackoff;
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
        send(buyerId, reply.finalText());
        if (reply.orderId() != null && !reply.orderId().isBlank()) {
            // T-59.4: thẻ đơn sau câu tóm tắt. Lỗi chỉ ghi log, câu chữ đã có mã đơn.
            try {
                chat.sendOrder(buyerId, reply.orderId());
            } catch (RuntimeException e) {
                log.warn("Shopee: không gửi được thẻ đơn {}: {}", reply.orderId(), e.getMessage());
            }
        }
        return reply.finalText();
    }

    private void send(long buyerId, String text) {
        Retry.run(SEND_ATTEMPTS, e -> e instanceof ShopeeApiClient.ShopeeApiException s && s.retryable(),
                Retry.linear(retryBackoff),
                (attempt, e) -> log.warn("Shopee: send_message lần {} lỗi ({}), thử lại", attempt,
                        ((ShopeeApiClient.ShopeeApiException) e).error()),
                () -> chat.sendText(buyerId, text));
    }
}
