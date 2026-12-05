package com.omniai.common;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;

/**
 * Token ngữ cảnh khách (T-24.6, decisions #86). Mỗi lượt chat, hub ký "AI Brain đang phục vụ khách X" bằng HMAC-SHA256
 * (khoá suy từ {@code INTERNAL_API_TOKEN}), hạn {@link #TTL}. Brain gửi lại ở header {@value #HEADER} khi gọi
 * {@code /api/internal/customers/{id}/**}; {@link InternalCustomerScopeFilter} từ chối nếu token sai, hết hạn hoặc
 * không đúng {@code {id}}.
 * <p>
 * Vì sao: token nội bộ tĩnh chỉ chứng minh "đây là brain", không chứng minh brain đang phục vụ khách nào. Có token
 * ngữ cảnh thì dù brain bị lừa (prompt injection) hay token nội bộ bị lộ, cũng chỉ đọc được đúng khách của lượt chat
 * đang chạy và chỉ trong 2 phút, không quét được theo id.
 * <p>
 * Định dạng: {@code v1.<customerId>.<hếtHạnEpochGiây>.<chữKýBase64Url>}.
 */
@Component
public class CustomerContextTokens {

    public static final String HEADER = "X-Customer-Context";
    static final String VERSION = "v1";
    static final Duration TTL = Duration.ofSeconds(120);

    private final SecretKeySpec key;
    private final Clock clock;

    public CustomerContextTokens(@Value("${omniai.internal.token:}") String internalToken, Clock clock) {
        this.clock = clock;
        this.key = internalToken == null || internalToken.isBlank() ? null : new SecretKeySpec(
                sha256("omniai-customer-context:" + internalToken.trim()), "HmacSHA256");
    }

    /** Chưa đặt INTERNAL_API_TOKEN thì không ký được (API nội bộ lúc đó cũng luôn 401). */
    public boolean configured() {
        return key != null;
    }

    public Optional<String> issue(long customerId) {
        if (key == null) {
            return Optional.empty();
        }
        long expires = clock.instant().plus(TTL).getEpochSecond();
        String body = VERSION + "." + customerId + "." + expires;
        return Optional.of(body + "." + sign(body));
    }

    /** true khi token do hub ký, còn hạn và đúng khách {@code customerId}. */
    public boolean verify(String token, long customerId) {
        if (key == null || token == null) {
            return false;
        }
        String[] parts = token.split("\\.");
        if (parts.length != 4 || !VERSION.equals(parts[0])) {
            return false;
        }
        long tokenCustomer;
        long expires;
        try {
            tokenCustomer = Long.parseLong(parts[1]);
            expires = Long.parseLong(parts[2]);
        } catch (NumberFormatException e) {
            return false;
        }
        String body = parts[0] + "." + parts[1] + "." + parts[2];
        boolean signed = MessageDigest.isEqual(sign(body).getBytes(StandardCharsets.US_ASCII),
                parts[3].getBytes(StandardCharsets.US_ASCII));
        return signed && tokenCustomer == customerId && clock.instant().getEpochSecond() <= expires;
    }

    private String sign(String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Không ký được token ngữ cảnh", e);
        }
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
