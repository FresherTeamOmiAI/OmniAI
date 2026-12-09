package com.omniai.channel;

import com.omniai.common.CanonicalMessage;
import com.omniai.common.ChannelType;
import com.omniai.common.ExpiringValues;
import com.omniai.customer.ChannelIdentity;
import com.omniai.customer.ChannelIdentityRepository;
import com.omniai.identity.LinkCodeService;
import com.omniai.identity.LinkCodes;
import com.omniai.identity.LinkErrors.IdentityAlreadyLinked;
import com.omniai.identity.LinkErrors.LinkCodeExpired;
import com.omniai.identity.LinkErrors.LinkCodeInvalid;
import com.omniai.identity.LinkErrors.LinkLocked;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;

/**
 * Mã liên kết OMNI trong chat sàn (T-22.3, US-22, SRS UC-08 bước 2–3 và 5). Owner: TuTM.
 * <ul>
 *   <li>{@link #withCustomer}: tin sàn từ danh tính đã liên kết thì mang {@code customerId} của khách, để hội thoại
 *       và AI Brain dùng hồ sơ hợp nhất.</li>
 *   <li>{@link #replyFor}: câu có mã thì gọi {@link LinkCodeService#claim} và trả câu cố định, không hỏi AI Brain.
 *       Câu không nhắc "web" vì luật sàn chặn nhắc kênh khác; câu vẫn đi qua PolicyEngine ở {@link MessageRouter}.</li>
 *   <li>Nơi trả lời (shop, hội thoại sàn) được nhớ tới hết hạn xác nhận để {@link LinkConfirmedNotifier} báo
 *       "đã liên kết" khi khách xác nhận trên web. Lưu ở Redis qua {@link ExpiringValues} (T-29.5), nên restart hay
 *       xác nhận rơi vào instance khác vẫn báo được; Redis lỗi thì nhớ trong bộ nhớ.</li>
 * </ul>
 */
@Component
public class LinkCodeChat {

    private static final Logger log = LoggerFactory.getLogger(LinkCodeChat.class);
    static final Duration TARGET_TTL = Duration.ofMinutes(15);
    static final String MASKED = LinkCodes.PREFIX + "******";

    static final String CLAIMED = "Shop đã nhận mã liên kết của bạn. Bạn mở mục Liên kết tài khoản trong tài khoản "
            + "OmniAI và bấm xác nhận trong 15 phút nhé.";
    static final String INVALID = "Mã liên kết chưa đúng, bạn kiểm tra lại giúp shop nhé (còn %d lần thử).";
    static final String EXPIRED = "Mã này đã hết hạn hoặc đã được dùng. Bạn lấy mã mới trong tài khoản OmniAI rồi "
            + "gửi lại cho shop nhé (còn %d lần thử).";
    static final String LOCKED = "Bạn đã nhập sai mã quá nhiều lần. Bạn thử lại sau khoảng %d phút nhé.";
    static final String ALREADY_LINKED = "Tài khoản này đã được liên kết rồi ạ. Shop vẫn tư vấn cho bạn như bình thường nhé.";
    static final String UNAVAILABLE = "Shop chưa kiểm tra được mã lúc này, bạn gửi lại mã sau ít phút nhé.";
    static final String CONFIRMED = "Tài khoản của bạn đã được liên kết thành công. Từ giờ shop sẽ tư vấn theo hồ sơ "
            + "của bạn nhé!";

    private final LinkCodeService links;
    private final ChannelIdentityRepository identities;
    private final ExpiringValues targets;
    private final JsonMapper json = JsonMapper.builder().build();

    public LinkCodeChat(LinkCodeService links, ChannelIdentityRepository identities, ExpiringValues targets) {
        this.links = links;
        this.identities = identities;
        this.targets = targets;
    }

    /**
     * Tin của người mua thật trên sàn. Tin từ API simulator ({@code metadata.source = simulator}, admin/bench gửi với
     * userId tuỳ ý) không tính: không gắn khách đã liên kết, không nhận mã OMNI, để không ai đóng vai người mua sàn
     * mà đọc đơn/hồ sơ hay chiếm danh tính của họ (T-24.3, decisions #85).
     */
    static boolean isMarketplace(CanonicalMessage message) {
        return message.channel() != null && message.channel() != ChannelType.WEB && message.channelUserId() != null
                && !fromSimulator(message);
    }

