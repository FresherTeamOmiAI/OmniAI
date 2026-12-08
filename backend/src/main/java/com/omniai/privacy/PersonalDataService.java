package com.omniai.privacy;

import com.omniai.common.ChannelType;
import com.omniai.customer.ChannelIdentity;
import com.omniai.customer.ConsentLog;
import com.omniai.customer.ChannelIdentityRepository;
import com.omniai.customer.Customer;
import com.omniai.customer.CustomerRepository;
import com.omniai.identity.IdentityUnlinker;
import com.omniai.profile.ProfileReadCache;
import com.omniai.profile.SkinProfileRepository;
import com.omniai.profile.SkinProfileView;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Quyền dữ liệu cá nhân của người mua (US-30, SRS UC-12): xem, tải về, tách liên kết kênh, xoá tài khoản.
 *
 * <p>Dữ liệu "của khách C" gồm: dòng customer; danh tính kênh đang gắn C; hồ sơ da; hội thoại có {@code customer_id = C}
 * hoặc của danh tính sàn đang gắn C; đơn WEB có {@code customer_id = C} và đơn sàn của danh tính đang gắn C
 * (cùng quy ước decisions #52); mã liên kết; mã OTP theo email; log consent (qua mã ẩn danh).
 *
 * <p>Xoá (decisions #56): xoá hội thoại, hồ sơ da, mã liên kết, OTP, lần gõ mã sai, danh tính kênh và dòng customer;
 * đơn hàng giữ lại cho thống kê nhưng bỏ {@code customer_id} / {@code buyer_external_id} / người nhận (V33); log consent ghi thêm
 * WITHDRAWN rồi chỉ còn mã ẩn danh. Hệ thống chưa có vector bộ nhớ hội thoại theo khách (chưa có bảng nào), nên chưa
 * có gì để xoá ở phần đó; khi thêm thì phải xoá ở {@link #erase}.
 */
@Service
public class PersonalDataService {

    private static final Logger log = LoggerFactory.getLogger(PersonalDataService.class);

    /** Hội thoại của khách: theo customer_id, hoặc theo danh tính sàn đang gắn khách. Tham số: id, id. */
    private static final String CONVERSATIONS_OF = "(cv.customer_id = ? OR EXISTS (SELECT 1 FROM channel_identity ci "
            + "WHERE ci.customer_id = ? AND ci.channel <> 'WEB' AND ci.channel = cv.channel "
            + "AND ci.external_id = cv.channel_user_id))";

    /** Đơn của khách (decisions #52). Tham số: id, id. */
    private static final String ORDERS_OF = "((o.channel_code = 'WEB' AND o.customer_id = ?) OR (o.channel_code <> 'WEB' "
            + "AND EXISTS (SELECT 1 FROM channel_identity ci WHERE ci.customer_id = ? AND ci.channel = o.channel_code "
            + "AND ci.external_id = o.buyer_external_id)))";

    public record CustomerData(Long id, String email, String displayName, String phone, Instant createdAt) {
    }

    /** {@code unlinkable}: false với danh tính WEB (chính là tài khoản). */
    public record IdentityData(Long id, String channel, String externalId, String linkedBy, Instant consentAt,
                               Instant createdAt, boolean unlinkable) {
    }

    public record Overview(CustomerData customer, List<IdentityData> identities, boolean hasSkinProfile,
                           int conversations, int messages, int orders, List<ConsentLog.Entry> consents) {
    }

    public record MessageData(String direction, String text, Instant at) {
    }

    public record ConversationData(Long id, String channel, Instant startedAt, Instant lastMessageAt,
                                   List<MessageData> messages) {
    }

    public record OrderLineData(String sku, String productName, long unitPrice, int quantity, long lineTotal) {
    }

    /** Người nhận của đơn sàn (V33): tên, SĐT đã che, tỉnh, quận. Đơn web: null. */
    public record RecipientData(String name, String phone, String province, String district) {
    }

    public record OrderData(Long id, String channel, String externalOrderId, String status, long totalAmount,
                            Instant createdAt, RecipientData recipient, List<OrderLineData> items) {
    }

    /**
     * Gợi ý liên kết hub đã đưa cho khách (US-37) và quyết định của khách. Không có mã / đơn của người mua sàn được gợi
     * ý: gợi ý bị từ chối có thể là người khác (decisions #71).
     */
    public record LinkSuggestionData(String channel, double score, List<String> reasons, String status,
                                     Instant createdAt, Instant decidedAt) {
    }

    public record Export(Instant exportedAt, CustomerData customer, List<IdentityData> identities,
                         SkinProfileView skinProfile, List<ConversationData> conversations, List<OrderData> orders,
                         List<LinkSuggestionData> linkSuggestions, List<ConsentLog.Entry> consents,
                         List<ReminderData> reminders) {
    }

    /** Nhắc mua lại / hạn dùng đã tạo cho khách (US-39), kể cả nhắc đã bỏ qua. */
    public record ReminderData(String kind, String sku, LocalDate eventOn, LocalDate dueOn, Instant dismissedAt) {
    }

    public record Erased(int conversations, int ordersAnonymized, int identities) {
    }

    private final CustomerRepository customers;
    private final ChannelIdentityRepository identities;
    private final SkinProfileRepository profiles;
    private final ProfileReadCache profileCache;
    private final ConsentLog consents;
    private final JdbcTemplate jdbc;
    private final IdentityUnlinker unlinker;
    private final Clock clock = Clock.systemUTC();
    @PersistenceContext
    private EntityManager em;

    public PersonalDataService(CustomerRepository customers, ChannelIdentityRepository identities,
                               SkinProfileRepository profiles, ConsentLog consents, JdbcTemplate jdbc,
                               IdentityUnlinker unlinker, ProfileReadCache profileCache) {
        this.profileCache = profileCache;
        this.unlinker = unlinker;
        this.customers = customers;
        this.identities = identities;
        this.profiles = profiles;
        this.consents = consents;
        this.jdbc = jdbc;
    }

    // ---------- xem, tải về ----------

    @Transactional(readOnly = true)
    public Overview overview(long customerId) {
        Customer c = require(customerId);
        int conversations = count("SELECT count(*) FROM conversation cv WHERE " + CONVERSATIONS_OF, customerId);
        int messages = count("SELECT count(*) FROM conversation_message m JOIN conversation cv ON cv.id = m.conversation_id "
                + "WHERE " + CONVERSATIONS_OF, customerId);
        int orders = count("SELECT count(*) FROM customer_order o WHERE " + ORDERS_OF, customerId);
        return new Overview(customerData(c), identityData(customerId), profiles.existsById(customerId), conversations,
                messages, orders, consents.history(customerId));
    }

    @Transactional(readOnly = true)
    public Export export(long customerId) {
        Customer c = require(customerId);
        SkinProfileView profile = profiles.findById(customerId).map(SkinProfileView::of).orElse(null);
        return new Export(clock.instant(), customerData(c), identityData(customerId), profile,
                conversations(customerId), orders(customerId), linkSuggestions(customerId), consents.history(customerId),
                reminders(customerId));
    }

    private List<ReminderData> reminders(long customerId) {
        return jdbc.query("SELECT r.kind, p.sku, r.event_on, r.due_on, r.dismissed_at FROM purchase_reminder r "
                        + "JOIN product p ON p.id = r.product_id WHERE r.customer_id = ? ORDER BY r.event_on, r.id",
                (rs, i) -> new ReminderData(rs.getString(1), rs.getString(2), rs.getDate(3).toLocalDate(),
                        rs.getDate(4).toLocalDate(),
                        rs.getObject(5) == null ? null : rs.getObject(5, OffsetDateTime.class).toInstant()),
                customerId);
    }

    // ---------- tách liên kết ----------

    /** Gỡ 1 danh tính sàn khỏi khách. Danh tính WEB chính là tài khoản: muốn gỡ thì xoá tài khoản. */
    @Transactional
    public void unlink(long customerId, long identityId) {
        require(customerId);
        ChannelIdentity identity = identities.findById(identityId)
                .filter(i -> i.getCustomer() != null && Objects.equals(i.getCustomer().getId(), customerId))
                .orElseThrow(() -> new IdentityNotFound(identityId));
        if (identity.getChannel() == ChannelType.WEB) {
            throw new WebIdentityNotUnlinkable();
        }
        // Hội thoại của danh tính này không còn thuộc khách; đơn sàn tự ẩn vì tra lúc đọc (decisions #52).
        unlinker.unlink(identity, clock.instant());
        log.info("Khách {} gỡ liên kết danh tính {} ({})", customerId, identityId, identity.getChannel());
    }

    // ---------- xoá ----------

    /** Xoá tài khoản. {@code confirmEmail} phải trùng email tài khoản (bước xác nhận thứ 2 của UC-12). */
    @Transactional
    public Erased erase(long customerId, String confirmEmail) {
        Customer c = require(customerId);
        profileCache.evict(customerId); // T-58.1: hồ sơ đã nhớ của khách bị xoá cùng tài khoản
        if (confirmEmail == null || c.getEmail() == null || !c.getEmail().equalsIgnoreCase(confirmEmail.trim())) {
            throw new ConfirmationMismatch();
        }
        em.flush(); // phần còn lại ghi bằng SQL: đẩy thay đổi JPA (nếu có) xuống trước
        Instant now = clock.instant();
        String email = c.getEmail();
        List<ChannelIdentity> linked = identities.findByCustomerId(customerId);

        // Rút mọi consent đang có, trước khi dòng customer (nơi giữ mã ẩn danh) bị xoá.
        consents.record(customerId, ConsentLog.Type.PERSONAL_DATA, ConsentLog.Action.WITHDRAWN, now);
        for (ChannelIdentity i : linked) {
            if (i.getChannel() != ChannelType.WEB && i.getConsentAt() != null) {
                consents.record(customerId, ConsentLog.Type.CHANNEL_LINK, ConsentLog.Action.WITHDRAWN, now);
            }
        }
        if (Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT reminder_consent_at IS NOT NULL FROM customer WHERE id = ?", Boolean.class, customerId))) {
            consents.record(customerId, ConsentLog.Type.REMINDER, ConsentLog.Action.WITHDRAWN, now);
        }
        if (profiles.existsById(customerId)) {
            consents.record(customerId, ConsentLog.Type.HEALTH_DATA, ConsentLog.Action.WITHDRAWN, now);
        }

        int conversations = jdbc.update("DELETE FROM conversation cv WHERE " + CONVERSATIONS_OF, customerId, customerId);
        // Đơn giữ cho thống kê, bỏ mọi thứ nối về người: đơn sàn trước (cần danh tính để tìm), rồi đơn web.
        int orders = jdbc.update("UPDATE customer_order o SET buyer_external_id = NULL, recipient_name = NULL, "
                + "recipient_phone = NULL, recipient_province = NULL, recipient_district = NULL WHERE o.channel_code <> 'WEB' "
                + "AND EXISTS (SELECT 1 FROM channel_identity ci WHERE ci.customer_id = ? AND ci.channel = o.channel_code "
                + "AND ci.external_id = o.buyer_external_id)", customerId);
        orders += jdbc.update("UPDATE customer_order SET customer_id = NULL WHERE customer_id = ?", customerId);
        jdbc.update("DELETE FROM link_code_attempt a USING channel_identity ci WHERE ci.customer_id = ? "
                + "AND ci.channel = a.channel AND ci.external_id = a.external_id", customerId);
        jdbc.update("DELETE FROM otp_challenge WHERE email = ?", email);
        int removed = jdbc.update("DELETE FROM channel_identity WHERE customer_id = ?", customerId);
        // skin_profile (+ bảng con), link_code: ON DELETE CASCADE.
        jdbc.update("DELETE FROM customer WHERE id = ?", customerId);
        em.clear(); // entity khách, danh tính đã nạp không còn trong DB
        log.info("Đã xoá dữ liệu khách {}: {} hội thoại, {} đơn ẩn danh, {} danh tính", customerId, conversations, orders,
                removed);
        return new Erased(conversations, orders, removed);
    }

    // ---------- đọc ----------

    private Customer require(long customerId) {
        return customers.findById(customerId).orElseThrow(() -> new CustomerNotFound(customerId));
    }

    private int count(String sql, long customerId) {
        Integer n = jdbc.queryForObject(sql, Integer.class, customerId, customerId);
        return n == null ? 0 : n;
    }

    private static CustomerData customerData(Customer c) {
        return new CustomerData(c.getId(), c.getEmail(), c.getDisplayName(), c.getPhone(), c.getCreatedAt());
    }

    private List<IdentityData> identityData(long customerId) {
        return identities.findByCustomerId(customerId).stream()
                .sorted(Comparator.comparing(ChannelIdentity::getId))
                .map(i -> new IdentityData(i.getId(), i.getChannel().name(), i.getExternalId(),
                        i.getLinkedBy() == null ? null : i.getLinkedBy().name(), i.getConsentAt(), i.getCreatedAt(),
                        i.getChannel() != ChannelType.WEB))
                .toList();
    }

    private List<LinkSuggestionData> linkSuggestions(long customerId) {
        return jdbc.query("SELECT channel, score, reasons, status, created_at, decided_at FROM link_suggestion "
                + "WHERE customer_id = ? ORDER BY created_at, id", (rs, i) -> new LinkSuggestionData(rs.getString("channel"),
                rs.getBigDecimal("score").doubleValue(), reasonList(rs.getString("reasons")), rs.getString("status"),
                instant(rs, "created_at"), instant(rs, "decided_at")), customerId);
    }

    private static List<String> reasonList(String reasons) {
        return reasons == null || reasons.isBlank() ? List.of() : List.of(reasons.split(","));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime t = rs.getObject(column, OffsetDateTime.class);
        return t == null ? null : t.toInstant();
    }

    private List<ConversationData> conversations(long customerId) {
        Map<Long, ConversationData> byId = new LinkedHashMap<>();
        jdbc.query("SELECT cv.id, cv.channel, cv.started_at, cv.last_message_at FROM conversation cv WHERE "
                + CONVERSATIONS_OF + " ORDER BY cv.started_at, cv.id", rs -> {
            long id = rs.getLong("id");
            byId.put(id, new ConversationData(id, rs.getString("channel"), instant(rs, "started_at"),
                    instant(rs, "last_message_at"), new ArrayList<>()));
        }, customerId, customerId);
        if (byId.isEmpty()) {
            return List.of();
        }
        // Câu bot: chỉ câu khách thực nhận (text = finalText); câu bị chặn và câu gốc trước policy là dữ liệu nội bộ.
        jdbc.query("SELECT m.conversation_id, m.direction, m.text, m.created_at FROM conversation_message m "
                + "JOIN conversation cv ON cv.id = m.conversation_id WHERE " + CONVERSATIONS_OF
                + " AND NOT (m.direction = 'OUT' AND m.blocked) ORDER BY m.conversation_id, m.created_at, m.id", rs -> {
            ConversationData conv = byId.get(rs.getLong("conversation_id"));
            conv.messages().add(new MessageData(rs.getString("direction"), rs.getString("text"), instant(rs, "created_at")));
        }, customerId, customerId);
        return List.copyOf(byId.values());
    }

    private List<OrderData> orders(long customerId) {
        Map<Long, OrderData> byId = new LinkedHashMap<>();
        jdbc.query("SELECT o.id, o.channel_code, o.external_order_id, o.status, o.total_amount, o.created_at, "
                + "o.recipient_name, o.recipient_phone, o.recipient_province, o.recipient_district "
                + "FROM customer_order o WHERE " + ORDERS_OF + " ORDER BY o.created_at, o.id", rs -> {
            long id = rs.getLong("id");
            RecipientData recipient = new RecipientData(rs.getString("recipient_name"), rs.getString("recipient_phone"),
                    rs.getString("recipient_province"), rs.getString("recipient_district"));
            boolean none = recipient.name() == null && recipient.phone() == null && recipient.province() == null
                    && recipient.district() == null;
            byId.put(id, new OrderData(id, rs.getString("channel_code"), rs.getString("external_order_id"),
                    rs.getString("status"), rs.getLong("total_amount"), instant(rs, "created_at"),
                    none ? null : recipient, new ArrayList<>()));
        }, customerId, customerId);
        if (byId.isEmpty()) {
            return List.of();
        }
        jdbc.query("SELECT i.order_id, i.sku, i.product_name, i.unit_price, i.quantity, i.line_total "
                + "FROM customer_order_item i JOIN customer_order o ON o.id = i.order_id WHERE " + ORDERS_OF
                + " ORDER BY i.order_id, i.line_no", rs -> {
            byId.get(rs.getLong("order_id")).items().add(new OrderLineData(rs.getString("sku"),
                    rs.getString("product_name"), rs.getLong("unit_price"), rs.getInt("quantity"), rs.getLong("line_total")));
        }, customerId, customerId);
        return List.copyOf(byId.values());
    }

    // ---------- lỗi ----------

    public static class CustomerNotFound extends RuntimeException {
        public CustomerNotFound(long id) {
            super("Không có khách " + id);
        }
    }

    public static class IdentityNotFound extends RuntimeException {
        public IdentityNotFound(long id) {
            super("Không có danh tính " + id + " trong tài khoản này");
        }
    }

    public static class WebIdentityNotUnlinkable extends RuntimeException {
        public WebIdentityNotUnlinkable() {
            super("Danh tính web là tài khoản đăng nhập. Muốn gỡ thì xoá tài khoản");
        }
    }

    public static class ConfirmationMismatch extends RuntimeException {
        public ConfirmationMismatch() {
            super("Email xác nhận không khớp tài khoản");
        }
    }
}
