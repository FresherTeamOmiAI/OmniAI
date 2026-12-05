package com.omniai.channel;

import com.omniai.common.CanonicalMessage;
import com.omniai.common.ChannelType;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Cửa chặn trước AI Brain (T-24.4): độ dài, tin/phút, tin/ngày, IP khách vãng lai. */
class ChatGuardTest {

    private static final Instant T0 = Instant.parse("2026-12-05T08:00:10Z");

    private static CanonicalMessage msg(ChannelType channel, String user, Long customerId, String text, String ip) {
        return new CanonicalMessage("m-" + System.nanoTime(), channel, user, customerId, channel + ":" + user, text,
                T0, ip == null ? Map.of() : Map.of("clientIp", ip));
    }

    @Test
    void tooLongMessageIsRejectedBeforeCounting() {
        ChatGuard guard = new ChatGuard(new MemoryChatRateLimiter(), 5, 100, 0, 10);
        assertThat(guard.check(msg(ChannelType.WEB, "u", null, "x".repeat(11), null))).isEqualTo(ChatGuard.Verdict.TOO_LONG);
        assertThat(guard.check(msg(ChannelType.WEB, "u", null, "x".repeat(10), null))).isEqualTo(ChatGuard.Verdict.OK);
        assertThat(guard.tooLongReply()).contains("10");
    }

    @Test
    void firstMessageOverTheLimitGetsANoticeThenSilence() {
        ChatGuard guard = new ChatGuard(new MemoryChatRateLimiter(Clock.fixed(T0, ZoneOffset.UTC)), 3, 100, 0, 0);
        for (int i = 0; i < 3; i++) {
            assertThat(guard.check(msg(ChannelType.SHOPEE, "b1", null, "hi", null))).isEqualTo(ChatGuard.Verdict.OK);
        }
        assertThat(guard.check(msg(ChannelType.SHOPEE, "b1", null, "hi", null))).isEqualTo(ChatGuard.Verdict.SLOW_DOWN);
        assertThat(guard.check(msg(ChannelType.SHOPEE, "b1", null, "hi", null))).isEqualTo(ChatGuard.Verdict.DROP);
        // Người gửi khác, kênh khác không bị ảnh hưởng.
        assertThat(guard.check(msg(ChannelType.SHOPEE, "b2", null, "hi", null))).isEqualTo(ChatGuard.Verdict.OK);
        assertThat(guard.check(msg(ChannelType.TIKTOK, "b1", null, "hi", null))).isEqualTo(ChatGuard.Verdict.OK);
    }

    @Test
    void countResetsInTheNextMinute() {
        MutableClock clock = new MutableClock(T0);
        ChatGuard guard = new ChatGuard(new MemoryChatRateLimiter(clock), 1, 100, 0, 0);
        assertThat(guard.check(msg(ChannelType.WEB, "u", 1L, "a", null))).isEqualTo(ChatGuard.Verdict.OK);
        assertThat(guard.check(msg(ChannelType.WEB, "u", 1L, "a", null))).isEqualTo(ChatGuard.Verdict.SLOW_DOWN);
        clock.now = T0.plus(Duration.ofMinutes(1));
        assertThat(guard.check(msg(ChannelType.WEB, "u", 1L, "a", null))).isEqualTo(ChatGuard.Verdict.OK);
    }

    @Test
    void dailyLimitAppliesAcrossMinutes() {
        MutableClock clock = new MutableClock(T0);
        ChatGuard guard = new ChatGuard(new MemoryChatRateLimiter(clock), 100, 2, 0, 0);
        assertThat(guard.check(msg(ChannelType.TIKTOK, "b", null, "a", null))).isEqualTo(ChatGuard.Verdict.OK);
        clock.now = T0.plus(Duration.ofMinutes(5));
        assertThat(guard.check(msg(ChannelType.TIKTOK, "b", null, "a", null))).isEqualTo(ChatGuard.Verdict.OK);
        clock.now = T0.plus(Duration.ofMinutes(10));
        assertThat(guard.check(msg(ChannelType.TIKTOK, "b", null, "a", null))).isEqualTo(ChatGuard.Verdict.SLOW_DOWN);
    }

    @Test
    void anonymousWebVisitorsSwitchingSessionsAreStillLimitedByIp() {
        ChatGuard guard = new ChatGuard(new MemoryChatRateLimiter(Clock.fixed(T0, ZoneOffset.UTC)), 100, 1000, 2, 0);
        assertThat(guard.check(msg(ChannelType.WEB, "s1", null, "a", "1.2.3.4"))).isEqualTo(ChatGuard.Verdict.OK);
        assertThat(guard.check(msg(ChannelType.WEB, "s2", null, "a", "1.2.3.4"))).isEqualTo(ChatGuard.Verdict.OK);
        assertThat(guard.check(msg(ChannelType.WEB, "s3", null, "a", "1.2.3.4"))).isEqualTo(ChatGuard.Verdict.SLOW_DOWN);
        // Khách đã đăng nhập không bị đếm theo IP (nhiều người có thể chung 1 mạng).
        assertThat(guard.check(msg(ChannelType.WEB, "7", 7L, "a", "1.2.3.4"))).isEqualTo(ChatGuard.Verdict.OK);
    }

    @Test
    void disabledGuardNeverBlocks() {
        for (int i = 0; i < 50; i++) {
            assertThat(ChatGuard.DISABLED.check(msg(ChannelType.WEB, "u", null, "x".repeat(5000), "ip")))
                    .isEqualTo(ChatGuard.Verdict.OK);
        }
    }

    private static final class MutableClock extends Clock {
        Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