    static boolean fromSimulator(CanonicalMessage message) {
        return "simulator".equals(message.metadata().get("source"));
    }

    /** Điền {@code customerId} cho tin sàn từ {@code channel_identity}. Tra lỗi thì giữ nguyên tin. */
    public CanonicalMessage withCustomer(CanonicalMessage message) {
        if (!isMarketplace(message) || message.customerId() != null) {
            return message;
        }
        try {
            Long customerId = identities.findByChannelAndExternalId(message.channel(), message.channelUserId())
                    .map(ChannelIdentity::getCustomer)
                    .map(c -> c.getId())
                    .orElse(null);
            return customerId == null ? message : copy(message, customerId, message.text());
        } catch (RuntimeException e) {
            log.warn("Không tra được khách của {} {}: {}", message.channel(), message.channelUserId(), e.toString());
            return message;
        }
    }

    /** Câu có mã OMNI không: chỉ tin sàn. */
    public boolean hasCode(CanonicalMessage message) {
        return isMarketplace(message) && message.text() != null && LinkCodes.PATTERN.matcher(message.text()).find();
    }

    /** Tin để lưu vào hội thoại: mã bị che, không để lộ trong log hội thoại. */
    public CanonicalMessage masked(CanonicalMessage message) {
        if (!hasCode(message)) {
            return message;
        }
        return copy(message, message.customerId(), LinkCodes.PATTERN.matcher(message.text()).replaceAll(MASKED));
    }

    /** Câu trả lời cho tin có mã; rỗng nếu tin không có mã (đi tiếp AI Brain). */
    public Optional<String> replyFor(CanonicalMessage message) {
        if (!hasCode(message)) {
            return Optional.empty();
        }
        Matcher m = LinkCodes.PATTERN.matcher(message.text());
        m.find();
        try {
            links.claim(message.channel(), message.channelUserId(), m.group());
            remember(message);
            return Optional.of(CLAIMED);
        } catch (LinkCodeInvalid e) {
            return Optional.of(INVALID.formatted(e.attemptsLeft()));
        } catch (LinkCodeExpired e) {
            return Optional.of(EXPIRED.formatted(e.attemptsLeft() == null ? 0 : e.attemptsLeft()));
        } catch (LinkLocked e) {
            return Optional.of(LOCKED.formatted(Math.max(1, (e.retryAfterSeconds() + 59) / 60)));
        } catch (IdentityAlreadyLinked e) {
            return Optional.of(ALREADY_LINKED);
        } catch (RuntimeException e) {
            log.error("Không kiểm được mã liên kết của {} {}: {}", message.channel(), message.channelUserId(), e.toString());
            return Optional.of(UNAVAILABLE);
        }
    }

    /** Nơi trả lời đã nhớ lúc khách gõ mã (lấy rồi xoá); rỗng nếu đã quá hạn. */
    public Optional<Map<String, Object>> takeTarget(ChannelType channel, String externalId) {
        return targets.take(key(channel, externalId)).flatMap(this::parse);
    }

    private void remember(CanonicalMessage message) {
        try {
            targets.put(key(message.channel(), message.channelUserId()), json.writeValueAsString(message.metadata()),
                    TARGET_TTL);
        } catch (RuntimeException e) {
            log.warn("Không nhớ được nơi báo đã liên kết cho {} {}: {}", message.channel(), message.channelUserId(),
                    e.toString());
        }
    }

    private Optional<Map<String, Object>> parse(String value) {
        try {
            return Optional.of(json.readValue(value, new TypeReference<Map<String, Object>>() { }));
        } catch (RuntimeException e) {
            log.warn("Nơi báo đã liên kết hỏng: {}", e.toString());
            return Optional.empty();
        }
    }

    private static String key(ChannelType channel, String externalId) {
        return "link-target:" + channel + ":" + externalId;
    }

    private static CanonicalMessage copy(CanonicalMessage m, Long customerId, String text) {
        return new CanonicalMessage(m.messageId(), m.channel(), m.channelUserId(), customerId, m.conversationId(), text,
                m.receivedAt(), m.metadata());
    }
}
