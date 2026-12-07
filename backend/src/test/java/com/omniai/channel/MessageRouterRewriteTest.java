package com.omniai.channel;

import com.omniai.brain.BrainClient;
import com.omniai.brain.BrainResponse;
import com.omniai.brain.BrainTurn;
import com.omniai.channel.simulator.SimulatorAdapter;
import com.omniai.channel.simulator.SimulatorRequest;
import com.omniai.common.BotReply;
import com.omniai.common.CanonicalMessage;
import com.omniai.common.ChannelType;
import com.omniai.conversation.ConversationRecorder;
import com.omniai.policy.PolicyEngine;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** US-28 (T-28.1, T-28.2): câu vi phạm luật block được sửa thay vì chặn cả câu; brain viết lại tối đa 1 lần. */
class MessageRouterRewriteTest {

    private static final PolicyEngine POLICY = new PolicyEngine("../shared/policies");
    private static final String SHOPEE_FALLBACK = POLICY.policyOf(ChannelType.SHOPEE).fallbackMessage();

    /** Brain giả: trả {@code answer}, viết lại thành {@code rewritten} (rỗng = không viết lại được). */
    private static final class FakeBrain implements BrainClient {
        final String answer;
        final Optional<String> rewritten;
        final AtomicInteger rewrites = new AtomicInteger();
        final List<List<String>> rulesSeen = new ArrayList<>();

        FakeBrain(String answer, String rewritten) {
            this.answer = answer;
            this.rewritten = Optional.ofNullable(rewritten);
        }

        @Override
        public BrainResponse ask(CanonicalMessage message, List<BrainTurn> history) {
            return new BrainResponse(answer, "test", List.of(), false);
        }

        @Override
        public Optional<String> rewrite(CanonicalMessage message, String draft, List<String> rules) {
            rewrites.incrementAndGet();
            rulesSeen.add(rules);
            return rewritten;
        }
    }

    private static BotReply ask(FakeBrain brain, String messageId) {
        MessageRouter router = new MessageRouter(brain, POLICY, ConversationRecorder.NOOP);
        return router.handle(new SimulatorAdapter(ChannelType.SHOPEE)
                .toCanonical(new SimulatorRequest(messageId, "buyer", "kem nào cho da dầu?")));
    }

    @Test
    void onlyTheViolatingSentenceIsDroppedWithoutCallingTheBrainAgain() {
        FakeBrain brain = new FakeBrain(
                "Dạ serum BHA 2% hợp da dầu, dùng buổi tối. Bạn mua trên website của shop sẽ rẻ hơn nhé.", null);

        BotReply reply = ask(brain, "r1");

        assertThat(reply.blocked()).isFalse();
        assertThat(reply.finalText()).isEqualTo("Dạ serum BHA 2% hợp da dầu, dùng buổi tối.");
        assertThat(reply.violations()).extracting("ruleId").contains("no-other-channel");
        assertThat(brain.rewrites.get()).isZero();
    }

    @Test
    void whenNothingUsefulIsLeftTheBrainRewritesOnce() {
        FakeBrain brain = new FakeBrain("Bạn mua trên website nhé!",
                "Dạ bạn đặt ngay trên Shopee của shop, có voucher giảm thêm nhé!");

        BotReply reply = ask(brain, "r2");

        assertThat(reply.blocked()).isFalse();
        assertThat(reply.finalText()).startsWith("Dạ bạn đặt ngay trên Shopee");
        assertThat(brain.rewrites.get()).isEqualTo(1);
        assertThat(brain.rulesSeen.getFirst()).anyMatch(rule -> rule.contains("kênh bán"));
    }

    @Test
    void rewriteThatStillBreaksTheRulesFallsBackOnlyOnce() {
        FakeBrain brain = new FakeBrain("Bạn mua trên website nhé!", "Nhắn Zalo cho shop nhé!");

        BotReply reply = ask(brain, "r3");

        assertThat(reply.blocked()).isTrue();
        assertThat(reply.finalText()).isEqualTo(SHOPEE_FALLBACK);
        assertThat(brain.rewrites.get()).isEqualTo(1);
    }

    @Test
    void brainThatCannotRewriteKeepsTheOldFallback() {
        FakeBrain brain = new FakeBrain("Bạn mua trên website nhé!", null);

        BotReply reply = ask(brain, "r4");

        assertThat(reply.blocked()).isTrue();
        assertThat(reply.finalText()).isEqualTo(SHOPEE_FALLBACK);
    }

    @Test
    void cleanAnswersAreNeverRewritten() {
        FakeBrain brain = new FakeBrain("Dạ serum BHA 2% hợp da dầu ạ.", "không dùng");

        BotReply reply = ask(brain, "r5");

        assertThat(reply.finalText()).isEqualTo("Dạ serum BHA 2% hợp da dầu ạ.");
        assertThat(brain.rewrites.get()).isZero();
    }
}
