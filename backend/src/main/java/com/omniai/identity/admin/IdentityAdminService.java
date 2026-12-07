package com.omniai.identity.admin;

import com.omniai.common.ChannelType;
import com.omniai.customer.ChannelIdentity;
import com.omniai.customer.ChannelIdentityRepository;
import com.omniai.identity.IdentityUnlinker;
import com.omniai.identity.LinkSuggestionService;
import com.omniai.identity.match.IdentityProfile;
import com.omniai.identity.match.IdentityProfiles;
import com.omniai.identity.match.IdentityProfiles.Buyer;
import com.omniai.order.MarketplaceOrder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Admin duyệt gộp / tách danh tính (US-38, SRS UC-23, decisions #90). Admin <b>không gắn liên kết thay khách</b>
 * (C-01, NFR-07):
 * <ul>
 *   <li><b>Duyệt</b> gợi ý: đánh dấu shop đã kiểm ({@code review = APPROVED}); khách vẫn phải tự xác nhận trên thẻ gợi ý
 *       (US-37), thẻ hiện "shop đã kiểm tra".</li>
 *   <li><b>Bác</b> gợi ý: {@code review = REJECTED}, khách không còn thấy và không xác nhận được nữa.</li>
 *   <li><b>Tách</b> liên kết sai: gỡ danh tính sàn khỏi khách ngay ({@link IdentityUnlinker}, cùng đường với khách tự
 *       gỡ), rồi bác cặp (khách, người mua) đó để hub không gợi ý lại.</li>
 * </ul>
 * Mọi thao tác ghi {@code identity_audit} (V36) với người làm, trạng thái trước / sau và ghi chú.
 */
@Service
public class IdentityAdminService {

    private static final Logger log = LoggerFactory.getLogger(IdentityAdminService.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    static final int MAX_NOTE = 500;
    static final int MAX_SEARCH = 20;

    /** Bộ lọc hàng gợi ý của admin. */
    public enum View {
        /** Khách chưa trả lời, admin chưa xem. */
        TO_REVIEW("s.status = 'PENDING' AND s.review IS NULL"),
        /** Admin đã duyệt, chờ khách xác nhận. */
        APPROVED("s.status = 'PENDING' AND s.review = 'APPROVED'"),
        /** Admin đã bác (gồm cặp bị tách). */
        REJECTED("s.review = 'REJECTED'"),
        /** Khách đã xác nhận hoặc từ chối. */
        DECIDED("s.status <> 'PENDING'"),
        ALL("TRUE");

        final String where;

        View(String where) {
            this.where = where;
        }
    }

    public enum Action { APPROVE_SUGGESTION, REJECT_SUGGESTION, UNLINK }

    public record CustomerRef(long id, String email, String displayName) {
    }

    /** 1 gợi ý trong hàng duyệt. {@code status} là quyết định của khách, {@code review} là của admin. */
    public record SuggestionRow(long id, CustomerRef customer, ChannelType channel, String buyerExternalId,
                                double score, List<String> reasons, String status, String review, String reviewedBy,
                                Instant reviewedAt, Instant createdAt, Instant decidedAt, int orderCount,
                                Instant lastOrderAt) {
    }

    /** Hồ sơ để admin so 2 phía. SĐT đã che, chỉ còn 3 số cuối; {@code externalId} null với hồ sơ web. */
    public record ProfileView(ChannelType channel, String externalId, String name, String phone, String email,
                              String province, String district, List<String> skus) {
    }

    /** {@code customerSide}: hồ sơ web + từng người mua sàn khách đang gắn (các mốc hub đã so). */
    public record SuggestionDetail(SuggestionRow suggestion, List<ProfileView> customerSide, ProfileView buyerSide) {
    }

    public record CustomerSummary(long id, String email, String displayName, Instant createdAt, int linkedIdentities,
                                  int pendingSuggestions) {
    }

    public record IdentityRow(long id, ChannelType channel, String externalId, String linkedBy, Double confidence,
                              Instant consentAt, Instant createdAt, int orderCount, int conversationCount) {
    }

    public record CustomerDetail(CustomerSummary customer, List<IdentityRow> identities, List<SuggestionRow> suggestions) {
    }

    public record AuditRow(long id, String actor, Action action, Long customerId, String customerEmail,
                           ChannelType channel, String buyerExternalId, Long suggestionId, Map<String, Object> before,
                           Map<String, Object> after, String note, Instant createdAt) {
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final ChannelIdentityRepository identities;
    private final IdentityUnlinker unlinker;
    private final IdentityProfiles profiles;
    private final LinkSuggestionService suggestions;
    private final Clock clock;

    public IdentityAdminService(NamedParameterJdbcTemplate jdbc, ChannelIdentityRepository identities,
                                IdentityUnlinker unlinker, IdentityProfiles profiles,
                                LinkSuggestionService suggestions, Clock clock) {
        this.jdbc = jdbc;
        this.identities = identities;
        this.unlinker = unlinker;
        this.profiles = profiles;
        this.suggestions = suggestions;
        this.clock = clock;
    }

    // ---------- gợi ý ----------

    private static final String SUGGESTION_SELECT = """
            SELECT s.id, s.customer_id, c.email, c.display_name, s.channel, s.buyer_external_id, s.score, s.reasons,
                   s.status, s.review, s.reviewed_by, s.reviewed_at, s.created_at, s.decided_at,
                   (SELECT count(*) FROM customer_order o
                     WHERE o.channel_code = s.channel AND o.buyer_external_id = s.buyer_external_id) AS orders,
                   (SELECT max(o.created_at) FROM customer_order o
                     WHERE o.channel_code = s.channel AND o.buyer_external_id = s.buyer_external_id) AS last_order_at
            FROM link_suggestion s JOIN customer c ON c.id = s.customer_id
            """;

    /** Hàng gợi ý của mọi khách, điểm cao trước. */
    @Transactional(readOnly = true)
    public Page<SuggestionRow> suggestions(View view, ChannelType channel, int page, int size) {
        String where = " WHERE " + view.where + (channel == null ? "" : " AND s.channel = :channel");
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("channel", channel == null ? null : channel.name())
                .addValue("limit", size).addValue("offset", (long) page * size);
        long total = jdbc.queryForObject("SELECT count(*) FROM link_suggestion s" + where, p, Long.class);
        List<SuggestionRow> rows = jdbc.query(SUGGESTION_SELECT + where
                + " ORDER BY s.score DESC, s.created_at DESC, s.id DESC LIMIT :limit OFFSET :offset", p, this::suggestionRow);
        return new PageImpl<>(rows, PageRequest.of(page, size), total);
    }

    @Transactional(readOnly = true)
    public SuggestionDetail suggestion(long id) {
        SuggestionRow row = findSuggestion(id, false);
        List<ProfileView> customerSide = new ArrayList<>();
        profiles.webCustomer(row.customer().id()).ifPresent(p -> customerSide.add(view(p, null)));
        for (Buyer b : profiles.linkedBuyers(row.customer().id())) {
            profiles.marketplaceBuyer(b.channel(), b.externalId()).ifPresent(p -> customerSide.add(view(p, b.externalId())));
        }
        ProfileView buyer = profiles.marketplaceBuyer(row.channel(), row.buyerExternalId())
                .map(p -> view(p, row.buyerExternalId())).orElse(null);
        return new SuggestionDetail(row, customerSide, buyer);
    }

    @Transactional
    public SuggestionRow approve(long id, String actor, String note) {
        return review(id, actor, note, "APPROVED", Action.APPROVE_SUGGESTION);
    }

    @Transactional
    public SuggestionRow reject(long id, String actor, String note) {
        return review(id, actor, note, "REJECTED", Action.REJECT_SUGGESTION);
    }

    private SuggestionRow review(long id, String actor, String note, String review, Action action) {
        SuggestionRow before = findSuggestion(id, true);
        if (!"PENDING".equals(before.status())) {
            throw new AdminIdentityErrors.SuggestionDecided("Khách đã " + ("CONFIRMED".equals(before.status())
                    ? "xác nhận" : "từ chối") + " gợi ý này");
        }
        if (before.review() != null) {
            throw new AdminIdentityErrors.SuggestionDecided("Gợi ý đã được " + before.reviewedBy() + " "
                    + ("APPROVED".equals(before.review()) ? "duyệt" : "bác"));
        }
        Instant now = clock.instant();
        jdbc.update("UPDATE link_suggestion SET review = :review, reviewed_by = :actor, reviewed_at = :now WHERE id = :id",
                new MapSqlParameterSource().addValue("review", review).addValue("actor", actor)
                        .addValue("now", utc(now)).addValue("id", id));
        audit(actor, action, before.customer().id(), before.channel(), before.buyerExternalId(), id,
                state("review", null), state("review", review), note, now);
        log.info("Admin {} {} gợi ý liên kết {} (khách {}, {})", actor, review, id, before.customer().id(), before.channel());
        return findSuggestion(id, false);
    }

    // ---------- khách ----------

    /** Tìm khách theo email, tên hoặc id. */
    @Transactional(readOnly = true)
    public List<CustomerSummary> searchCustomers(String q) {
        String term = q == null ? "" : q.trim();
        if (term.isEmpty()) {
            return List.of();
        }
        Long id = term.matches("\\d{1,18}") ? Long.parseLong(term) : null;
        return jdbc.query(CUSTOMER_SELECT + """
                        WHERE c.id = :id OR lower(c.email) LIKE :like OR lower(c.display_name) LIKE :like
                        ORDER BY c.id LIMIT :limit""",
                new MapSqlParameterSource().addValue("id", id).addValue("limit", MAX_SEARCH)
                        .addValue("like", "%" + escapeLike(term.toLowerCase(Locale.ROOT)) + "%"),
                IdentityAdminService::customerSummary);
    }

    @Transactional(readOnly = true)
    public CustomerDetail customer(long customerId) {
        CustomerSummary summary = jdbc.query(CUSTOMER_SELECT + " WHERE c.id = :id",
                        new MapSqlParameterSource("id", customerId), IdentityAdminService::customerSummary)
                .stream().findFirst().orElseThrow(() -> new AdminIdentityErrors.NotFound("Không có khách " + customerId));
        List<IdentityRow> ids = jdbc.query("""
                SELECT ci.id, ci.channel, ci.external_id, ci.linked_by, ci.confidence, ci.consent_at, ci.created_at,
                       (SELECT count(*) FROM customer_order o
                         WHERE ci.channel <> 'WEB' AND o.channel_code = ci.channel
                           AND o.buyer_external_id = ci.external_id) AS orders,
                       (SELECT count(*) FROM conversation cv
                         WHERE cv.channel = ci.channel AND cv.channel_user_id = ci.external_id) AS conversations
                FROM channel_identity ci WHERE ci.customer_id = :id ORDER BY ci.id""",
                new MapSqlParameterSource("id", customerId), (rs, i) -> new IdentityRow(rs.getLong(1),
                        ChannelType.valueOf(rs.getString(2)), rs.getString(3), rs.getString(4),
                        (Double) rs.getObject(5, Double.class), instant(rs, 6), instant(rs, 7), rs.getInt(8),
                        rs.getInt(9)));
        List<SuggestionRow> rows = jdbc.query(SUGGESTION_SELECT
                        + " WHERE s.customer_id = :id ORDER BY s.created_at DESC, s.id DESC",
                new MapSqlParameterSource("id", customerId), this::suggestionRow);
        return new CustomerDetail(summary, ids, rows);
    }

    /** Cho hub tính gợi ý của 1 khách ngay (bình thường chỉ tính khi khách mở trang liên kết). */
    @Transactional
    public CustomerDetail scan(long customerId) {
        customer(customerId); // 404 trước khi tính
        suggestions.list(customerId);
        return customer(customerId);
    }

    // ---------- tách ----------

    @Transactional
    public AuditRow unlink(long identityId, String actor, String note) {
        ChannelIdentity identity = identities.findById(identityId)
                .orElseThrow(() -> new AdminIdentityErrors.NotFound("Không có danh tính " + identityId));
        if (identity.getChannel() == ChannelType.WEB) {
            throw new AdminIdentityErrors.WebIdentity();
        }
        if (identity.getCustomer() == null) {
            throw new AdminIdentityErrors.NotLinked();
        }
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("customerId", identity.getCustomer().getId());
        before.put("linkedBy", identity.getLinkedBy() == null ? null : identity.getLinkedBy().name());
        before.put("confidence", identity.getConfidence());
        before.put("consentAt", identity.getConsentAt() == null ? null : identity.getConsentAt().toString());
        Instant now = clock.instant();
        long customerId = unlinker.unlink(identity, now);
        // Không gợi ý lại cặp này cho khách (admin đã xác định là khác người).
        Long suggestionId = jdbc.queryForObject("""
                INSERT INTO link_suggestion (customer_id, channel, buyer_external_id, score, review, reviewed_by,
                                             reviewed_at, created_at)
                VALUES (:customer, :channel, :buyer, 0, 'REJECTED', :actor, :now, :now)
                ON CONFLICT (customer_id, channel, buyer_external_id)
                    DO UPDATE SET review = 'REJECTED', reviewed_by = :actor, reviewed_at = :now
                RETURNING id""", new MapSqlParameterSource().addValue("customer", customerId)
                .addValue("channel", identity.getChannel().name()).addValue("buyer", identity.getExternalId())
                .addValue("actor", actor).addValue("now", utc(now)), Long.class);
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("customerId", null);
        long auditId = audit(actor, Action.UNLINK, customerId, identity.getChannel(), identity.getExternalId(),
                suggestionId, before, after, note, now);
        log.info("Admin {} tách danh tính {} ({}) khỏi khách {}", actor, identityId, identity.getChannel(), customerId);
        return findAudit(auditId);
    }

    // ---------- nhật ký ----------

    @Transactional(readOnly = true)
    public Page<AuditRow> audit(Long customerId, int page, int size) {
        String where = customerId == null ? "" : " WHERE a.customer_id = :customer";
        MapSqlParameterSource p = new MapSqlParameterSource().addValue("customer", customerId)
                .addValue("limit", size).addValue("offset", (long) page * size);
        long total = jdbc.queryForObject("SELECT count(*) FROM identity_audit a" + where, p, Long.class);
        List<AuditRow> rows = jdbc.query(AUDIT_SELECT + where
                + " ORDER BY a.created_at DESC, a.id DESC LIMIT :limit OFFSET :offset", p, IdentityAdminService::auditRow);
        return new PageImpl<>(rows, PageRequest.of(page, size), total);
    }

    // ---------- nội bộ ----------

    private static final String CUSTOMER_SELECT = """
            SELECT c.id, c.email, c.display_name, c.created_at,
                   (SELECT count(*) FROM channel_identity ci WHERE ci.customer_id = c.id AND ci.channel <> 'WEB') AS linked,
                   (SELECT count(*) FROM link_suggestion s
                     WHERE s.customer_id = c.id AND s.status = 'PENDING' AND s.review IS DISTINCT FROM 'REJECTED') AS pending
            FROM customer c
            """;

    private static final String AUDIT_SELECT = """
            SELECT a.id, a.actor, a.action, a.customer_id, c.email, a.channel, a.buyer_external_id, a.suggestion_id,
                   a.before_state::text, a.after_state::text, a.note, a.created_at
            FROM identity_audit a LEFT JOIN customer c ON c.id = a.customer_id
            """;

    private SuggestionRow findSuggestion(long id, boolean lock) {
        String sql = lock
                ? "SELECT id FROM link_suggestion WHERE id = :id FOR UPDATE"
                : "SELECT id FROM link_suggestion WHERE id = :id";
        if (jdbc.queryForList(sql, new MapSqlParameterSource("id", id), Long.class).isEmpty()) {
            throw new AdminIdentityErrors.NotFound("Không có gợi ý " + id);
        }
        return jdbc.query(SUGGESTION_SELECT + " WHERE s.id = :id", new MapSqlParameterSource("id", id),
                this::suggestionRow).getFirst();
    }

    private AuditRow findAudit(long id) {
        return jdbc.query(AUDIT_SELECT + " WHERE a.id = :id", new MapSqlParameterSource("id", id),
                IdentityAdminService::auditRow).getFirst();
    }

    private long audit(String actor, Action action, long customerId, ChannelType channel, String buyer,
                       Long suggestionId, Map<String, Object> before, Map<String, Object> after, String note,
                       Instant at) {
        return jdbc.queryForObject("""
                INSERT INTO identity_audit (actor, action, customer_id, channel, buyer_external_id, suggestion_id,
                                            before_state, after_state, note, created_at)
                VALUES (:actor, :action, :customer, :channel, :buyer, :suggestion, CAST(:before AS jsonb),
                        CAST(:after AS jsonb), :note, :at)
                RETURNING id""", new MapSqlParameterSource().addValue("actor", actor).addValue("action", action.name())
                .addValue("customer", customerId).addValue("channel", channel.name()).addValue("buyer", buyer)
                .addValue("suggestion", suggestionId).addValue("before", JSON.writeValueAsString(before))
                .addValue("after", JSON.writeValueAsString(after)).addValue("note", cleanNote(note))
                .addValue("at", utc(at)), Long.class);
    }

    private SuggestionRow suggestionRow(ResultSet rs, int i) throws SQLException {
        String reasons = rs.getString("reasons");
        BigDecimal score = rs.getBigDecimal("score");
        return new SuggestionRow(rs.getLong("id"),
                new CustomerRef(rs.getLong("customer_id"), rs.getString("email"), rs.getString("display_name")),
                ChannelType.valueOf(rs.getString("channel")), rs.getString("buyer_external_id"), score.doubleValue(),
                reasons == null || reasons.isBlank() ? List.of() : Arrays.asList(reasons.split(",")),
                rs.getString("status"), rs.getString("review"), rs.getString("reviewed_by"), instant(rs, "reviewed_at"),
                instant(rs, "created_at"), instant(rs, "decided_at"), rs.getInt("orders"), instant(rs, "last_order_at"));
    }

    private static CustomerSummary customerSummary(ResultSet rs, int i) throws SQLException {
        return new CustomerSummary(rs.getLong(1), rs.getString(2), rs.getString(3), instant(rs, 4), rs.getInt(5),
                rs.getInt(6));
    }

    @SuppressWarnings("unchecked")
    private static AuditRow auditRow(ResultSet rs, int i) throws SQLException {
        String before = rs.getString(9);
        String after = rs.getString(10);
        return new AuditRow(rs.getLong(1), rs.getString(2), Action.valueOf(rs.getString(3)),
                (Long) rs.getObject(4, Long.class), rs.getString(5), ChannelType.valueOf(rs.getString(6)),
                rs.getString(7), (Long) rs.getObject(8, Long.class),
                before == null ? null : JSON.readValue(before, Map.class),
                after == null ? null : JSON.readValue(after, Map.class), rs.getString(11), instant(rs, 12));
    }

    private static ProfileView view(IdentityProfile p, String externalId) {
        // SĐT web lưu đầy đủ: che như người nhận đơn sàn (V33) để admin chỉ so 3 số cuối.
        String phone = p.phone() == null ? null : new MarketplaceOrder.Recipient(null, p.phone(), null, null).phone();
        return new ProfileView(p.channel(), externalId, p.name(), phone, p.email(), p.province(), p.district(),
                List.copyOf(p.skus()));
    }

    private static Map<String, Object> state(String key, Object value) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put(key, value);
        return m;
    }

    private static String cleanNote(String note) {
        if (note == null || note.isBlank()) {
            return null;
        }
        String n = note.trim();
        return n.length() > MAX_NOTE ? n.substring(0, MAX_NOTE) : n;
    }

    private static String escapeLike(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static OffsetDateTime utc(Instant at) {
        return OffsetDateTime.ofInstant(at, ZoneOffset.UTC);
    }

    private static Instant instant(ResultSet rs, int col) throws SQLException {
        return Optional.ofNullable(rs.getObject(col, OffsetDateTime.class)).map(OffsetDateTime::toInstant).orElse(null);
    }

    private static Instant instant(ResultSet rs, String col) throws SQLException {
        return Optional.ofNullable(rs.getObject(col, OffsetDateTime.class)).map(OffsetDateTime::toInstant).orElse(null);
    }
}
