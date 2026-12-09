package com.omniai.identity;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/**
 * Cookie phiên của khách web (T-58.5, decisions #104): JWT nằm trong cookie HttpOnly nên JavaScript (và XSS) không đọc
 * được; SameSite=Lax chặn gửi kèm từ site khác cho request ghi, cộng thêm CSRF cookie → header ở SecurityConfig.
 * {@code omniai.auth.cookie-secure=true} ở prod (chỉ gửi qua HTTPS). Bench, Postman vẫn dùng {@code Authorization: Bearer}.
 */
@Component
public class SessionCookies {

    public static final String NAME = "omniai_session";

    private final boolean secure;

    public SessionCookies(@Value("${omniai.auth.cookie-secure:false}") boolean secure) {
        this.secure = secure;
    }

    public ResponseCookie issue(String token, Instant expiresAt) {
        Duration maxAge = Duration.between(Instant.now(), expiresAt);
        return base(token).maxAge(maxAge.isNegative() ? Duration.ZERO : maxAge).build();
    }

    public ResponseCookie clear() {
        return base("").maxAge(Duration.ZERO).build();
    }

    private ResponseCookie.ResponseCookieBuilder base(String value) {
        return ResponseCookie.from(NAME, value).httpOnly(true).secure(secure).sameSite("Lax").path("/");
    }

    /** JWT trong cookie phiên của request, null nếu không có. */
    public static String read(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie c : cookies) {
            if (NAME.equals(c.getName()) && c.getValue() != null && !c.getValue().isBlank()) {
                return c.getValue();
            }
        }
        return null;
    }
}
