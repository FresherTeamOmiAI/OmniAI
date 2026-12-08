package com.omniai.staff;

import com.omniai.identity.AuthProperties;
import com.omniai.identity.TokenRevocations;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseCookie;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;

import javax.crypto.SecretKey;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Phiên màn admin bằng cookie HttpOnly {@code omniai_staff} (T-58.6, decisions #105): JWT HS256 cùng khoá với JWT khách
 * nhưng có claim {@code typ=staff} (JWT khách bị từ chối ở đây và ngược lại). Sống 12 giờ; đăng xuất thu hồi {@code jti}.
 * Trước đây web giữ chuỗi Basic (mật khẩu admin dạng base64) trong sessionStorage.
 */
@Component
public class StaffSessions {

    public static final String COOKIE = "omniai_staff";
    public static final String TYPE = "staff";
    static final Duration TTL = Duration.ofHours(12);

    public record Session(String username, StaffAccount.Role role, Jwt jwt) {
    }

    private final JwtEncoder encoder;
    private final JwtDecoder decoder;
    private final TokenRevocations revocations;
    private final Clock clock;
    private final boolean secure;

    public StaffSessions(JwtEncoder encoder, SecretKey jwtKey, TokenRevocations revocations, Clock clock,
                         @Value("${omniai.auth.cookie-secure:false}") boolean secure) {
        this.encoder = encoder;
        // Bộ giải riêng: chỉ nhận JWT typ=staff (JWT khách cùng khoá nhưng không có typ).
        NimbusJwtDecoder staffDecoder = NimbusJwtDecoder.withSecretKey(jwtKey).macAlgorithm(MacAlgorithm.HS256).build();
        staffDecoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(com.omniai.identity.TokenService.ISSUER), revocations,
                new JwtClaimValidator<String>("typ", TYPE::equals)));
        this.decoder = staffDecoder;
        this.revocations = revocations;
        this.clock = clock;
        this.secure = secure;
    }

    public ResponseCookie issue(StaffAccount account) {
        Instant now = clock.instant();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(com.omniai.identity.TokenService.ISSUER)
                .id(UUID.randomUUID().toString())
                .subject(account.getUsername())
                .claim("typ", TYPE)
                .issuedAt(now)
                .expiresAt(now.plus(TTL))
                .build();
        String token = encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
        return cookie(token).maxAge(TTL).build();
    }

    public ResponseCookie clear() {
        return cookie("").maxAge(Duration.ZERO).build();
    }

    private ResponseCookie.ResponseCookieBuilder cookie(String value) {
        return ResponseCookie.from(COOKIE, value).httpOnly(true).secure(secure).sameSite("Lax").path("/");
    }

    /** JWT nhân viên hợp lệ trong cookie (chữ ký, hạn, chưa thu hồi, đúng loại), rỗng nếu không có / sai. */
    public Optional<Jwt> read(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return Optional.empty();
        }
        for (Cookie c : cookies) {
            if (COOKIE.equals(c.getName()) && c.getValue() != null && !c.getValue().isBlank()) {
                try {
                    return Optional.of(decoder.decode(c.getValue()));
                } catch (JwtException e) {
                    return Optional.empty();
                }
            }
        }
        return Optional.empty();
    }

    public static boolean hasCookie(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return false;
        }
        for (Cookie c : cookies) {
            if (COOKIE.equals(c.getName()) && c.getValue() != null && !c.getValue().isBlank()) {
                return true;
            }
        }
        return false;
    }

    public void revoke(Jwt jwt) {
        revocations.revoke(jwt);
    }
}
