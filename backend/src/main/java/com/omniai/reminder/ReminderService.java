package com.omniai.reminder;

import com.omniai.customer.ConsentLog;
import com.omniai.order.OrderHistoryService;
import com.omniai.order.OrderView;
import com.omniai.reminder.UsageEstimator.Planned;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Nhắc mua lại và hạn dùng sau mở (T-39.2, US-39, decisions #96).
 * <ul>
 *   <li>Chỉ cho khách đã bật ({@code customer.reminder_consent_at}, consent {@code REMINDER} có log).</li>
 *   <li>Lấy đơn ở mọi kênh đã liên kết qua {@link OrderHistoryService} (50 đơn gần nhất, bỏ đơn huỷ / trả), ước tính
 *       bằng {@link UsageEstimator}, ghi {@code purchase_reminder} (khoá duy nhất theo đơn + sản phẩm + loại nên chạy
 *       lại không nhân đôi). Đơn không còn thuộc khách (gỡ liên kết sàn) thì nhắc của đơn đó bị xoá.</li>
 *   <li>Nhắc <b>chỉ hiện trên web</b> ({@code GET /api/me/reminders}, trang /account). Package này không phụ thuộc
 *       {@code ChannelSender} hay adapter kênh nào: không có đường gửi nhắc ra kênh sàn (luật sàn cấm bot chủ động
 *       nhắn quảng cáo, kênh sàn chỉ trả lời khi khách hỏi).</li>
 * </ul>
 */
@Service
public class ReminderService {

    private static final Logger log = LoggerFactory.getLogger(ReminderService.class);
    static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    /** Trạng thái đơn không tính là đã mua (huỷ, trả hàng). */
    private static final Set<String> NOT_BOUGHT = Set.of("CANCELLED", "IN_CANCEL", "TO_RETURN");

    public record ReminderView(long id, String kind, long productId, String sku, String productName,
                               LocalDate eventOn, LocalDate dueOn, String channel, Long orderId) {
    }

    public record Reminders(boolean enabled, Instant enabledAt, List<ReminderView> items) {
    }

    private record ProductInfo(long id, String category, Integer sizeMl, Integer paoMonths) {
    }

    public static class ReminderNotFound extends RuntimeException {
        public ReminderNotFound(long id) {
            super("Không có nhắc " + id);
        }
    }

    private final JdbcTemplate jdbc;
    private final OrderHistoryService orders;
    private final ConsentLog consents;
    private final Clock clock;

    public ReminderService(JdbcTemplate jdbc, OrderHistoryService orders, ConsentLog consents, Clock clock) {
        this.jdbc = jdbc;
        this.orders = orders;
        this.consents = consents;
        this.clock = clock;
    }

    LocalDate today() {
        return LocalDate.now(clock.withZone(ZONE));
    }

    /** Bật / tắt nhắc. Bật thì tính nhắc ngay; tắt thì xoá mọi nhắc của khách. Ghi consent log khi đổi trạng thái. */
    @Transactional
    public Reminders setEnabled(long customerId, boolean enabled) {
        Instant now = clock.instant();
        int changed = enabled
                ? jdbc.update("UPDATE customer SET reminder_consent_at = ? WHERE id = ? AND reminder_consent_at IS NULL",
                OffsetDateTime.ofInstant(now, ZoneOffset.UTC), customerId)
                : jdbc.update("UPDATE customer SET reminder_consent_at = NULL WHERE id = ? AND reminder_consent_at IS NOT NULL",
                customerId);
        if (changed > 0) {
            consents.record(customerId, ConsentLog.Type.REMINDER,
                    enabled ? ConsentLog.Action.GRANTED : ConsentLog.Action.WITHDRAWN, now);
        }
        if (!enabled) {
            jdbc.update("DELETE FROM purchase_reminder WHERE customer_id = ?", customerId);
        }
        return list(customerId);
    }

    /** Nhắc đến hạn (due_on ≤ hôm nay), chưa bỏ qua. Tính lại trước khi đọc để đơn mới / gỡ liên kết có hiệu lực ngay. */
    @Transactional
    public Reminders list(long customerId) {
        Instant enabledAt = consentAt(customerId);
        if (enabledAt == null) {
            return new Reminders(false, null, List.of());
        }
        refresh(customerId);
        List<ReminderView> items = jdbc.query("""
                SELECT r.id, r.kind, r.product_id, p.sku, p.name, r.event_on, r.due_on, o.channel_code, o.id
                  FROM purchase_reminder r
                  JOIN product p ON p.id = r.product_id
                  JOIN customer_order o ON o.id = r.order_id
                 WHERE r.customer_id = ? AND r.dismissed_at IS NULL AND r.due_on <= ?
                 ORDER BY r.event_on, r.id
                """, (rs, i) -> new ReminderView(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getString(4),
                rs.getString(5), rs.getDate(6).toLocalDate(), rs.getDate(7).toLocalDate(), rs.getString(8),
                rs.getLong(9)), customerId, Date.valueOf(today()));
        return new Reminders(true, enabledAt, items);
    }

    @Transactional
    public void dismiss(long customerId, long reminderId) {
        int n = jdbc.update("UPDATE purchase_reminder SET dismissed_at = ? WHERE id = ? AND customer_id = ?",
                OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC), reminderId, customerId);
        if (n == 0) {
            throw new ReminderNotFound(reminderId);
        }
    }

    /** Tính lại nhắc của 1 khách đã bật; trả số nhắc mới. Khách chưa bật thì không làm gì. */
    @Transactional
    public int refresh(long customerId) {
        if (consentAt(customerId) == null) {
            return 0;
        }
        List<OrderView> history = orders.history(customerId, OrderHistoryService.MAX_LIMIT).orders().stream()
                .filter(o -> o.status() == null || !NOT_BOUGHT.contains(o.status()))
                .toList();
        Set<Long> orderIds = history.stream().map(OrderView::id).collect(Collectors.toSet());
        // Đơn không còn thuộc khách (gỡ liên kết sàn, đơn bị huỷ sau đó): bỏ nhắc của đơn đó.
        List<Long> stale = jdbc.queryForList("SELECT DISTINCT order_id FROM purchase_reminder WHERE customer_id = ?",
                Long.class, customerId).stream().filter(id -> !orderIds.contains(id)).toList();
        for (Long id : stale) {
            jdbc.update("DELETE FROM purchase_reminder WHERE customer_id = ? AND order_id = ?", customerId, id);
        }
        Set<Long> productIds = new HashSet<>();
        history.forEach(o -> o.items().forEach(l -> {
            if (l.productId() != null) {
                productIds.add(l.productId());
            }
        }));
        Map<Long, ProductInfo> products = productIds.isEmpty() ? Map.of() : jdbc.query(
                "SELECT id, category, size_ml, pao_months FROM product WHERE id = ANY (?)",
                (rs, i) -> new ProductInfo(rs.getLong(1), rs.getString(2), (Integer) rs.getObject(3),
                        (Integer) rs.getObject(4)),
                (Object) productIds.toArray(Long[]::new)).stream()
                .collect(Collectors.toMap(ProductInfo::id, Function.identity()));
        int created = 0;
        for (OrderView o : history) {
            LocalDate bought = LocalDate.ofInstant(o.createdAt(), ZONE);
            for (OrderView.Line line : o.items()) {
                ProductInfo p = line.productId() == null ? null : products.get(line.productId());
                if (p == null) {
                    continue;
                }
                for (Planned plan : UsageEstimator.plan(p.category(), p.sizeMl(), p.paoMonths(), line.quantity(), bought)) {
                    created += jdbc.update("""
                            INSERT INTO purchase_reminder (customer_id, order_id, product_id, kind, event_on, due_on)
                            VALUES (?, ?, ?, ?, ?, ?)
                            ON CONFLICT (customer_id, order_id, product_id, kind) DO NOTHING
                            """, customerId, o.id(), p.id(), plan.kind().name(), Date.valueOf(plan.eventOn()),
                            Date.valueOf(plan.dueOn()));
                }
            }
        }
        if (created > 0) {
            log.info("Khách {}: thêm {} nhắc mua lại / hạn dùng", customerId, created);
        }
        return created;
    }

    /** Khách đã bật nhắc (cho job hằng ngày). */
    public List<Long> enabledCustomers() {
        return jdbc.queryForList("SELECT id FROM customer WHERE reminder_consent_at IS NOT NULL ORDER BY id", Long.class);
    }

    private Instant consentAt(long customerId) {
        List<OffsetDateTime> at = jdbc.queryForList("SELECT reminder_consent_at FROM customer WHERE id = ?",
                OffsetDateTime.class, customerId);
        return at.isEmpty() || at.get(0) == null ? null : at.get(0).toInstant();
    }
}
