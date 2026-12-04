package com.omniai.channel.shopee;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * Hàng đợi xử lý tin chat Shopee sau khi đã trả 200 cho push (T-21.6). Gọi AI Brain có thể mất tới 10 s, còn Shopee
 * chỉ chờ push khoảng 2 s. Cùng cách làm với {@code TiktokWebhookQueue}: không khai báo executor thành bean để không
 * đè {@code applicationTaskExecutor} mặc định của Spring Boot.
 */
@Component
public class ShopeePushQueue implements DisposableBean {

    static final int CAPACITY = 200;

    private final Executor executor;
    private final ThreadPoolTaskExecutor pool;

    public ShopeePushQueue() {
        pool = new ThreadPoolTaskExecutor();
        pool.setThreadNamePrefix("shopee-push-");
        pool.setCorePoolSize(4);
        pool.setMaxPoolSize(8);
        pool.setQueueCapacity(CAPACITY);
        pool.setWaitForTasksToCompleteOnShutdown(true);
        pool.setAwaitTerminationSeconds(15);
        pool.initialize();
        executor = pool;
    }

    /** Test: chạy bằng executor cho trước (vd. {@code Runnable::run} để chạy ngay trên luồng gọi). */
    ShopeePushQueue(Executor executor) {
        this.executor = executor;
        this.pool = null;
    }

    /**
     * {@code TaskRejectedException} của Spring cũng là {@link RejectedExecutionException}.
     *
     * @return false nếu hàng đợi đầy (controller trả 503 để simulator gửi lại push).
     */
    public boolean offer(Runnable task) {
        try {
            executor.execute(task);
            return true;
        } catch (RejectedExecutionException e) {
            return false;
        }
    }

    @Override
    public void destroy() {
        if (pool != null) {
            pool.shutdown();
        }
    }
}
