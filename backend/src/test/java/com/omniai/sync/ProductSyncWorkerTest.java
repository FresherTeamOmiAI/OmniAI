package com.omniai.sync;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * T-58.1: worker gửi tối đa {@code concurrency} dòng cùng lúc, chờ xong cả lượt mới trả về, 1 dòng lỗi không chặn dòng
 * khác. DB ở xa (Supabase ~170 ms mỗi vòng) nên mỗi dòng ~2 s chủ yếu là chờ mạng.
 */
class ProductSyncWorkerTest {

    private static List<ProductSyncRepository.Claimed> claimed(int n) {
        return IntStream.rangeClosed(1, n).mapToObj(i -> (ProductSyncRepository.Claimed) new ProductSyncRepository.Claimed() {
            public Long getProductId() {
                return (long) i;
            }

            public String getChannelCode() {
                return "SHOPEE";
            }

            public String getAspect() {
                return "PRODUCT";
            }
        }).toList();
    }

    private static SyncProperties props(int concurrency) {
        return new SyncProperties(true, 1000, 4, Duration.ofSeconds(2), Duration.ofSeconds(60), 20, concurrency);
    }

    @Test
    void deliversInParallelUpToTheLimitAndWaitsForTheWholeBatch() {
        ProductSyncService service = mock(ProductSyncService.class);
        when(service.claimDue()).thenReturn(claimed(8));
        AtomicInteger running = new AtomicInteger();
        AtomicInteger peak = new AtomicInteger();
        ConcurrentLinkedQueue<Long> done = new ConcurrentLinkedQueue<>();
        doAnswer(inv -> {
            int now = running.incrementAndGet();
            peak.accumulateAndGet(now, Math::max);
            Thread.sleep(150);
            running.decrementAndGet();
            done.add(((ProductSyncRepository.Claimed) inv.getArgument(0)).getProductId());
            return null;
        }).when(service).deliver(any());

        long started = System.nanoTime();
        int processed = new ProductSyncWorker(service, props(4)).runOnce();
        long elapsedMs = (System.nanoTime() - started) / 1_000_000;

        assertThat(processed).isEqualTo(8);
        assertThat(done).hasSize(8);              // runOnce chỉ trả về khi cả lượt đã gửi xong
        assertThat(peak.get()).isLessThanOrEqualTo(4).isGreaterThan(1);
        assertThat(elapsedMs).isLessThan(8 * 150); // nhanh hơn gửi tuần tự
    }

    @Test
    void oneFailingRowDoesNotStopTheOthers() {
        ProductSyncService service = mock(ProductSyncService.class);
        when(service.claimDue()).thenReturn(claimed(5));
        ConcurrentLinkedQueue<Long> done = new ConcurrentLinkedQueue<>();
        doAnswer(inv -> {
            long id = ((ProductSyncRepository.Claimed) inv.getArgument(0)).getProductId();
            if (id == 2) {
                throw new IllegalStateException("sàn lỗi");
            }
            done.add(id);
            return null;
        }).when(service).deliver(any());

        assertThat(new ProductSyncWorker(service, props(3)).runOnce()).isEqualTo(5);
        assertThat(done).containsExactlyInAnyOrder(1L, 3L, 4L, 5L);
        // Tuần tự (concurrency 1) cũng không dừng ở dòng lỗi như trước.
        done.clear();
        assertThat(new ProductSyncWorker(service, props(1)).runOnce()).isEqualTo(5);
        assertThat(done).containsExactlyInAnyOrder(1L, 3L, 4L, 5L);
    }
}
