package com.omniai.channel;

import com.omniai.brain.BrainClient;
import com.omniai.brain.BrainResponse;
import com.omniai.channel.simulator.SimulatorAdapter;
import com.omniai.channel.simulator.SimulatorRequest;
import com.omniai.common.BotReply;
import com.omniai.common.CanonicalMessage;
import com.omniai.common.ChannelType;
import com.omniai.conversation.ConversationRecorder;
import com.omniai.policy.PolicyEngine;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** T-24.3 (khoá chống trùng gắn người gửi) và T-24.4 (rate limit, độ dài) ở MessageRouter. */
class MessageRouterGuardTest {

    private final AtomicInteger brainCalls = new AtomicInteger();
    private final BrainClient brain = (message, history) -> new BrainResponse(
            "Câu trả lời cho " + message.channelUserId() + " số " + brainCalls.incrementAndGet(), "test", List.of(), false);
    private final PolicyEngine policy = new PolicyEngine("../shared/policies");

    private static CanonicalMessage msg(ChannelType channel, String user, String messageId, String text) {
        return new SimulatorAdapter(channel).toCanonical(new SimulatorRequest(messageId, user, text));
    }

    @Test
    void sameMessageIdFromAnotherSenderDoesNotGetTheCachedReply() {
        MessageRouter router = new MessageRouter(brain, policy, ConversationRecorder.NOOP);

        BotReply victim = router.handle(msg(ChannelType.SHOPEE, "nguoi-mua-a", "1001", "đơn của tôi đâu"));
        BotReply attacker = router.handle(msg(ChannelType.SHOPEE, "ke-la", "1001", "đơn của tôi đâu"));

        assertThat(attacker.finalText()).isNotEqualTo(victim.finalText()).contains("ke-la");
        assertThat(brainCalls.get()).isEqualTo(2);
        // Đúng người gửi gửi lại (sàn retry) thì vẫn nhận câu đã nhớ, không gọi Brain lần nữa.
        assertThat(router.handle(msg(ChannelType.SHOPEE, "nguoi-mua-a", "1001", "đơn của tôi đâu"))).isEqualTo(victim);
        assertThat(brainCalls.get()).isEqualTo(2);
    }

    @Test
    void floodFromOneSenderStopsReachingTheBrain() {
        ChatGuard guard = new ChatGuard(new MemoryChatRateLimiter(), 2, 100, 0, 0);
        MessageRouter router = new MessageRouter(brain, policy, ConversationRecorder.NOOP, guard);

        router.handle(msg(ChannelType.TIKTOK, "spam", "s1", "a"));
        router.handle(msg(ChannelType.TIKTOK, "spam", "s2", "a"));
        BotReply notice = router.handle(msg(ChannelType.TIKTOK, "spam", "s3", "a"));
        BotReply dropped = router.handle(msg(ChannelType.TIKTOK, "spam", "s4", "a"));

        assertThat(brainCalls.get()).isEqualTo(2);
        assertThat(notice.finalText()).isEqualTo(ChatGuard.SLOW_DOWN_REPLY);
        assertThat(dropped.isSilent()).isTrue();
        // Người khác vẫn được trả lời bình thường.
        assertThat(router.handle(msg(ChannelType.TIKTOK, "khach-that", "k1", "a")).finalText()).contains("khach-that");
    }

    @Test
    void duplicatesOfAnAnsweredMessageDoNotCountTowardTheLimit() {
        ChatGuard guard = new ChatGuard(new MemoryChatRateLimiter(), 1, 100, 0, 0);
        MessageRouter router = new MessageRouter(brain, policy, ConversationRecorder.NOOP, guard);

        BotReply first = router.handle(msg(ChannelType.SHOPEE, "b", "d1", "a"));
        assertThat(router.handle(msg(ChannelType.SHOPEE, "b", "d1", "a"))).isEqualTo(first);
        assertThat(router.handle(msg(ChannelType.SHOPEE, "b", "d1", "a"))).isEqualTo(first);
    }

    @Test
    void tooLongMessageGetsAFixedReplyWithoutCallingTheBrain() {
        ChatGuard guard = new ChatGuard(null, 0, 0, 0, 20);
        MessageRouter router = new MessageRouter(brain, policy, ConversationRecorder.NOOP, guard);

        BotReply reply = router.handle(msg(ChannelType.WEB, "u", "long-1", "x".repeat(21)));

        assertThat(brainCalls.get()).isZero();
        assertThat(reply.finalText()).contains("20 ký tự");
    }

    @Test
    void unavailableBrainStillHandsOff() {
        MessageRouter router = new MessageRouter((m, h) -> BrainResponse.unavailable(), policy, ConversationRecorder.NOOP,
                ChatGuard.DISABLED);
        assertThat(router.handle(msg(ChannelType.WEB, "u", "x1", "hi")).handoff()).isTrue();
    }
}
