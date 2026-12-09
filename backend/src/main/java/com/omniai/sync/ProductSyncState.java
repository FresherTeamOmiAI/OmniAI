package com.omniai.sync;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.domain.Persistable;

import java.io.Serializable;
import java.time.Instant;

/** 1 dòng product_channel_sync (V18, V19): hàng đợi + trạng thái đồng bộ 1 phần (aspect) của 1 sản phẩm trên 1 kênh. */
@Entity
@Table(name = "product_channel_sync")
@Getter
@Setter
@NoArgsConstructor
public class ProductSyncState implements Persistable<ProductSyncState.Key> {

    @Embeddable
    @Getter
    @NoArgsConstructor
    @EqualsAndHashCode
    public static class Key implements Serializable {
        @Column(name = "product_id")
        private Long productId;

        @Column(name = "channel_code", length = 20)
        private String channel;

        @Enumerated(EnumType.STRING)
        @Column(length = 10)
        private SyncAspect aspect;

        public Key(Long productId, String channel, SyncAspect aspect) {
            this.productId = productId;
            this.channel = channel;
            this.aspect = aspect;
        }
    }

    @EmbeddedId
    private Key id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private SyncStatus status;

    @Column(name = "content_hash", nullable = false, length = 64)
    private String contentHash;

    @Column(name = "synced_hash", length = 64)
    private String syncedHash;

    @Column(name = "external_id", length = 64)
    private String externalId;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "last_error", columnDefinition = "text")
    private String lastError;

    @Column(name = "synced_at")
    private Instant syncedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /**
     * T-58.1: dòng vừa tạo trong code thì save() gọi persist (1 câu INSERT, ghi theo lô được) thay vì merge (SELECT
     * rồi INSERT). Với DB ở xa (Supabase, ~170 ms mỗi vòng) resync 364 sản phẩm bớt được hàng trăm vòng mạng.
     */
    @Transient
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private boolean fresh = true;

    ProductSyncState(Key id) {
        this.id = id;
    }

    @Override
    public boolean isNew() {
        return fresh;
    }

    @PostLoad
    @PostPersist
    void markStored() {
        fresh = false;
    }
}
