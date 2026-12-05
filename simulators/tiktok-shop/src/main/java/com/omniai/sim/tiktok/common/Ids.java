package com.omniai.sim.tiktok.common;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Sinh ID dạng số 19 chữ số như ID thật của TikTok (conversation, message, notification...).
 *
 * <p>Mốc bắt đầu lấy theo giờ khởi động (ms × 1000, cộng tiền tố 7·10^18) để ID không lặp lại giữa các lần chạy
 * simulator: hub nhớ ID webhook / tin 24 h trong Redis (US-29) và nhớ hội thoại theo ID, nên nếu đếm lại từ một hằng
 * số thì sau khi khởi động lại, webhook mới bị coi là trùng (bot im) và buyer mới bị gộp vào hội thoại cũ
 * (T-45.3 B-03). Mỗi ms chạy cho 1000 ID trước khi chạm mốc của lần chạy sau, thừa cho simulator.
 */
public final class Ids {

    static final long PREFIX = 7_000_000_000_000_000_000L;

    private static final AtomicLong NEXT = new AtomicLong(startFor(System.currentTimeMillis()));

    private Ids() {
    }

    static long startFor(long epochMillis) {
        return PREFIX + epochMillis * 1000;
    }

    public static String next() {
        return Long.toString(NEXT.incrementAndGet());
    }
}
