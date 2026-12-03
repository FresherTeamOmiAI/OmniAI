package com.omniai.sync;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

public interface PromotionSyncRepository extends JpaRepository<PromotionSyncState, Long> {

    /** Nhận tối đa {@code limit} dòng PENDING đến hạn, giữ chỗ tới {@code leaseUntil} (như product_channel_sync). */
    @Query(value = """
            UPDATE promotion_channel_sync s SET next_attempt_at = :leaseUntil
             WHERE s.promotion_id IN (
                   SELECT promotion_id FROM promotion_channel_sync
                    WHERE status = 'PENDING' AND next_attempt_at <= :now
                    ORDER BY next_attempt_at
                    LIMIT :limit
                    FOR UPDATE SKIP LOCKED)
            RETURNING s.promotion_id
            """, nativeQuery = true)
    List<Long> claimDue(Instant now, Instant leaseUntil, int limit);

    /** Khuyến mãi đang LIVE trên sàn mà đã hết hạn trên hub: cần gửi lệnh tắt. */
    @Query(value = """
            SELECT s.promotion_id FROM promotion_channel_sync s JOIN promotion p ON p.id = s.promotion_id
             WHERE s.desired = 'LIVE' AND p.ends_at <= :now
            """, nativeQuery = true)
    List<Long> findExpiredLive(Instant now);

    List<PromotionSyncState> findByPromotionIdIn(Collection<Long> promotionIds);
}
