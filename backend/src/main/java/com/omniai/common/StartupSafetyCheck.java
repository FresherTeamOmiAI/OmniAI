package com.omniai.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Mặc định an toàn (T-24.8, decisions #87). Giá trị mặc định của {@code application.yml} chỉ để dev chạy nhanh
 * (admin/admin, khoá JWT ghi trong repo, OTP in ra log, không có token nội bộ). Chạy với profile {@code prod}
 * (hoặc {@code omniai.security.strict=true}) mà còn giá trị đó thì app **không khởi động** và nói rõ biến cần đặt;
 * không phải prod thì chỉ ghi 1 cảnh báo.
 */
@Component
public class StartupSafetyCheck {

    private static final Logger log = LoggerFactory.getLogger(StartupSafetyCheck.class);
    static final String DEV_JWT_SECRET = "omniai-dev-jwt-secret-change-me-32bytes!";

    public StartupSafetyCheck(Environment env) {
        List<String> problems = problems(env);
        if (problems.isEmpty()) {
            return;
        }
        boolean strict = Arrays.asList(env.getActiveProfiles()).contains("prod")
                || env.getProperty("omniai.security.strict", Boolean.class, false);
        String summary = String.join("; ", problems);
        if (strict) {
            throw new IllegalStateException("Profile prod không chạy với giá trị mặc định của dev: " + summary);
        }
        log.warn("Đang dùng giá trị mặc định chỉ an toàn khi dev (profile prod sẽ từ chối khởi động): {}", summary);
    }

    static List<String> problems(Environment env) {
        List<String> problems = new ArrayList<>();
        if ("admin".equals(env.getProperty("omniai.admin.password", "admin"))) {
            problems.add("ADMIN_PASSWORD đang là 'admin'");
        }
        String jwt = env.getProperty("omniai.auth.jwt-secret", DEV_JWT_SECRET);
        if (DEV_JWT_SECRET.equals(jwt) || jwt.getBytes(java.nio.charset.StandardCharsets.UTF_8).length < 32) {
            problems.add("JWT_SECRET đang là khoá dev hoặc ngắn hơn 32 byte");
        }
        if ("log".equalsIgnoreCase(env.getProperty("omniai.otp.sender", "log").trim())) {
            problems.add("OTP_SENDER=log in mã OTP ra log, đặt smtp");
        }
        if (env.getProperty("omniai.internal.token", "").isBlank()) {
            problems.add("INTERNAL_API_TOKEN trống");
        }
        if (env.getProperty("omniai.channels.token-key", "").isBlank()) {
            problems.add("CHANNEL_TOKEN_KEY trống: token sàn mã hoá bằng khoá dev (T-58.8)");
        }
        if (!env.getProperty("omniai.auth.cookie-secure", Boolean.class, false)) {
            problems.add("AUTH_COOKIE_SECURE=false: cookie phiên khách gửi cả qua HTTP thường (T-58.5)");
        }
        return problems;
    }
}
