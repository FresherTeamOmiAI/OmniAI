package com.omniai.common;

import java.time.Duration;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Thử lại 1 lời gọi ra ngoài (sàn, simulator) khi lỗi tạm thời (T-57.2). Trước đây mỗi kênh tự viết vòng lặp, cách
 * chờ và cách xử lý khi bị ngắt; giờ dùng chung, còn "lỗi nào là tạm thời" vẫn do từng kênh quyết.
 * <p>
 * Lần {@code n} lỗi (đếm từ 1) và {@code retryable} đúng, còn lượt thì chờ {@code delay(n)} rồi gọi lại. Hết lượt hoặc
 * lỗi không thử lại được thì ném nguyên lỗi cuối. Bị ngắt (app tắt) trong lúc chờ thì dừng, giữ cờ ngắt, ném lỗi cuối.
 */
public final class Retry {

    /** Cách chờ giữa 2 lần; tách ra để test không phải ngủ thật. */
    @FunctionalInterface
    public interface Sleeper {
        void sleep(Duration duration) throws InterruptedException;
    }

    /** Gọi trước mỗi lần thử lại (để log): lần vừa lỗi, lỗi đó. */
    @FunctionalInterface
    public interface Listener {
        void beforeRetry(int failedAttempt, RuntimeException error);
    }

    private static final Sleeper THREAD_SLEEP = d -> Thread.sleep(d.toMillis());

    private Retry() {
    }

    /** Chờ tăng tuyến tính: base, 2·base, 3·base... (Shopee send_message, TikTok rate limit). */
    public static IntFunction<Duration> linear(Duration base) {
        return attempt -> base.multipliedBy(attempt);
    }

    /** Chờ gấp đôi: base, 2·base, 4·base... (TikTok gửi lại câu trả lời). */
    public static IntFunction<Duration> exponential(Duration base) {
        return attempt -> base.multipliedBy(1L << (attempt - 1));
    }

    public static <T> T call(int maxAttempts, Predicate<RuntimeException> retryable, IntFunction<Duration> delay,
                             Listener listener, Supplier<T> action) {
        return call(maxAttempts, retryable, delay, listener, action, THREAD_SLEEP);
    }

    public static void run(int maxAttempts, Predicate<RuntimeException> retryable, IntFunction<Duration> delay,
                           Listener listener, Runnable action) {
        call(maxAttempts, retryable, delay, listener, () -> {
            action.run();
            return null;
        });
    }

    static <T> T call(int maxAttempts, Predicate<RuntimeException> retryable, IntFunction<Duration> delay,
                      Listener listener, Supplier<T> action, Sleeper sleeper) {
        for (int attempt = 1; ; attempt++) {
            try {
                return action.get();
            } catch (RuntimeException e) {
                if (attempt >= maxAttempts || !retryable.test(e)) {
                    throw e;
                }
                listener.beforeRetry(attempt, e);
                try {
                    sleeper.sleep(delay.apply(attempt));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }
}
