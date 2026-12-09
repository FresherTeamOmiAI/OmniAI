package com.omniai.inbox;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Cấu hình inbox (T-29.4), {@code omniai.inbox.*}.
 *
 * @param enabled        bật worker chạy nền (tắt trong test, test gọi {@link InboxWorker#drain()})
 * @param pollIntervalMs chu kỳ quét dòng đến hạn
 * @param lease          giữ chỗ 1 dòng PROCESSING; quá hạn (app chết giữa chừng) thì worker nhận lại
 * @param maxAttempts    số lần xử lý tối đa trước khi DEAD
 * @param retryBackoff   chờ trước lần thử lại đầu, các lần sau gấp đôi
 * @param concurrency    số event xử lý song song trên 1 instance (mỗi event có thể chờ AI Brain vài giây)
 * @param doneRetention  giữ dòng DONE bao lâu (chống trùng khi sàn gửi lại) trước khi job dọn xoá
 * @param deadRetention  giữ dòng DEAD bao lâu để admin xem / thử lại
 */
@ConfigurationProperties("omniai.inbox")
public record InboxProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("250") long pollIntervalMs,
        @DefaultValue("2m") Duration lease,
        @DefaultValue("5") int maxAttempts,
        @DefaultValue("2s") Duration retryBackoff,
        @DefaultValue("8") int concurrency,
        @DefaultValue("7d") Duration doneRetention,
        @DefaultValue("30d") Duration deadRetention) {
}
