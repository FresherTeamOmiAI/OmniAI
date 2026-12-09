package com.omniai.channel.tiktok;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Khoá refresh token theo shop: mỗi lúc chỉ 1 nơi refresh, vì refresh làm token cũ mất hiệu lực.
 * Bản chạy thật là {@link PgTiktokRefreshLock} (khoá cả nhiều instance, T-29.5); {@link #inMemory()} cho unit test.
 */
interface TiktokRefreshLock {

    /** Chạy body khi đang giữ khoá của shop. */
    <T> T run(String shopId, Supplier<T> body);

    /** Khoá trong 1 JVM. */
    static TiktokRefreshLock inMemory() {
        Map<String, ReentrantLock> locks = new ConcurrentHashMap<>();
        return new TiktokRefreshLock() {
            @Override
            public <T> T run(String shopId, Supplier<T> body) {
                ReentrantLock lock = locks.computeIfAbsent(shopId, k -> new ReentrantLock());
                lock.lock();
                try {
                    return body.get();
                } finally {
                    lock.unlock();
                }
            }
        };
    }
}
