package com.omniai.identity.match;

import com.omniai.common.ChannelType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Dựng {@link IdentityProfile} từ DB để {@link IdentitySimilarity} so (US-37, T-37.3). Chỉ đọc, không gộp, không ghi.
 * <ul>
 *   <li><b>Khách web</b> ({@link #webCustomer}): tên hiển thị, SĐT, email của {@code customer}; SKU của đơn WEB của khách.
 *       Web chưa có địa chỉ nên tỉnh / quận để trống (thiếu không tính là khác).</li>
 *   <li><b>Người mua sàn</b> ({@link #marketplaceBuyer}): mọi đơn của {@code (kênh, buyer_external_id)}. Tên, SĐT (đã
 *       che), tỉnh, quận lấy từ đơn mới nhất có giá trị đó (V33), mỗi trường riêng; SKU là mọi SKU đã mua (gồm SKU hub
 *       không có).</li>
 * </ul>
 * Người mua sàn đã liên kết với khách nào thì vẫn dựng được hồ sơ: lọc "chưa liên kết" là việc của bên gợi ý (T-37.4).
 */
@Service
@Transactional(readOnly = true)
public class IdentityProfiles {

    private final JdbcTemplate jdbc;

    public IdentityProfiles(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 1 người mua sàn. */
    public record Buyer(ChannelType channel, String externalId) {
    }

    /** Người mua sàn đang gắn với khách (mã OMNI, mã đơn, gợi ý đã xác nhận), để làm mốc so ở T-37.4. */
    public List<Buyer> linkedBuyers(long customerId) {
        return jdbc.query("SELECT channel, external_id FROM channel_identity WHERE customer_id = ? "
                        + "AND channel IN ('SHOPEE', 'TIKTOK') ORDER BY id",
                (rs, i) -> new Buyer(ChannelType.valueOf(rs.getString(1)), rs.getString(2)), customerId);
    }

    /** @return rỗng nếu không có khách */
    public Optional<IdentityProfile> webCustomer(long customerId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT display_name, phone, email FROM customer WHERE id = ?", customerId);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        Map<String, Object> c = rows.getFirst();
        Set<String> skus = new LinkedHashSet<>(jdbc.queryForList(
                "SELECT DISTINCT i.sku FROM customer_order_item i JOIN customer_order o ON o.id = i.order_id "
                        + "WHERE o.channel_code = 'WEB' AND o.customer_id = ? ORDER BY i.sku", String.class, customerId));
        return Optional.of(new IdentityProfile(ChannelType.WEB, (String) c.get("display_name"), (String) c.get("phone"),
                (String) c.get("email"), null, null, skus));
    }

    /**
     * @param channel SHOPEE hoặc TIKTOK
     * @return rỗng nếu người mua chưa có đơn nào trên hub
     */
    public Optional<IdentityProfile> marketplaceBuyer(ChannelType channel, String buyerExternalId) {
        if (channel == ChannelType.WEB) {
            throw new IllegalArgumentException("Người mua sàn phải là SHOPEE hoặc TIKTOK");
        }
        if (buyerExternalId == null || buyerExternalId.isBlank()) {
            return Optional.empty();
        }
        // Mỗi trường lấy giá trị của đơn mới nhất có trường đó (khách đổi địa chỉ thì theo địa chỉ mới).
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT count(*) AS orders,
                       (array_agg(recipient_name     ORDER BY created_at DESC, id DESC)
                            FILTER (WHERE recipient_name IS NOT NULL))[1]     AS name,
                       (array_agg(recipient_phone    ORDER BY created_at DESC, id DESC)
                            FILTER (WHERE recipient_phone IS NOT NULL))[1]    AS phone,
                       (array_agg(recipient_province ORDER BY created_at DESC, id DESC)
                            FILTER (WHERE recipient_province IS NOT NULL))[1] AS province,
                       (array_agg(recipient_district ORDER BY created_at DESC, id DESC)
                            FILTER (WHERE recipient_district IS NOT NULL))[1] AS district
                FROM customer_order
                WHERE channel_code = ? AND buyer_external_id = ?""", channel.name(), buyerExternalId);
        Map<String, Object> r = rows.getFirst();
        if (((Number) r.get("orders")).longValue() == 0) {
            return Optional.empty();
        }
        Set<String> skus = new LinkedHashSet<>(jdbc.queryForList(
                "SELECT DISTINCT i.sku FROM customer_order_item i JOIN customer_order o ON o.id = i.order_id "
                        + "WHERE o.channel_code = ? AND o.buyer_external_id = ? ORDER BY i.sku", String.class,
                channel.name(), buyerExternalId));
        return Optional.of(new IdentityProfile(channel, (String) r.get("name"), (String) r.get("phone"), null,
                (String) r.get("province"), (String) r.get("district"), skus));
    }
}
