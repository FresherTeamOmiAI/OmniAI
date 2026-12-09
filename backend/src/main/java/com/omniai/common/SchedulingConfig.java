package com.omniai.common;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * Mỗi job {@code @Scheduled(fixedDelay)} có luồng riêng (T-58.1, decisions #97).
 *
 * <p>Bật virtual thread (T-57.4) thì Spring Boot dùng {@code SimpleAsyncTaskScheduler}: job fixedDelay chạy tuần tự trên
 * <b>1 luồng lập lịch</b>. Trên DB ở xa (Supabase, ~170 ms mỗi câu SQL) job đọc đánh giá (5 phút/lần, mỗi sản phẩm vài
 * câu SQL + gọi sàn) chạy nhiều phút và chặn mọi job khác, kể cả worker inbox: tin chat Shopee / TikTok nằm chờ trong
 * {@code inbound_event} tới khi job đánh giá xong. Pool này cho các job chạy song song; mỗi job vẫn không chồng lượt
 * với chính nó (fixedDelay tính từ lúc lượt trước xong). Cron (dọn dẹp, nhắc mua lại) cũng chạy trên pool này.
 */
@Configuration
public class SchedulingConfig {

    /** Có 5 job fixedDelay (inbox, đồng bộ sản phẩm, đồng bộ khuyến mãi, đánh giá, gửi lại) + 3 cron: 8 luồng là đủ. */
    @Bean(name = "taskScheduler", destroyMethod = "shutdown")
    public ThreadPoolTaskScheduler taskScheduler(@Value("${omniai.scheduling.pool-size:8}") int poolSize) {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(Math.max(1, poolSize));
        scheduler.setThreadNamePrefix("omni-sched-");
        scheduler.setRemoveOnCancelPolicy(true);
        return scheduler;
    }
}
