package com.omniai.sim.tiktok.common;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** T-45.3 B-03: ID không lặp lại giữa các lần khởi động simulator, vẫn 19 chữ số như ID TikTok. */
class IdsTest {

    @Test
    void idsAre19DigitsAndIncreasing() {
        long a = Long.parseLong(Ids.next());
        long b = Long.parseLong(Ids.next());
        assertThat(Ids.next()).hasSize(19);
        assertThat(b).isGreaterThan(a);
    }

    @Test
    void laterStartBeginsAboveEarlierRunsIds() {
        long now = System.currentTimeMillis();
        long startNow = Ids.startFor(now);
        // Lần chạy trước (1 giờ trước) phát 1 triệu ID vẫn không chạm mốc lần này.
        assertThat(Ids.startFor(now - 3_600_000) + 1_000_000).isLessThan(startNow);
        assertThat(Long.toString(Ids.startFor(4_102_444_800_000L))).hasSize(19); // năm 2100 vẫn 19 chữ số
    }
}
