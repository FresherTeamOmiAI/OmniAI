package com.omniai.sync;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Mỗi lượt (cùng nhịp {@code omniai.sync.poll-interval-ms} với đồng bộ sản phẩm): xếp lệnh tắt cho khuyến mãi vừa
 * hết hạn, rồi gửi các dòng promotion_channel_sync đến hạn (T-52.1).
 */
@Component
public class PromotionSyncWorker {

    private static final Logger log = LoggerFactory.getLogger(PromotionSyncWorker.class);

    private final PromotionSyncService service;
    private final SyncProperties props;

    public PromotionSyncWorker(PromotionSyncService service, SyncProperties props) {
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
            log.error("Lượt đồng bộ khuyến mãi lỗi: {}", e.toString());
        }
    }

    /** 1 lượt: quét hết hạn, nhận dòng đến hạn và gửi. Trả số dòng đã gửi. */
    public int runOnce() {
        service.sweepExpired();
        List<Long> due = service.claimDue();
        due.forEach(service::deliver);
        return due.size();
    }
}
