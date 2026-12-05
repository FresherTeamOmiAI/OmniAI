package com.omniai.common;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Chỉ cho ai-brain đọc/ghi dữ liệu của đúng khách trong lượt chat đang chạy (T-24.6, decisions #86): mọi
 * {@code /api/internal/customers/{id}/**} phải có header {@value CustomerContextTokens#HEADER} hợp lệ cho đúng
 * {@code {id}}, không thì 403. Chạy sau {@link InternalTokenFilter}; request chưa xác thực bằng token nội bộ thì để
 * chain trả 401 như cũ. Không là @Component (giống InternalTokenFilter): SecurityConfig chỉ gắn vào chain nội bộ.
 */
public class InternalCustomerScopeFilter extends OncePerRequestFilter {

    private static final Pattern CUSTOMER_PATH = Pattern.compile("^/api/internal/customers/(\\d+)(/.*)?$");

    private final CustomerContextTokens tokens;

    public InternalCustomerScopeFilter(CustomerContextTokens tokens) {
        this.tokens = tokens;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !CUSTOMER_PATH.matcher(pathOf(request)).matches();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!internalCaller()) {
            chain.doFilter(request, response);
            return;
        }
        Matcher m = CUSTOMER_PATH.matcher(pathOf(request));
        long customerId;
        try {
            customerId = m.matches() ? Long.parseLong(m.group(1)) : -1;
        } catch (NumberFormatException e) {
            customerId = -1;
        }
        if (customerId < 0 || !tokens.verify(request.getHeader(CustomerContextTokens.HEADER), customerId)) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            response.setContentType("application/problem+json");
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write("{\"type\":\"about:blank\",\"title\":\"Forbidden\",\"status\":403,"
                    + "\"detail\":\"Thiếu hoặc sai " + CustomerContextTokens.HEADER + " cho khách này\"}");
            return;
        }
        chain.doFilter(request, response);
    }

    private static boolean internalCaller() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream()
                .anyMatch(a -> ("ROLE_" + InternalTokenFilter.ROLE).equals(a.getAuthority()));
    }

    private static String pathOf(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String context = request.getContextPath();
        return context != null && !context.isEmpty() && uri.startsWith(context) ? uri.substring(context.length()) : uri;
    }
}
