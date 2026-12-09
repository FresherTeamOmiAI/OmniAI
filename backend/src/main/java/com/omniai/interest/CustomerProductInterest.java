package com.omniai.interest;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** 1 lần khách quan tâm 1 sản phẩm ở 1 kênh (V46, T-59.2): hỏi về đúng sản phẩm đó, hoặc hub lên đơn thay khách. */
@Entity
@Table(name = "customer_product_interest")
@Getter
@NoArgsConstructor
public class CustomerProductInterest {

    public enum Kind { ASKED, ORDERED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "customer_id", nullable = false)
    private Long customerId;

    @Column(nullable = false, length = 50)
    private String sku;

    @Column(nullable = false, length = 20)
    private String channel;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Kind kind;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public CustomerProductInterest(Long customerId, String sku, String channel, Kind kind, Instant createdAt) {
        this.customerId = customerId;
        this.sku = sku;
        this.channel = channel;
        this.kind = kind;
        this.createdAt = createdAt;
    }
}
