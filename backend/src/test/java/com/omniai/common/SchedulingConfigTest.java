package com.omniai.common;

import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T-58.1: 1 job fixedDelay chạy lâu (vd. đọc đánh giá trên DB ở xa) không được chặn job khác (worker inbox). Trước đây
 * SimpleAsyncTaskScheduler chạy mọi job fixedDelay trên 1 luồng.
 */
class SchedulingConfigTest {

    @Test
    void longFixedDelayJobDoesNotBlockAnotherJob() throws InterruptedException {
        ThreadPoolTaskScheduler scheduler = new SchedulingConfig().taskScheduler(8);
        scheduler.initialize();
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch otherRan = new CountDownLatch(3);
        try {
            scheduler.scheduleWithFixedDelay(() -> {
                try {
                    release.await(5, TimeUnit.SECONDS); // job "đọc đánh giá" chạy lâu
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }, Duration.ofMillis(10));
            scheduler.scheduleWithFixedDelay(otherRan::countDown, Duration.ofMillis(10)); // job "inbox"

            assertThat(otherRan.await(2, TimeUnit.SECONDS)).isTrue();
        } finally {
            release.countDown();
            scheduler.shutdown();
        }
    }
}
