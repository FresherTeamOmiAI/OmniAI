package com.omniai.rating;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** 1 đánh giá của khách trên sàn, gắn với 1 sản phẩm hub (V30). Chỉ đọc qua JPA; ghi bằng native ON CONFLICT. */
@Entity
@Table(name = "product_rating")
@Getter
@NoArgsConstructor
public class ProductRating {

    @Id
    private Long id;

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(name = "channel_code", nullable = false)
    private String channelCode;

    @Column(name = "external_product_id", nullable = false)
    private String externalProductId;

    @Column(name = "external_review_id", nullable = false)
    private String externalReviewId;

    @Column(name = "external_order_id")
    private String externalOrderId;

    @Column(nullable = false)
    private short rating;

    private String content;

    @Column(name = "buyer_name")
    private String buyerName;

    @Column(name = "channel_created_at", nullable = false)
    private Instant channelCreatedAt;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;
}
