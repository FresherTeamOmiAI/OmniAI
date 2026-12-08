package com.omniai.staff;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * Xác thực màn admin bằng cookie phiên nhân viên (T-58.6). Có header Authorization (Basic của bench / Postman) thì để
 * BasicAuthenticationFilter lo. Tài khoản đã khoá hoặc đổi vai trò: lấy vai trò hiện tại từ DB (nhớ ≤ 30 s).
 */
public class StaffSessionFilter extends OncePerRequestFilter {

    private final StaffSessions sessions;
    private final StaffService staff;

    public StaffSessionFilter(StaffSessions sessions, StaffService staff) {
        this.sessions = sessions;
        this.staff = staff;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getHeader(HttpHeaders.AUTHORIZATION) == null && SecurityContextHolder.getContext().getAuthentication() == null) {
            sessions.read(request).ifPresent(jwt -> staff.activeRole(jwt.getSubject()).ifPresent(role -> {
                var auth = new UsernamePasswordAuthenticationToken(jwt.getSubject(), jwt,
                        List.of(new SimpleGrantedAuthority("ROLE_" + role.name())));
                SecurityContextHolder.getContext().setAuthentication(auth);
            }));
        }
        chain.doFilter(request, response);
    }
}
