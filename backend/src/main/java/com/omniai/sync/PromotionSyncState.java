package com.omniai.sync;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

/** 1 dòng promotion_channel_sync (V31, T-52.1): trạng thái đồng bộ 1 khuyến mãi ra kênh của nó. */
@Entity
@Table(name = "promotion_channel_sync")
@Getter
@Setter
@NoArgsConstructor
public class PromotionSyncState {

    public enum Desired { LIVE, OFF }

    public enum Status { PENDING, SYNCED, FAILED, UNSUPPORTED }

    @Id
    @Column(name = "promotion_id")
    private Long promotionId;

    @Column(name = "channel_code", nullable = false, length = 20)
    private String channel;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Desired desired;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private Status status;

    @Column(name = "content_hash", nullable = false, length = 64)
    private String contentHash;

    @Column(name = "synced_hash", length = 64)
    private String syncedHash;

    @Column(name = "external_id", length = 64)
    private String externalId;

    @Column(name = "pushed_skus")
    private String pushedSkus;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "last_error")
    private String lastError;

    @Column(name = "synced_at")
    private Instant syncedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public PromotionSyncState(Long promotionId, String channel) {
        this.promotionId = promotionId;
        this.channel = channel;
    }

    public Set<String> pushedSkuSet() {
        if (pushedSkus == null || pushedSkus.isBlank()) {
            return Set.of();
        }
        return new LinkedHashSet<>(Arrays.asList(pushedSkus.split(",")));
    }

    public void setPushedSkuSet(Set<String> skus) {
        this.pushedSkus = skus == null || skus.isEmpty() ? null : String.join(",", skus);
    }
}
