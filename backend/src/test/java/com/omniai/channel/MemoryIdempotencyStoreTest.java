package com.omniai.channel;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class MemoryIdempotencyStoreTest {

    private Instant now = Instant.parse("2026-12-15T00:00:00Z");
    private final Clock clock = new Clock() {
        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    };

    @Test
    void claimOnceUntilReleasedOrExpired() {
        MemoryIdempotencyStore store = new MemoryIdempotencyStore(100, clock);

        assertThat(store.claim("a", Duration.ofMinutes(1))).isTrue();
        assertThat(store.claim("a", Duration.ofMinutes(1))).isFalse();
        store.release("a");
        assertThat(store.claim("a", Duration.ofMinutes(1))).isTrue();

        now = now.plusSeconds(61);
        assertThat(store.claim("a", Duration.ofMinutes(1))).isTrue();
    }

    @Test
    void resultIsEmptyWhilePendingThenReturnsCompletedValue() {
        MemoryIdempotencyStore store = new MemoryIdempotencyStore(100, clock);
        store.claim("k", Duration.ofMinutes(1));

        assertThat(store.result("k")).isEmpty();
        store.complete("k", "{\"x\":1}", Duration.ofMinutes(1));
        assertThat(store.result("k")).contains("{\"x\":1}");
        assertThat(store.claim("k", Duration.ofMinutes(1))).isFalse();
    }

    @Test
    void oldestKeyIsEvictedPastCapacity() {
        MemoryIdempotencyStore store = new MemoryIdempotencyStore(2, clock);
        store.claim("1", Duration.ofMinutes(1));
        store.claim("2", Duration.ofMinutes(1));
        store.claim("3", Duration.ofMinutes(1));

        assertThat(store.claim("1", Duration.ofMinutes(1))).isTrue();
        assertThat(store.claim("3", Duration.ofMinutes(1))).isFalse();
    }
}
