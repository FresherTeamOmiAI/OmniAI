package com.omniai.identity;

import com.omniai.common.ChannelType;
import com.omniai.customer.ChannelIdentity;
import com.omniai.customer.ChannelIdentityRepository;
import com.omniai.customer.ConsentLog;
import com.omniai.customer.Customer;
import com.omniai.customer.CustomerRepository;
import com.omniai.identity.LinkErrors.CustomerGone;
import com.omniai.identity.LinkErrors.IdentityAlreadyLinked;
import com.omniai.identity.LinkErrors.LinkRequestNotFound;
import com.omniai.identity.LinkErrors.SuggestionStale;
import com.omniai.identity.match.IdentityProfile;
import com.omniai.identity.match.IdentityProfiles;
import com.omniai.identity.match.IdentityProfiles.Buyer;
import com.omniai.identity.match.IdentitySimilarity;
import com.omniai.order.MarketplaceOrder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Gợi ý liên kết xác suất cho khách đã đăng nhập web (US-37, T-37.4, SRS UC-11, decisions #71): "có phải bạn cũng mua
 * ở X?". Khách xác nhận thì mới gắn danh tính sàn; hub <b>không bao giờ tự gộp</b>.
 * <ul>
 *   <li><b>Mốc</b> để so: hồ sơ web của khách và từng người mua sàn khách đã liên kết (mã OMNI, mã đơn, gợi ý đã xác
 *       nhận), mỗi mốc cộng thêm SKU đơn web. Khách web chỉ có email nên chưa liên kết sàn nào thì gần như không có
 *       gợi ý.</li>
 *   <li><b>Ứng viên</b>: người mua sàn chưa gắn khách nào, có đơn mà người nhận trùng đuôi SĐT hoặc trùng tên với 1
 *       mốc (chặn sớm bằng SQL, tối đa {@link #MAX_CANDIDATES}), khách chưa từng từ chối / xác nhận. Điểm = điểm cao
 *       nhất so với các mốc ({@link IdentitySimilarity}); đạt ngưỡng mới gợi ý.</li>
 *   <li>Gợi ý lưu ở {@code link_suggestion} (V34) để có id cho xác nhận / từ chối mà không lộ mã người mua sàn, và
 *       làm log quyết định. Web chỉ thấy kênh, số đơn, ngày đơn gần nhất, điểm, lý do; không thấy tên / SĐT người
 *       nhận (gợi ý có thể sai người).</li>
 *   <li>Xác nhận thì tính lại điểm, vẫn đạt mới gắn ({@code linked_by = PROBABILISTIC_CONFIRMED},
 *       {@code confidence} = điểm), ghi consent, phát {@link ChannelIdentityLinked} như các cách liên kết khác.</li>
 * </ul>
 */
@Service
public class LinkSuggestionService {

    private static final Logger log = LoggerFactory.getLogger(LinkSuggestionService.class);

    static final int MAX_CANDIDATES = 200;
    static final String PENDING = "PENDING";
    static final String CONFIRMED = "CONFIRMED";
    static final String REJECTED = "REJECTED";

    /**
     * 1 gợi ý cho web.
     *
     * @param reasons  mã bằng chứng làm tăng điểm ({@code NAME_SAME}, {@code PHONE_TAIL_SAME}, {@code DISTRICT_SAME},
     *                 {@code SKU_SHARED}...), để web giải thích vì sao gợi ý
     * @param reviewed shop đã kiểm và duyệt gợi ý này (US-38); khách vẫn phải tự xác nhận
     */
    public record SuggestionView(long id, ChannelType channel, int orderCount, Instant lastOrderAt, double score,
                                 List<String> reasons, boolean reviewed) {
    }

    private record Upserted(long id, boolean reviewed) {
    }

    private record Scored(Buyer buyer, IdentitySimilarity.Match match) {
    }

    private final IdentityProfiles profiles;
    private final IdentitySimilarity similarity = new IdentitySimilarity();
    private final CustomerRepository customers;
    private final ChannelIdentityRepository identities;
    private final ConsentLog consents;
    private final ApplicationEventPublisher events;
    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    public LinkSuggestionService(IdentityProfiles profiles, CustomerRepository customers,
                                 ChannelIdentityRepository identities, ConsentLog consents,
                                 ApplicationEventPublisher events, NamedParameterJdbcTemplate jdbc, Clock clock) {
        this.profiles = profiles;
        this.customers = customers;
        this.identities = identities;
        this.consents = consents;
        this.events = events;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Gợi ý đang chờ khách trả lời, điểm cao trước. Chỉ ghi {@code link_suggestion}, không đụng {@code channel_identity}. */
    @Transactional
    public List<SuggestionView> list(long customerId) {
        if (!customers.existsById(customerId)) {
            throw new CustomerGone();
        }
        List<IdentityProfile> anchors = anchors(customerId);
        Set<String> phones = new HashSet<>();
        Set<String> names = new HashSet<>();
        for (IdentityProfile a : anchors) {
            // Chuẩn hoá như lúc lưu người nhận (V33): SĐT về *******456, tên bỏ khoảng trắng thừa.
            MarketplaceOrder.Recipient r = new MarketplaceOrder.Recipient(a.name(), a.phone(), null, null);
            if (r.phone() != null) {
                phones.add(r.phone());
            }
            if (r.name() != null) {
                names.add(r.name().toLowerCase(Locale.ROOT));
            }
        }
        if (phones.isEmpty() && names.isEmpty()) {
            return List.of();
        }
        List<SuggestionView> out = new ArrayList<>();
        for (Map<String, Object> c : candidates(customerId, phones, names)) {
            Buyer buyer = new Buyer(ChannelType.valueOf((String) c.get("channel")), (String) c.get("buyer"));
            Optional<Scored> best = score(anchors, buyer);
            if (best.isEmpty() || !best.get().match().suggest()) {
                continue;
            }
            IdentitySimilarity.Match m = best.get().match();
            Upserted row = upsertPending(customerId, buyer, m);
            if (row == null) {
                continue; // khách đã trả lời, hoặc admin đã bác gợi ý này giữa chừng
            }
            out.add(new SuggestionView(row.id(), buyer.channel(), ((Number) c.get("orders")).intValue(),
                    toInstant(c.get("last_order_at")), round(m.score()).doubleValue(), reasons(m), row.reviewed()));
        }
        out.sort(Comparator.comparingDouble(SuggestionView::score).reversed()
                .thenComparing(SuggestionView::lastOrderAt, Comparator.nullsLast(Comparator.reverseOrder())));
        return out;
    }

    @Transactional
    public LinkCodeService.Linked confirm(long customerId, long suggestionId) {
        Customer customer = customers.findById(customerId).orElseThrow(CustomerGone::new);
        Buyer buyer = pendingOf(customerId, suggestionId);
        Instant now = clock.instant();
        ChannelIdentity identity = identities.findByChannelAndExternalId(buyer.channel(), buyer.externalId())
                .orElse(null);
        if (identity != null && identity.getCustomer() != null) {
            if (!Objects.equals(identity.getCustomer().getId(), customerId)) {
                throw new IdentityAlreadyLinked();
            }
            // Khách đã tự liên kết người mua này bằng cách khác: chỉ đóng gợi ý.
            decide(suggestionId, CONFIRMED, now);
            return new LinkCodeService.Linked(buyer.channel(), LinkCodes.mask(buyer.externalId()),
                    identity.getConsentAt());
        }
        // Đơn có thể đã đổi từ lúc gợi ý (người nhận mới): tính lại, không tin điểm cũ.
        IdentitySimilarity.Match m = score(anchors(customerId), buyer).map(Scored::match).orElse(null);
        if (m == null || !m.suggest()) {
            log.info("Khách {} xác nhận gợi ý {} {} nhưng điểm không còn đạt", customerId, buyer.channel(),
                    LinkCodes.mask(buyer.externalId()));
            throw new SuggestionStale();
        }
        if (identity == null) {
            identity = new ChannelIdentity();
            identity.setChannel(buyer.channel());
            identity.setExternalId(buyer.externalId());
            identity.setCreatedAt(now);
        }
        identity.setCustomer(customer);
        identity.setLinkedBy(ChannelIdentity.LinkMethod.PROBABILISTIC_CONFIRMED);
        identity.setConfidence(round(m.score()).doubleValue());
        identity.setConsentAt(now);
        // Flush ngay: khách khác gắn cùng người mua cùng lúc thì dính unique (channel, external_id) -> 409.
        identities.saveAndFlush(identity);
        consents.record(customerId, ConsentLog.Type.CHANNEL_LINK, ConsentLog.Action.GRANTED, now);
        decide(suggestionId, CONFIRMED, now);
        events.publishEvent(new ChannelIdentityLinked(buyer.channel(), buyer.externalId(), customerId));
        log.info("Khách {} xác nhận gợi ý liên kết {} {} (điểm {}, {})", customerId, buyer.channel(),
                LinkCodes.mask(buyer.externalId()), round(m.score()), String.join(",", reasons(m)));
        return new LinkCodeService.Linked(buyer.channel(), LinkCodes.mask(buyer.externalId()), now);
    }

    /** Không gợi ý lại người mua này cho khách. */
    @Transactional
    public void reject(long customerId, long suggestionId) {
        if (!customers.existsById(customerId)) {
            throw new CustomerGone();
        }
        Buyer buyer = pendingOf(customerId, suggestionId);
        decide(suggestionId, REJECTED, clock.instant());
        log.info("Khách {} từ chối gợi ý liên kết {} {}", customerId, buyer.channel(), LinkCodes.mask(buyer.externalId()));
    }

    // ---------- nội bộ ----------

    /** Hồ sơ web + từng người mua sàn đã liên kết; mọi mốc mang SKU đơn web của khách. */
    private List<IdentityProfile> anchors(long customerId) {
        List<IdentityProfile> anchors = new ArrayList<>();
        Optional<IdentityProfile> web = profiles.webCustomer(customerId);
        Set<String> webSkus = web.map(IdentityProfile::skus).orElse(Set.of());
        web.ifPresent(anchors::add);
        for (Buyer b : profiles.linkedBuyers(customerId)) {
            profiles.marketplaceBuyer(b.channel(), b.externalId()).ifPresent(p -> {
                Set<String> skus = new LinkedHashSet<>(p.skus());
                skus.addAll(webSkus);
                anchors.add(new IdentityProfile(p.channel(), p.name(), p.phone(), null, p.province(), p.district(),
                        skus));
            });
        }
        return anchors;
    }

    /** Người mua sàn chưa gắn ai, có đơn trùng đuôi SĐT hoặc tên với 1 mốc, khách chưa trả lời, admin chưa bác. */
    private List<Map<String, Object>> candidates(long customerId, Set<String> phones, Set<String> names) {
        // IN () rỗng không hợp lệ; "" không bao giờ trùng (cột lưu NULL thay cho rỗng).
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("customer", customerId)
                .addValue("phones", phones.isEmpty() ? List.of("") : List.copyOf(phones))
                .addValue("names", names.isEmpty() ? List.of("") : List.copyOf(names))
                .addValue("limit", MAX_CANDIDATES);
        return jdbc.queryForList("""
                SELECT o.channel_code AS channel, o.buyer_external_id AS buyer, count(*) AS orders,
                       max(o.created_at) AS last_order_at
                FROM customer_order o
                WHERE o.channel_code IN ('SHOPEE', 'TIKTOK') AND o.buyer_external_id IS NOT NULL
                  AND EXISTS (SELECT 1 FROM customer_order m
                              WHERE m.channel_code = o.channel_code AND m.buyer_external_id = o.buyer_external_id
                                AND (m.recipient_phone IN (:phones) OR lower(m.recipient_name) IN (:names)))
                  AND NOT EXISTS (SELECT 1 FROM channel_identity ci
                                  WHERE ci.channel = o.channel_code AND ci.external_id = o.buyer_external_id
                                    AND ci.customer_id IS NOT NULL)
                  AND NOT EXISTS (SELECT 1 FROM link_suggestion s
                                  WHERE s.customer_id = :customer AND s.channel = o.channel_code
                                    AND s.buyer_external_id = o.buyer_external_id
                                    AND (s.status <> 'PENDING' OR s.review = 'REJECTED'))
                GROUP BY o.channel_code, o.buyer_external_id
                ORDER BY max(o.created_at) DESC
                LIMIT :limit""", p);
    }

    private Optional<Scored> score(List<IdentityProfile> anchors, Buyer buyer) {
        Optional<IdentityProfile> candidate = profiles.marketplaceBuyer(buyer.channel(), buyer.externalId());
        if (candidate.isEmpty()) {
            return Optional.empty();
        }
        return anchors.stream()
                .map(a -> new Scored(buyer, similarity.compare(a, candidate.get())))
                .max(Comparator.comparingDouble(s -> s.match().score()));
    }

    /** @return gợi ý, null nếu khách đã xác nhận / từ chối người mua này hoặc admin đã bác (US-38) */
    private Upserted upsertPending(long customerId, Buyer buyer, IdentitySimilarity.Match m) {
        List<Upserted> rows = jdbc.query("""
                INSERT INTO link_suggestion (customer_id, channel, buyer_external_id, score, reasons, created_at)
                VALUES (:customer, :channel, :buyer, :score, :reasons, :now)
                ON CONFLICT (customer_id, channel, buyer_external_id)
                    DO UPDATE SET score = EXCLUDED.score, reasons = EXCLUDED.reasons
                    WHERE link_suggestion.status = 'PENDING' AND link_suggestion.review IS DISTINCT FROM 'REJECTED'
                RETURNING id, review""", new MapSqlParameterSource()
                .addValue("customer", customerId)
                .addValue("channel", buyer.channel().name())
                .addValue("buyer", buyer.externalId())
                .addValue("score", round(m.score()))
                .addValue("reasons", String.join(",", reasons(m)))
                .addValue("now", OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)),
                (rs, i) -> new Upserted(rs.getLong(1), "APPROVED".equals(rs.getString(2))));
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private Buyer pendingOf(long customerId, long suggestionId) {
        List<Buyer> rows = jdbc.query("""
                SELECT channel, buyer_external_id FROM link_suggestion
                WHERE id = :id AND customer_id = :customer AND status = 'PENDING' AND review IS DISTINCT FROM 'REJECTED'
                FOR UPDATE""", new MapSqlParameterSource().addValue("id", suggestionId).addValue("customer", customerId),
                (rs, i) -> new Buyer(ChannelType.valueOf(rs.getString(1)), rs.getString(2)));
        if (rows.isEmpty()) {
            throw new LinkRequestNotFound(suggestionId);
        }
        return rows.getFirst();
    }

    private void decide(long suggestionId, String status, Instant now) {
        jdbc.update("UPDATE link_suggestion SET status = :status, decided_at = :now WHERE id = :id",
                new MapSqlParameterSource().addValue("status", status).addValue("id", suggestionId)
                        .addValue("now", OffsetDateTime.ofInstant(now, ZoneOffset.UTC)));
    }

    private static List<String> reasons(IdentitySimilarity.Match m) {
        return m.evidence().stream().filter(e -> e.weight() > 0).map(IdentitySimilarity.Evidence::code).toList();
    }

    private static BigDecimal round(double score) {
        return BigDecimal.valueOf(score).setScale(3, RoundingMode.HALF_UP);
    }

    private static Instant toInstant(Object v) {
        return switch (v) {
            case null -> null;
            case Timestamp t -> t.toInstant();
            case OffsetDateTime o -> o.toInstant();
            case Instant i -> i;
            default -> throw new IllegalStateException("Kiểu thời gian lạ: " + v.getClass());
        };
    }
}
