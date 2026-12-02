package com.omniai.identity;

import com.omniai.catalog.ProductErrors.FieldViolation;
import com.omniai.catalog.ProductErrors.Invalid;
import com.omniai.common.ChannelType;
import com.omniai.customer.ChannelIdentity;
import com.omniai.customer.ChannelIdentityRepository;
import com.omniai.customer.ConsentLog;
import com.omniai.customer.Customer;
import com.omniai.customer.CustomerRepository;
import com.omniai.identity.LinkErrors.CustomerGone;
import com.omniai.identity.LinkErrors.IdentityAlreadyLinked;
import com.omniai.identity.LinkErrors.LinkLocked;
import com.omniai.identity.LinkErrors.OrderClaimInvalid;
import com.omniai.identity.LinkErrors.OrderLookupUnavailable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Liên kết tài khoản sàn bằng mã đơn (US-26, SRS UC-10): khách đã đăng nhập web nhập mã đơn Shopee/TikTok + 3 số cuối
 * SĐT nhận hàng và tick đồng ý. Hub tra đơn qua Order API của sàn ({@link OrderOwnerLookup}); SĐT khớp thì gắn người
 * mua của đơn vào khách ({@code linked_by = ORDER_CLAIM}, decisions #57).
 *
 * <p>Sai (không có đơn, SĐT không khớp, đơn không có người mua) trả cùng 1 lỗi để không lộ đơn nào tồn tại, và tính 1
 * lần sai của khách; sai 5 lần trong 1 giờ thì khoá. Sàn lỗi không tính lần sai. Gọi sàn ngoài transaction.
 */
@Service
public class OrderClaimService {

    private static final Logger log = LoggerFactory.getLogger(OrderClaimService.class);

    static final Duration ATTEMPT_WINDOW = Duration.ofHours(1);
    static final int MAX_ATTEMPTS = 5;
    private static final Pattern ORDER_ID = Pattern.compile("^[A-Za-z0-9_-]{4,64}$");
    private static final Pattern LAST3 = Pattern.compile("^\\d{3}$");

    private final Map<ChannelType, OrderOwnerLookup> lookups;
    private final CustomerRepository customers;
    private final ChannelIdentityRepository identities;
    private final ConsentLog consents;
    private final ApplicationEventPublisher events;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final Clock clock;

    public OrderClaimService(List<OrderOwnerLookup> lookups, CustomerRepository customers,
                             ChannelIdentityRepository identities, ConsentLog consents, ApplicationEventPublisher events,
                             JdbcTemplate jdbc, PlatformTransactionManager txManager, Clock clock) {
        this.lookups = lookups.stream().collect(Collectors.toMap(OrderOwnerLookup::channel, Function.identity()));
        this.customers = customers;
        this.identities = identities;
        this.consents = consents;
        this.events = events;
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(txManager);
        this.clock = clock;
    }

    /** {@code consent} đã được kiểm là true ở controller. */
    public LinkCodeService.Linked claim(long customerId, String channelCode, String orderId, String phoneLast3) {
        ChannelType channel = validate(channelCode, orderId, phoneLast3);
        String order = orderId.trim();
        if (!customers.existsById(customerId)) {
            throw new CustomerGone();
        }
        Instant now = clock.instant();
        long failed = failedSince(customerId, now.minus(ATTEMPT_WINDOW));
        if (failed >= MAX_ATTEMPTS) {
            throw locked(customerId, now);
        }

        OrderOwnerLookup lookup = lookups.get(channel);
        if (lookup == null) {
            throw new OrderLookupUnavailable("Kênh " + channel + " chưa kết nối Order API");
        }
        Optional<OrderOwnerLookup.OrderOwner> owner = lookup.find(order);
        String buyer = owner.map(OrderOwnerLookup.OrderOwner::buyerExternalId).filter(b -> !b.isBlank()).orElse(null);
        boolean phoneMatches = owner.map(OrderOwnerLookup.OrderOwner::recipientPhone)
                .map(p -> p.replaceAll("\\D", ""))
                .filter(digits -> digits.length() >= 3 && digits.endsWith(phoneLast3.trim()))
                .isPresent();
        if (buyer == null || !phoneMatches) {
            tx.executeWithoutResult(s -> jdbc.update(
                    "INSERT INTO order_claim_attempt (customer_id, attempted_at) VALUES (?, ?)",
                    customerId, OffsetDateTime.ofInstant(now, ZoneOffset.UTC)));
            log.info("Khách {} nhập mã đơn {} {} không khớp ({})", customerId, channel, LinkCodes.mask(order),
                    owner.isEmpty() ? "không có đơn" : buyer == null ? "đơn không có người mua" : "SĐT sai");
            throw new OrderClaimInvalid((int) Math.max(0, MAX_ATTEMPTS - failed - 1));
        }
        return Objects.requireNonNull(tx.execute(s -> link(customerId, channel, buyer, now)));
    }

    private LinkCodeService.Linked link(long customerId, ChannelType channel, String buyer, Instant now) {
        Customer customer = customers.findById(customerId).orElseThrow(CustomerGone::new);
        ChannelIdentity identity = identities.findByChannelAndExternalId(channel, buyer).orElse(null);
        if (identity != null && identity.getCustomer() != null) {
            if (!Objects.equals(identity.getCustomer().getId(), customerId)) {
                throw new IdentityAlreadyLinked();
            }
            // Đã liên kết với chính khách này (vd. bằng mã OMNI hoặc đơn khác): không đổi gì.
            return new LinkCodeService.Linked(channel, LinkCodes.mask(buyer), identity.getConsentAt());
        }
        if (identity == null) {
            identity = new ChannelIdentity();
            identity.setChannel(channel);
            identity.setExternalId(buyer);
            identity.setCreatedAt(now);
        }
        identity.setCustomer(customer);
        identity.setLinkedBy(ChannelIdentity.LinkMethod.ORDER_CLAIM);
        identity.setConfidence(1.0);
        identity.setConsentAt(now);
        // Flush ngay: 2 khách cùng nhận 1 người mua thì người sau dính unique (channel, external_id) -> 409.
        identities.saveAndFlush(identity);
        consents.record(customerId, ConsentLog.Type.CHANNEL_LINK, ConsentLog.Action.GRANTED, now);
        events.publishEvent(new ChannelIdentityLinked(channel, buyer, customerId));
        log.info("Khách {} liên kết {} {} bằng mã đơn", customerId, channel, LinkCodes.mask(buyer));
        return new LinkCodeService.Linked(channel, LinkCodes.mask(buyer), now);
    }

    private long failedSince(long customerId, Instant since) {
        Long n = jdbc.queryForObject("SELECT count(*) FROM order_claim_attempt WHERE customer_id = ? AND attempted_at > ?",
                Long.class, customerId, OffsetDateTime.ofInstant(since, ZoneOffset.UTC));
        return n == null ? 0 : n;
    }

    /** Khoá tới khi lần sai cũ nhất trong cửa sổ hết hạn. */
    private LinkLocked locked(long customerId, Instant now) {
        OffsetDateTime oldest = jdbc.queryForObject("SELECT min(attempted_at) FROM order_claim_attempt "
                        + "WHERE customer_id = ? AND attempted_at > ?", OffsetDateTime.class, customerId,
                OffsetDateTime.ofInstant(now.minus(ATTEMPT_WINDOW), ZoneOffset.UTC));
        Duration wait = oldest == null ? Duration.ZERO : Duration.between(now, oldest.toInstant().plus(ATTEMPT_WINDOW));
        return new LinkLocked(Math.max(1, (wait.toMillis() + 999) / 1000));
    }

    private static ChannelType validate(String channel, String orderId, String phoneLast3) {
        List<FieldViolation> errors = new ArrayList<>();
        ChannelType type = null;
        if (!"SHOPEE".equals(channel) && !"TIKTOK".equals(channel)) {
            errors.add(new FieldViolation("channel", "phải là SHOPEE hoặc TIKTOK"));
        } else {
            type = ChannelType.valueOf(channel);
        }
        if (orderId == null || !ORDER_ID.matcher(orderId.trim()).matches()) {
            errors.add(new FieldViolation("orderId", "mã đơn gồm 4-64 ký tự chữ, số, '-' hoặc '_'"));
        }
        if (phoneLast3 == null || !LAST3.matcher(phoneLast3.trim()).matches()) {
            errors.add(new FieldViolation("phoneLast3", "phải là đúng 3 chữ số"));
        }
        if (!errors.isEmpty()) {
            throw new Invalid(errors);
        }
        return type;
    }
}
