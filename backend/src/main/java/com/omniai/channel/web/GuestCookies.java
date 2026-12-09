package com.omniai.channel.web;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Id ổn định của khách vãng lai trên widget (T-58.9, decisions #108): cookie HttpOnly {@code omniai_guest} = UUID ngẫu
 * nhiên, sống 30 ngày. Trước đây khách vãng lai = id WebSocket session nên tải lại trang / mất mạng là thành hội thoại
 * mới. Chỉ là id ngẫu nhiên, không chứa thông tin cá nhân; chỉ trình duyệt đó đọc lại được lịch sử của nó.
 */
@Component
public class GuestCookies {

    public static final String NAME = "omniai_guest";
    static final Duration TTL = Duration.ofDays(30);
    private static final Pattern UUID_FORMAT = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    private final boolean secure;

    public GuestCookies(@Value("${omniai.auth.cookie-secure:false}") boolean secure) {
        this.secure = secure;
    }

    public static String newId() {
        return UUID.randomUUID().toString();
    }

    public ResponseCookie issue(String guestId) {
        return ResponseCookie.from(NAME, guestId).httpOnly(true).secure(secure).sameSite("Lax").path("/").maxAge(TTL).build();
    }

    /** Id khách vãng lai hợp lệ trong cookie, null nếu không có hoặc sai dạng. */
    public static String read(Cookie[] cookies) {
        if (cookies == null) {
            return null;
        }
        for (Cookie c : cookies) {
            if (NAME.equals(c.getName()) && c.getValue() != null && UUID_FORMAT.matcher(c.getValue()).matches()) {
                return c.getValue();
            }
        }
        return null;
    }

    public static String read(HttpServletRequest request) {
        return read(request.getCookies());
    }
}
