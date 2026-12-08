package com.omniai.common;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Bộ nhớ đệm có hạn dùng cho dữ liệu đọc nhiều, đổi ít (T-58.1). DB ở xa (Supabase ~170 ms mỗi câu SQL) thì 1 lần tra
 * thẻ sản phẩm / giá theo SKU / khuyến mãi tốn 1–2 s; nhớ ngắn hạn và xoá khi dữ liệu đổi (sự kiện sau commit) giữ được
 * số đúng trên 1 instance. TTL 0 hoặc âm = không nhớ gì.
 */
public final class TtlCache<K, V> {

    private record Entry<V>(V value, long expiresAtNanos) {
    }

    private final ConcurrentHashMap<K, Entry<V>> entries = new ConcurrentHashMap<>();
    private final long ttlNanos;
    private final LongSupplier nanoClock;

    public TtlCache(Duration ttl) {
        this(ttl, System::nanoTime);
    }

    TtlCache(Duration ttl, LongSupplier nanoClock) {
        this.ttlNanos = ttl == null ? 0 : ttl.toNanos();
        this.nanoClock = nanoClock;
    }

    public Optional<V> get(K key) {
        Entry<V> entry = entries.get(key);
        if (entry == null) {
            return Optional.empty();
        }
        if (nanoClock.getAsLong() - entry.expiresAtNanos() >= 0) {
            entries.remove(key, entry);
            return Optional.empty();
        }
        return Optional.of(entry.value());
    }

    public void put(K key, V value) {
        if (ttlNanos > 0 && value != null) {
            entries.put(key, new Entry<>(value, nanoClock.getAsLong() + ttlNanos));
        }
    }

    public void remove(K key) {
        entries.remove(key);
    }

    public void clear() {
        entries.clear();
    }

    public int size() {
        return entries.size();
    }
}
