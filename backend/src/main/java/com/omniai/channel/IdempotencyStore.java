package com.omniai.channel;

import java.time.Duration;
import java.util.Optional;

/**
 * Chống xử lý trùng sự kiện từ kênh (US-29, T-29.1). Một khoá chỉ được {@link #claim} thành công một lần trong
 * {@code ttl}, kể cả khi chạy nhiều instance backend (bản Redis). Khoá gồm tiền tố theo loại sự kiện, ví dụ
 * {@code tiktok:notification:<tts_notification_id>}, {@code router:TIKTOK:<message_id>}.
 * <p>
 * Bản chính là {@link RedisIdempotencyStore}; {@link MemoryIdempotencyStore} cho test và khi chạy một instance
 * ({@code omniai.idempotency.store=memory}).
 */
public interface IdempotencyStore {

    /** true nếu khoá chưa có (và ghi nhận luôn, giữ trong {@code ttl}); false nếu đã có ai nhận. */
    boolean claim(String key, Duration ttl);

    /** Bỏ khoá để lần gửi lại sau được xử lý (vd. xử lý lỗi, hàng đợi đầy). */
    void release(String key);

    /** Ghi kết quả của khoá đã nhận, để request trùng ở instance khác đọc lại ({@link #result}). */
    void complete(String key, String value, Duration ttl);

    /** Kết quả đã ghi bằng {@link #complete}; rỗng nếu khoá chưa xong hoặc không có. */
    Optional<String> result(String key);
}
