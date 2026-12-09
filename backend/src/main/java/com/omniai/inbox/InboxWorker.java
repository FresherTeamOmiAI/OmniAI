package com.omniai.inbox;

import com.omniai.common.Retry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Worker của inbox (T-29.4). Mỗi {@code poll-interval-ms} nhận tối đa số chỗ còn trống ({@code concurrency}) dòng đến
 * hạn, xử lý mỗi dòng trên 1 virtual thread (chờ AI Brain không giữ thread hệ điều hành). Nhiều instance chạy cùng lúc
 * vẫn đúng: SKIP LOCKED chia dòng, lease hết hạn thì instance khác nhận lại.
 * <ul>
 *   <li>Xong → DONE.</li>
 *   <li>Lỗi, còn lượt → PENDING, hẹn sau {@code retry-backoff · 2^(lượt-1)}.</li>
 *   <li>Lỗi ở lượt cuối, hoặc {@link InboxHandler.Permanent}, hoặc không có handler cho kênh → DEAD.</li>
 * </ul>
 */
@Component
@EnableConfigurationProperties(InboxProperties.class)
public class InboxWorker implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(InboxWorker.class);

    private final InboxStore store;
    private final Map<String, InboxHandler> handlers;
    private final InboxProperties props;
    private final Clock clock;
    private final Semaphore slots;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public InboxWorker(InboxStore store, List<InboxHandler> handlers, InboxProperties props, Clock clock) {
        this.store = store;
        this.handlers = handlers.stream().collect(Collectors.toMap(InboxHandler::channel, Function.identity()));
        this.props = props;
        this.clock = clock;
        this.slots = new Semaphore(Math.max(1, props.concurrency()));
    }

    /** Chạy nền: nhận đủ số chỗ trống rồi xử lý song song, không chờ xong. */
    @Scheduled(fixedDelayString = "${omniai.inbox.poll-interval-ms:250}")
    public void poll() {
        if (!props.enabled()) {
            return;
        }
        int free = slots.availablePermits();
        if (free == 0) {
            return;
        }
        List<InboxStore.Claimed> claimed;
        try {
            claimed = claim(free);
        } catch (RuntimeException e) {
            log.warn("Inbox: không đọc được hàng đợi: {}", e.toString());
            return;
        }
        for (InboxStore.Claimed c : claimed) {
            slots.acquireUninterruptibly();
            executor.execute(() -> {
                try {
                    process(c);
                } finally {
                    slots.release();
                }
            });
        }
    }

    /**
     * Xử lý ngay trên luồng gọi mọi dòng đang đến hạn, tới khi hết (test, hoặc khi tắt worker nền).
     *
     * @return số dòng đã xử lý
     */
    public int drain() {
        int total = 0;
        List<InboxStore.Claimed> batch;
        while (!(batch = claim(Math.max(1, props.concurrency()))).isEmpty()) {
            batch.forEach(this::process);
            total += batch.size();
        }
        return total;
    }

    /** Dọn DONE / DEAD cũ, 04:00 hằng ngày giờ VN. */
    @Scheduled(cron = "${omniai.inbox.purge-cron:0 0 4 * * *}", zone = "Asia/Ho_Chi_Minh")
    public void purge() {
        Instant now = clock.instant();
        int n = store.purge(now.minus(props.doneRetention()), now.minus(props.deadRetention()));
        if (n > 0) {
            log.info("Inbox: xoá {} dòng DONE / DEAD cũ", n);
        }
    }

    private List<InboxStore.Claimed> claim(int limit) {
        Instant now = clock.instant();
        return store.claimDue(now, now.plus(props.lease()), limit);
    }

    void process(InboxStore.Claimed c) {
        InboxHandler handler = handlers.get(c.channel());
        try {
            if (handler == null) {
                throw new InboxHandler.Permanent("Không có handler cho kênh " + c.channel(), null);
            }
            if (c.attempts() > props.maxAttempts()) {
                // Lease hết hạn nhiều lần (app chết khi đang xử lý đúng event này): không thử nữa.
                throw new InboxHandler.Permanent("Quá " + props.maxAttempts() + " lượt (lease hết hạn)", null);
            }
            handler.handle(c.payload());
            store.markDone(c);
        } catch (RuntimeException e) {
            boolean last = e instanceof InboxHandler.Permanent || c.attempts() >= props.maxAttempts();
            Instant retryAt = last ? null
                    : clock.instant().plus(Retry.exponential(props.retryBackoff()).apply(c.attempts()));
            store.markFailed(c, e.toString(), retryAt);
            if (last) {
                log.error("Inbox: event {} {} chuyển DEAD sau {} lượt: {}", c.channel(), c.eventKey(), c.attempts(),
                        e.toString());
            } else {
                log.warn("Inbox: event {} {} lỗi lượt {}, thử lại lúc {}: {}", c.channel(), c.eventKey(), c.attempts(),
                        retryAt, e.toString());
            }
        }
    }

    @Override
    public void destroy() {
        executor.shutdown();
    }
}
