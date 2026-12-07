package com.omniai.common;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** T-29.5: giá trị dùng 1 lần có hạn, Redis trước, bộ nhớ khi Redis lỗi. */
class ExpiringValuesTest {

    private static final Instant T0 = Instant.parse("2026-12-07T08:00:00Z");

    @Test
    void memoryValueIsSingleUseAndExpires() {
        MovingClock clock = new MovingClock();
        ExpiringValues values = new ExpiringValues(null, clock);
        values.put("a", "1", Duration.ofMinutes(1));
        values.put("b", "2", Duration.ofMinutes(1));
        assertThat(values.take("a")).contains("1");
        assertThat(values.take("a")).isEmpty();

        clock.now = T0.plus(Duration.ofMinutes(2));
        assertThat(values.take("b")).isEmpty();
        assertThat(values.take("missing")).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void redisIsUsedWithTtlAndGetDel() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.getAndDelete(ExpiringValues.PREFIX + "k")).thenReturn("v");
        ExpiringValues values = new ExpiringValues(redis, new MovingClock());

        values.put("k", "v", Duration.ofMinutes(10));
        verify(ops).set(ExpiringValues.PREFIX + "k", "v", Duration.ofMinutes(10));
        // Instance khác (bộ nhớ trống) vẫn lấy được từ Redis
        assertThat(new ExpiringValues(redis, new MovingClock()).take("k")).contains("v");
    }

    @Test
    @SuppressWarnings("unchecked")
    void redisDownFallsBackToMemory() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        doThrow(new IllegalStateException("redis down")).when(ops).set(anyString(), anyString(), any(Duration.class));
        when(ops.getAndDelete(anyString())).thenThrow(new IllegalStateException("redis down"));
        ExpiringValues values = new ExpiringValues(redis, new MovingClock());

        values.put("k", "v", Duration.ofMinutes(10));
        assertThat(values.take("k")).contains("v");
        assertThat(values.take("k")).isEmpty();
    }

    private static final class MovingClock extends Clock {
        Instant now = T0;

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
