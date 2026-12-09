package com.omniai.order;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.ListIndexBase;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Đơn hàng mọi kênh (V14, decisions #34). S2 chỉ có đơn DEMO trên web. Owner: LucVT. */
@Entity
@Table(name = "customer_order")
@Getter
@Setter
@NoArgsConstructor
public class CustomerOrder {

    /** Đơn web thử nghiệm: không thanh toán, không giao, không trừ tồn kho (SRS UC-06, G-04). */
    public static final String STATUS_DEMO = "DEMO";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "channel_code", nullable = false, length = 20)
    private String channelCode;

    /** Mã đơn phía sàn (US-51). Đơn web: null. */
    @Column(name = "external_order_id", length = 64)
    private String externalOrderId;

    /**
     * Người mua phía sàn (Shopee {@code buyer_user_id}, TikTok {@code user_id}), V22. Đơn web: null.
     * Đơn sàn thuộc khách nào thì tra qua {@code channel_identity} lúc đọc (decisions #52), không qua {@link #customerId}.
     */
    @Column(name = "buyer_external_id")
    private String buyerExternalId;

    /** Khách đã đăng nhập (từ S3), chỉ dùng cho đơn WEB. S2: null. Đơn sàn để null (decisions #52). */
    @Column(name = "customer_id")
    private Long customerId;

    /** {@link #STATUS_DEMO} cho đơn web; đơn sàn giữ trạng thái gốc của sàn (V25, T-51.3). */
    @Column(nullable = false, length = MarketplaceOrderStatuses.MAX_LENGTH)
    private String status;

    @Column(name = "total_amount", nullable = false)
    private long totalAmount;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    /** {@code update_time} phía sàn của lần ghi gần nhất (V25). Webhook cũ hơn mốc này bị bỏ qua. Đơn web: null. */
    @Column(name = "channel_updated_at")
    private Instant channelUpdatedAt;

    /** Lần hub ghi đơn gần nhất (V25). */
    @Column(name = "updated_at")
    private Instant updatedAt;

    /**
     * Người nhận của đơn sàn (V33, T-37.3), để so danh tính (US-37). Chỉ tên, SĐT đã che ({@code *******456}), tỉnh,
     * quận; không có số nhà. Đơn web: null. Gán qua {@link #setRecipient}.
     */
    @Column(name = "recipient_name", length = 100)
    @Setter(lombok.AccessLevel.NONE)
    private String recipientName;

    @Column(name = "recipient_phone", length = 32)
    @Setter(lombok.AccessLevel.NONE)
    private String recipientPhone;

    @Column(name = "recipient_province", length = 100)
    @Setter(lombok.AccessLevel.NONE)
    private String recipientProvince;

    @Column(name = "recipient_district", length = 100)
    @Setter(lombok.AccessLevel.NONE)
    private String recipientDistrict;

    /** line_no bắt đầu từ 1 theo thứ tự trong list. */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "customer_order_item", joinColumns = @JoinColumn(name = "order_id"))
    @OrderColumn(name = "line_no")
    @ListIndexBase(1)
    private List<OrderItem> items = new ArrayList<>();

    /** Người nhận hiện tại của đơn, null nếu chưa biết. */
    public MarketplaceOrder.Recipient getRecipient() {
        MarketplaceOrder.Recipient r = new MarketplaceOrder.Recipient(recipientName, recipientPhone, recipientProvince,
                recipientDistrict);
        return r.isEmpty() ? null : r;
    }

    public void setRecipient(MarketplaceOrder.Recipient r) {
        recipientName = r == null ? null : r.name();
        recipientPhone = r == null ? null : r.phone();
        recipientProvince = r == null ? null : r.province();
        recipientDistrict = r == null ? null : r.district();
    }
}
