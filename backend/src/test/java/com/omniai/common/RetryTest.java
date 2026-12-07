package com.omniai.common;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** T-57.2: helper thử lại dùng chung cho Shopee, TikTok. */
class RetryTest {

    static class Temporary extends RuntimeException {
        Temporary(String m) {
            super(m);
        }
    }

    private final List<Duration> slept = new ArrayList<>();
    private final List<Integer> retried = new ArrayList<>();

    private <T> T call(int max, java.util.function.Supplier<T> action) {
        return Retry.call(max, e -> e instanceof Temporary, Retry.linear(Duration.ofSeconds(1)),
                (attempt, e) -> retried.add(attempt), action, slept::add);
    }

    @Test
    void retriesTemporaryErrorsWithLinearBackoffThenSucceeds() {
        AtomicInteger calls = new AtomicInteger();
        String result = call(3, () -> {
            if (calls.incrementAndGet() < 3) {
                throw new Temporary("lần " + calls.get());
            }
            return "ok";
        });
        assertThat(result).isEqualTo("ok");
        assertThat(calls.get()).isEqualTo(3);
        assertThat(slept).containsExactly(Duration.ofSeconds(1), Duration.ofSeconds(2));
        assertThat(retried).containsExactly(1, 2);
    }

    @Test
    void givesUpAfterMaxAttemptsWithLastError() {
        AtomicInteger calls = new AtomicInteger();
        assertThatThrownBy(() -> call(3, () -> {
            throw new Temporary("lần " + calls.incrementAndGet());
        })).isInstanceOf(Temporary.class).hasMessage("lần 3");
        assertThat(slept).hasSize(2);
    }

    @Test
    void nonRetryableErrorIsThrownAtOnce() {
        AtomicInteger calls = new AtomicInteger();
        assertThatThrownBy(() -> call(5, () -> {
            calls.incrementAndGet();
            throw new IllegalStateException("sai tham số");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(calls.get()).isEqualTo(1);
        assertThat(slept).isEmpty();
    }

    @Test
    void oneAttemptMeansNoRetry() {
        assertThatThrownBy(() -> call(1, () -> {
            throw new Temporary("x");
        })).isInstanceOf(Temporary.class);
        assertThat(slept).isEmpty();
    }

    @Test
    void interruptedWhileWaitingStopsAndKeepsFlag() {
        AtomicInteger calls = new AtomicInteger();
        try {
            assertThatThrownBy(() -> Retry.call(5, e -> true, Retry.linear(Duration.ofSeconds(1)), (a, e) -> { },
                    () -> {
                        calls.incrementAndGet();
                        throw new Temporary("mạng");
                    },
                    d -> {
                        throw new InterruptedException();
                    })).isInstanceOf(Temporary.class);
            assertThat(calls.get()).isEqualTo(1);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted(); // dọn cờ cho test khác
        }
    }

    @Test
    void backoffShapes() {
        assertThat(Retry.linear(Duration.ofMillis(200)).apply(3)).isEqualTo(Duration.ofMillis(600));
        assertThat(Retry.exponential(Duration.ofSeconds(2)).apply(1)).isEqualTo(Duration.ofSeconds(2));
        assertThat(Retry.exponential(Duration.ofSeconds(2)).apply(3)).isEqualTo(Duration.ofSeconds(8));
    }
}
