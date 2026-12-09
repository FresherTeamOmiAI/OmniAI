package com.omniai.identity;

import com.omniai.common.ExpiringValues;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Thu hồi JWT của khách trước hạn (T-58.5, decisions #104). Trước đây đăng xuất chỉ xoá token ở trình duyệt, token lộ
 * vẫn dùng được tới hết 7 ngày.
 * <ul>
 *   <li>Đăng xuất: thu hồi đúng {@code jti} của phiên đó, giữ tới khi token hết hạn.</li>
 *   <li>Xoá tài khoản: mọi token của khách cấp trước thời điểm đó đều hết hiệu lực (mốc {@code iat}).</li>
 * </ul>
 * Lưu qua {@link ExpiringValues}: Redis có TTL (nhiều instance cùng thấy), Redis lỗi thì bộ nhớ.
 */
@Component
public class TokenRevocations implements OAuth2TokenValidator<Jwt> {

    static final String JTI = "jwt-revoked:";
    static final String CUSTOMER = "jwt-cutoff:";
    private static final OAuth2Error REVOKED = new OAuth2Error("invalid_token", "Phiên đăng nhập đã bị thu hồi", null);

    private final ExpiringValues values;
    private final AuthProperties props;
    private final Clock clock;

    public TokenRevocations(ExpiringValues values, AuthProperties props, Clock clock) {
        this.values = values;
        this.props = props;
        this.clock = clock;
    }

    /** Đăng xuất 1 phiên. Token không có jti (cấp trước T-58.5) thì không làm gì. */
    public void revoke(Jwt jwt) {
        if (jwt.getId() == null) {
            return;
        }
        Instant expires = jwt.getExpiresAt() == null ? clock.instant().plus(props.tokenTtl()) : jwt.getExpiresAt();
        Duration ttl = Duration.between(clock.instant(), expires);
        if (!ttl.isNegative() && !ttl.isZero()) {
            values.put(JTI + jwt.getId(), "1", ttl);
        }
    }

    /** Mọi token của khách cấp tới bây giờ hết hiệu lực (xoá tài khoản, US-30). */
    public void revokeAll(long customerId) {
        values.put(CUSTOMER + customerId, Long.toString(clock.instant().getEpochSecond()), props.tokenTtl());
    }

    public boolean revoked(Jwt jwt) {
        if (jwt.getId() != null && values.peek(JTI + jwt.getId()).isPresent()) {
            return true;
        }
        String cutoff = jwt.getSubject() == null ? null : values.peek(CUSTOMER + jwt.getSubject()).orElse(null);
        return cutoff != null && jwt.getIssuedAt() != null && jwt.getIssuedAt().getEpochSecond() <= Long.parseLong(cutoff);
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt jwt) {
        return revoked(jwt) ? OAuth2TokenValidatorResult.failure(REVOKED) : OAuth2TokenValidatorResult.success();
    }
}
