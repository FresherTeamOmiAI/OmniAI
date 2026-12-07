package com.omniai.inbox;

/** Xử lý event của 1 kênh lấy từ inbox. Mỗi kênh 1 bean. */
public interface InboxHandler {

    /** Mã kênh, trùng {@code inbound_event.channel_code}. */
    String channel();

    /**
     * Xử lý payload. Ném lỗi thì worker thử lại sau (backoff), ném {@link Permanent} thì chuyển DEAD ngay. Có thể
     * được gọi lại với cùng payload (lease hết hạn khi app tắt giữa chừng), nên phía sau phải chịu được gọi trùng
     * (chống trùng theo mã tin ở {@code MessageRouter}, {@code tiktok:answered}).
     */
    void handle(String payload);

    /** Lỗi gọi lại cũng không hết (payload hỏng, sàn từ chối vĩnh viễn): DEAD ngay, không thử lại. */
    class Permanent extends RuntimeException {
        public Permanent(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
