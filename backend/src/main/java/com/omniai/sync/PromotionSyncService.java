package com.omniai.sync;

import com.omniai.catalog.Product;
import com.omniai.catalog.ProductRepository;
import com.omniai.catalog.SalesChannelRepository;
import com.omniai.promotion.Promotion;
import com.omniai.promotion.PromotionChanged;
import com.omniai.promotion.PromotionRepository;
import com.omniai.sync.PromotionSyncState.Desired;
import com.omniai.sync.PromotionSyncState.Status;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Đồng bộ khuyến mãi hub → sàn (T-52.1, US-52, V31). Owner: TuTM.
 * <ul>
 *   <li>Nghe {@link PromotionChanged} trong transaction của PromotionService (rollback thì hàng đợi cũng rollback):
 *       tạo / sửa / bật thì desired LIVE, tắt / xoá thì OFF. Chỉ khuyến mãi của kênh sàn đang hoạt động.</li>
 *   <li>Khuyến mãi tự hết hạn không có sự kiện: {@link #sweepExpired} (mỗi lượt worker) đổi desired sang OFF.</li>
 *   <li>Gửi ngoài transaction, thử lại có backoff như đồng bộ sản phẩm ({@code omniai.sync.*}); chống gửi trùng bằng
 *       hash nội dung. Loại sàn không có API (vd. voucher trên TikTok) hoặc kênh chưa có connector → UNSUPPORTED.</li>
 * </ul>
 */
@Service
public class PromotionSyncService {

    private static final Logger log = LoggerFactory.getLogger(PromotionSyncService.class);
    private static final int MAX_ERROR_LENGTH = 1000;

    private final PromotionSyncRepository states;
    private final PromotionRepository promotions;
    private final ProductRepository products;
    private final ProductSyncRepository productStates;
    private final SalesChannelRepository channels;
    private final Map<String, PromotionChannelConnector> connectors;
    private final SyncProperties props;
    private final TransactionTemplate tx;
    private final ContentPolicyCheck contentCheck;
    private final Clock clock;

    public PromotionSyncService(PromotionSyncRepository states, PromotionRepository promotions, ProductRepository products,
                                ProductSyncRepository productStates, SalesChannelRepository channels,
                                List<PromotionChannelConnector> connectors, SyncProperties props,
                                PlatformTransactionManager txManager, Clock clock, ContentPolicyCheck contentCheck) {
        this.contentCheck = contentCheck;
        this.states = states;
        this.promotions = promotions;
        this.products = products;
        this.productStates = productStates;
        this.channels = channels;
        this.connectors = connectors.stream()
                .collect(Collectors.toMap(PromotionChannelConnector::channel, Function.identity()));
        this.props = props;
        this.tx = new TransactionTemplate(txManager);
        this.clock = clock;
    }

    // ---------- ghi thay đổi ----------

    @EventListener
    @Transactional
    public void onPromotionChanged(PromotionChanged event) {
        if (!isMarketplace(event.channelCode())) {
            return;
        }
        if (event.deleted()) {
            states.findById(event.promotionId()).ifPresent(s ->
                    enqueue(s, PromotionSnapshot.deleted(event.promotionId(), event.channelCode())));
            return;
        }
        promotions.findById(event.promotionId()).ifPresent(p -> {
            PromotionSyncState state = states.findById(p.getId()).orElseGet(() -> new PromotionSyncState(p.getId(), p.getChannelCode()));
            PromotionSnapshot snapshot = snapshot(p);
            if (state.getExternalId() == null && !snapshot.live() && state.getStatus() == null) {
                return; // tạo ra đã tắt / đã hết hạn và chưa từng lên sàn: không có gì để gửi
            }
            enqueue(state, snapshot);
        });
    }

    /** Khuyến mãi đang LIVE đã qua {@code endsAt}: xếp lệnh tắt. Trả số dòng xếp. */
    @Transactional
    public int sweepExpired() {
        int n = 0;
        for (Long id : states.findExpiredLive(clock.instant())) {
            PromotionSyncState s = states.findById(id).orElse(null);
            Promotion p = promotions.findById(id).orElse(null);
            if (s != null) {
                enqueue(s, p == null ? PromotionSnapshot.deleted(id, s.getChannel()) : snapshot(p));
                n++;
            }
        }
        return n;
    }

    /** Admin bấm thử lại (thường là FAILED): về PENDING, đếm lại từ 0. */
    @Transactional
    public Optional<PromotionSyncState> retry(Long promotionId) {
        return states.findById(promotionId).map(s -> {
            Instant now = clock.instant();
            s.setStatus(Status.PENDING);
            s.setAttempts(0);
            s.setLastError(null);
            s.setNextAttemptAt(now);
            s.setUpdatedAt(now);
            return s;
        });
    }

    @Transactional(readOnly = true)
    public List<PromotionSyncState> of(Collection<Long> promotionIds) {
        return states.findByPromotionIdIn(promotionIds);
    }

    private boolean isMarketplace(String channel) {
        return channels.findById(channel).map(c -> c.isActive() && !c.isOwned()).orElse(false);
    }

    private void enqueue(PromotionSyncState state, PromotionSnapshot snapshot) {
        Instant now = clock.instant();
        Desired desired = snapshot.live() ? Desired.LIVE : Desired.OFF;
        String hash = snapshot.hash();
        if (state.getStatus() != null && desired == state.getDesired()
                && (hash.equals(state.getSyncedHash()) && state.getStatus() == Status.SYNCED
                || hash.equals(state.getContentHash()) && state.getStatus() == Status.PENDING)) {
            return; // sự kiện trùng
        }
        state.setDesired(desired);
        state.setContentHash(hash);
        state.setStatus(Status.PENDING);
        state.setAttempts(0);
        state.setLastError(null);
        state.setNextAttemptAt(now);
        state.setUpdatedAt(now);
        states.save(state);
    }

    /** Chụp khuyến mãi; mã sản phẩm phía sàn lấy từ dòng PRODUCT của product_channel_sync cùng kênh. */
    PromotionSnapshot snapshot(Promotion p) {
        Instant now = clock.instant();
        boolean live = p.isEnabled() && p.getEndsAt().isAfter(now);
        List<PromotionSnapshot.Item> items = new ArrayList<>();
        if (!p.getItems().isEmpty()) {
            Map<Long, Product> byId = products.findAllById(p.getItems().keySet()).stream()
                    .collect(Collectors.toMap(Product::getId, Function.identity()));
            for (Map.Entry<Long, Long> e : p.getItems().entrySet()) {
                Product product = byId.get(e.getKey());
                String listing = productStates.findById(new ProductSyncState.Key(e.getKey(), p.getChannelCode(), SyncAspect.PRODUCT))
                        .map(ProductSyncState::getExternalId).orElse(null);
                items.add(new PromotionSnapshot.Item(e.getKey(), product == null ? null : product.getSku(), e.getValue(), listing));
            }
        }
        return new PromotionSnapshot(p.getId(), p.getChannelCode(), p.getType().name(), p.getName(), p.getVoucherCode(),
                p.getDiscountAmount(), p.getMinOrderAmount(), p.getStartsAt(), p.getEndsAt(), live, items);
    }

    // ---------- gửi ----------

    public List<Long> claimDue() {
        Instant now = clock.instant();
        List<Long> claimed = tx.execute(s -> states.claimDue(now, now.plus(props.lease()), props.batchSize()));
        return claimed == null ? List.of() : claimed;
    }

    private record Attempt(PromotionSnapshot snapshot, Desired desired, String externalId, Set<String> pushedSkus,
                           int attempts, String hash) {
    }

    /** Gửi 1 dòng đã nhận. Gọi sàn ngoài transaction. */
    public void deliver(Long promotionId) {
        Attempt attempt = tx.execute(s -> states.findById(promotionId)
                .filter(st -> st.getStatus() == Status.PENDING)
                .map(st -> {
                    PromotionSnapshot snap = promotions.findById(promotionId).map(this::snapshot)
                            .orElse(PromotionSnapshot.deleted(promotionId, st.getChannel()));
                    Desired desired = snap.live() ? Desired.LIVE : Desired.OFF;
                    return new Attempt(snap, desired, st.getExternalId(), st.pushedSkuSet(), st.getAttempts() + 1, snap.hash());
                })
                .orElse(null));
        if (attempt == null) {
            return;
        }
        String channel = attempt.snapshot().channel();
        PromotionChannelConnector connector = connectors.get(channel);
        try {
            if (attempt.desired() == Desired.OFF) {
                if (attempt.externalId() != null && connector != null) {
                    connector.deactivate(attempt.externalId());
                }
                PromotionChannelConnector.Pushed pushed = new PromotionChannelConnector.Pushed(attempt.externalId(), Set.of());
                tx.executeWithoutResult(s -> markSynced(promotionId, attempt, pushed));
                return;
            }
            if (connector == null) {
                tx.executeWithoutResult(s -> markUnsupported(promotionId, attempt,
                        "Chưa có connector khuyến mãi cho kênh " + channel));
                return;
            }
            if (!connector.supports(attempt.snapshot().type())) {
                tx.executeWithoutResult(s -> markUnsupported(promotionId, attempt,
                        connector.unsupportedReason(attempt.snapshot().type())));
                return;
            }
            if (!connector.ready()) {
                throw new SyncException("Kênh " + channel + " chưa sẵn sàng (chưa ủy quyền)", true);
            }
            if (attempt.snapshot().live()) {
                // T-54.4: chỉ kiểm khi bật / sửa khuyến mãi; tắt khuyến mãi thì luôn cho đi.
                contentCheck.require(channel, attempt.snapshot().name(), attempt.snapshot().voucherCode());
            }
            PromotionChannelConnector.Pushed pushed = connector.push(attempt.snapshot(), attempt.externalId(),
                    attempt.pushedSkus());
            tx.executeWithoutResult(s -> markSynced(promotionId, attempt, pushed));
        } catch (RuntimeException e) {
            boolean retryable = !(e instanceof SyncException se) || se.retryable();
            tx.executeWithoutResult(s -> markFailed(promotionId, attempt, e, retryable));
        }
    }

    private void markSynced(Long promotionId, Attempt attempt, PromotionChannelConnector.Pushed pushed) {
        states.findById(promotionId).ifPresent(s -> {
            Instant now = clock.instant();
            s.setSyncedHash(attempt.hash());
            if (pushed.externalId() != null) {
                s.setExternalId(pushed.externalId());
            }
            s.setPushedSkuSet(pushed.skus());
            s.setSyncedAt(now);
            s.setUpdatedAt(now);
            s.setLastError(null);
            s.setAttempts(attempt.attempts());
            if (attempt.hash().equals(s.getContentHash())) {
                s.setStatus(Status.SYNCED);
            } else {
                s.setStatus(Status.PENDING); // admin sửa tiếp trong lúc đang gửi
                s.setAttempts(0);
                s.setNextAttemptAt(now);
            }
            log.info("Đồng bộ khuyến mãi {} lên {}: {} xong sau {} lần (external_id={})", promotionId, s.getChannel(),
                    attempt.desired(), attempt.attempts(), s.getExternalId());
        });
    }

    private void markUnsupported(Long promotionId, Attempt attempt, String reason) {
        states.findById(promotionId).ifPresent(s -> {
            s.setStatus(Status.UNSUPPORTED);
            s.setLastError(truncate(reason));
            s.setAttempts(attempt.attempts());
            s.setUpdatedAt(clock.instant());
            log.info("Khuyến mãi {} không đẩy được lên {}: {}", promotionId, s.getChannel(), reason);
        });
    }

    private void markFailed(Long promotionId, Attempt attempt, RuntimeException error, boolean retryable) {
        states.findById(promotionId).ifPresent(s -> {
            Instant now = clock.instant();
            s.setAttempts(attempt.attempts());
            s.setLastError(truncate(error.getMessage() == null ? error.toString() : error.getMessage()));
            s.setUpdatedAt(now);
            if (retryable && attempt.attempts() < props.maxAttempts()) {
                Duration wait = props.retryBackoff().multipliedBy(1L << (attempt.attempts() - 1));
                s.setStatus(Status.PENDING);
                s.setNextAttemptAt(now.plus(wait));
                log.warn("Đồng bộ khuyến mãi {} lên {} lỗi lần {}/{}, thử lại sau {}: {}", promotionId, s.getChannel(),
                        attempt.attempts(), props.maxAttempts(), wait, s.getLastError());
            } else {
                s.setStatus(Status.FAILED);
                log.error("Đồng bộ khuyến mãi {} lên {} thất bại sau {} lần: {}", promotionId, s.getChannel(),
                        attempt.attempts(), s.getLastError());
            }
        });
    }

    private static String truncate(String s) {
        return s == null || s.length() <= MAX_ERROR_LENGTH ? s : s.substring(0, MAX_ERROR_LENGTH);
    }

    /** Kênh có connector khuyến mãi (cho admin). */
    public List<String> connectedChannels() {
        return connectors.keySet().stream().sorted().toList();
    }
}
