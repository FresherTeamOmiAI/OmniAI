package com.omniai.channel;

import java.time.Duration;

/**
 * Đếm số tin trong một cửa sổ cố định (T-24.4, decisions #84). {@code hit} cộng 1 rồi trả số tin của khoá đó trong
 * cửa sổ hiện tại (cửa sổ = thời điểm chia nguyên cho độ dài cửa sổ, ví dụ phút 09:15).
 */
public interface ChatRateLimiter {

    long hit(String key, Duration window);
}
