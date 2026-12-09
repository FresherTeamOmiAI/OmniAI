package com.omniai.sync;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

/** Quét hàng đợi product_channel_sync mỗi {@code omniai.sync.poll-interval-ms} và gửi các dòng đến hạn. */
@Component
public class ProductSyncWorker {

    private static final Logger log = LoggerFactory.getLogger(ProductSyncWorker.class);

    private final ProductSyncService service;
    private final SyncProperties props;

    public ProductSyncWorker(ProductSyncService service, SyncProperties props) {
        this.service = service;
        this.props = props;
    }

    @Scheduled(fixedDelayString = "${omniai.sync.poll-interval-ms:1000}",
            initialDelayString = "${omniai.sync.initial-delay-ms:5000}")
    public void tick() {
        if (!props.enabled()) {
            return;
        }
        try {
            runOnce();
        } catch (RuntimeException e) {
            // DB tạm lỗi: lượt sau quét lại, không để scheduler dừng.
            log.error("Lượt đồng bộ sản phẩm lỗi: {}", e.toString());
        }
    }

    /**
     * 1 lượt: nhận các dòng đến hạn rồi gửi, tối đa {@code omniai.sync.concurrency} dòng cùng lúc (T-58.1). Trả về khi
     * mọi dòng của lượt đã xử lý xong. Mỗi dòng có transaction riêng; 1 dòng lỗi không làm dừng các dòng khác.
     */
    public int runOnce() {
        List<ProductSyncRepository.Claimed> due = service.claimDue();
        if (props.concurrency() <= 1 || due.size() <= 1) {
            due.forEach(this::deliverQuietly);
            return due.size();
        }
        Semaphore permits = new Semaphore(props.concurrency());
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (ProductSyncRepository.Claimed claimed : due) {
                pool.submit(() -> {
                    permits.acquireUninterruptibly();
                    try {
                        deliverQuietly(claimed);
                    } finally {
                        permits.release();
                    }
                });
            }
        }
        return due.size();
    }

    private void deliverQuietly(ProductSyncRepository.Claimed claimed) {
        try {
            service.deliver(claimed);
        } catch (RuntimeException e) {
            // Dòng giữ lease: hết lease thì lượt sau nhận lại (giống trước đây khi lỗi làm dừng cả lượt).
            log.error("Gửi đồng bộ {} {} {} lỗi: {}", claimed.getProductId(), claimed.getChannelCode(),
                    claimed.getAspect(), e.toString());
        }
    }
}
