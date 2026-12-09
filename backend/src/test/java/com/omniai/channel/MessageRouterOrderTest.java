package com.omniai.channel;

import com.omniai.brain.BrainClient;
import com.omniai.brain.BrainOrderRequest;
import com.omniai.brain.BrainResponse;
import com.omniai.common.BotReply;
import com.omniai.common.CanonicalMessage;
import com.omniai.common.ChannelType;
import com.omniai.conversation.ConversationRecorder;
import com.omniai.conversation.TurnHistory;
import com.omniai.interest.CustomerInterests;
import com.omniai.interest.CustomerProductInterest;
import com.omniai.order.chat.ChatOrderPlacement;
import com.omniai.policy.PolicyEngine;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Khách nhờ lên đơn trong chat sàn (T-59.4) và ghi sản phẩm khách quan tâm (T-59.2). */
class MessageRouterOrderTest {

    private static final String SUMMARY = "Shop đã lên đơn 7000001 cho bạn: CeraVe Foaming Cleanser x1, đơn giá 358.000đ."
            + " Phí vận chuyển 30.000đ. Tổng thanh toán 388.000đ, dự kiến giao 12/12/2026."
            + " Bạn bấm vào thẻ đơn bên dưới để xem chi tiết nhé.";

    private final PolicyEngine policy = new PolicyEngine("../shared/policies");
    private final CustomerInterests interests = mock(CustomerInterests.class);
    private final ChatOrderPlacement placement = mock(ChatOrderPlacement.class);
    private final AtomicInteger brainCalls = new AtomicInteger();

    private MessageRouter router(BrainResponse answer) {
        BrainClient brain = (message, history) -> {
            brainCalls.incrementAndGet();
            return answer;
        };
        return new MessageRouter(brain, policy, ConversationRecorder.NOOP, TurnHistory.NONE, null, null,
                new MemoryIdempotencyStore(), new IdempotencyConfig.IdempotencyProperties("memory", null, null, null),
                null, null, null, interests, placement);
    }

    private static CanonicalMessage message(ChannelType channel, String id, Long customerId) {
        return new CanonicalMessage(id, channel, "lan.nguyen", customerId, channel.name().toLowerCase() + ":c1",
                "tạo đơn mua cho tôi", Instant.now(), Map.of());
    }

    private static BrainResponse ordering() {
        return new BrainResponse("Shop đang lên đơn CeraVe Foaming Cleanser x1 cho bạn, bạn chờ shop xíu nhé.",
                "order", List.of("order:interest"), false, List.of(), null, null,
                new BrainOrderRequest("CERA-CLE-01", 1));
    }

    @Test
    void marketplaceOrderRequestPlacesOrderOnceAndRepliesWithSummaryAndCard() {
        when(placement.place(any(), any())).thenReturn(new ChatOrderPlacement.Placement(SUMMARY, "7000001"));
        MessageRouter router = router(ordering());
        CanonicalMessage message = message(ChannelType.TIKTOK, "o-1", 7L);

        BotReply reply = router.handle(message);
        BotReply again = router.handle(message);

        assertThat(reply.finalText()).isEqualTo(SUMMARY);
        assertThat(reply.blocked()).isFalse();
        assertThat(reply.orderId()).isEqualTo("7000001");
        assertThat(again).isEqualTo(reply);
        verify(placement, times(1)).place(eq(message), eq(new BrainOrderRequest("CERA-CLE-01", 1)));
        assertThat(brainCalls).hasValue(1);
    }

    @Test
    void failedPlacementRepliesWithoutCard() {
        when(placement.place(any(), any())).thenReturn(new ChatOrderPlacement.Placement("Shop chưa lên được đơn.", null));
        BotReply reply = router(ordering()).handle(message(ChannelType.SHOPEE, "o-2", null));
        assertThat(reply.finalText()).isEqualTo("Shop chưa lên được đơn.");
        assertThat(reply.orderId()).isNull();
    }

    @Test
    void placementCrashStillAnswersTheCustomer() {
        when(placement.place(any(), any())).thenThrow(new IllegalStateException("db down"));
        BotReply reply = router(ordering()).handle(message(ChannelType.SHOPEE, "o-3", null));
        assertThat(reply.finalText()).isEqualTo(ChatOrderPlacement.FAILED_REPLY);
        assertThat(reply.orderId()).isNull();
    }

    @Test
    void webNeverPlacesOrders() {
        BotReply reply = router(ordering()).handle(message(ChannelType.WEB, "o-4", 7L));
        verify(placement, never()).place(any(), any());
        assertThat(reply.orderId()).isNull();
    }

    @Test
    void focusSkuIsRecordedOnlyForKnownCustomers() {
        BrainResponse priced = new BrainResponse("CeraVe Foaming Cleanser: giá 384.000đ, còn 12.", "price", List.of(),
                false, List.of(), null, "CERA-CLE-01", null);
        router(priced).handle(message(ChannelType.SHOPEE, "f-1", 7L));
        router(priced).handle(message(ChannelType.SHOPEE, "f-2", null));
        verify(interests, times(1)).record(7L, "CERA-CLE-01", ChannelType.SHOPEE, CustomerProductInterest.Kind.ASKED);
        verify(placement, never()).place(any(), any());
    }
}
