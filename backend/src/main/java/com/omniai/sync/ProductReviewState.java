package com.omniai.sync;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.io.Serializable;
import java.time.Instant;

/** 1 dòng product_channel_review (V29): trạng thái duyệt của 1 sản phẩm trên 1 sàn (US-54). */
@Entity
@Table(name = "product_channel_review")
@Getter
@Setter
@NoArgsConstructor
public class ProductReviewState {

    @Embeddable
    @Getter
    @NoArgsConstructor
    @EqualsAndHashCode
    public static class Key implements Serializable {
        @Column(name = "product_id")
        private Long productId;

        @Column(name = "channel_code", length = 20)
        private String channel;

        public Key(Long productId, String channel) {
            this.productId = productId;
            this.channel = channel;
        }
    }

    @EmbeddedId
    private Key id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private ReviewStatus status;

    @Column(name = "channel_status", nullable = false, length = 40)
    private String channelStatus;

    /** Mảng JSON {@link ProductReviewService.Reason}. */
    @Column(nullable = false, columnDefinition = "text")
    private String reasons;

    @Column(name = "channel_updated_at", nullable = false)
    private Instant channelUpdatedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    ProductReviewState(Key id) {
        this.id = id;
    }
}
