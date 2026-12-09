package com.omniai.common;

import com.omniai.identity.SessionCookies;
import com.omniai.staff.StaffAccountRepository;
import com.omniai.staff.StaffService;
import com.omniai.staff.StaffSessionFilter;
import com.omniai.staff.StaffSessions;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 3 chuỗi filter:
 * <ul>
 *   <li>{@code /api/internal/**}: service-to-service (ai-brain đọc/ghi hồ sơ da, US-19), header {@code X-Internal-Token}
 *   = INTERNAL_API_TOKEN (InternalTokenFilter, decisions #48). Basic admin hay JWT khách đều không vào được.
 *   {@code /api/internal/customers/{id}/**} còn cần token ngữ cảnh {@code X-Customer-Context} đúng khách đó
 *   (InternalCustomerScopeFilter, T-24.6, decisions #86).</li>
 *   <li>{@code /api/me/**}, {@code /api/orders/**}: người mua, JWT cấp sau khi đăng nhập OTP (US-13, decisions #39) đi
 *   bằng cookie HttpOnly {@code omniai_session} (web, T-58.5, kèm CSRF cookie → header) hoặc {@code Authorization: Bearer}
 *   (bench, Postman, không cần CSRF). Đặt thử cần đăng nhập, đơn gắn khách (SRS G-04, decisions #40).</li>
 *   <li>Còn lại: khóa /api/admin/** (ADMIN) và /api/conversations/** (ADMIN, AGENT) bằng tài khoản nhân viên trong DB
 *   (V44, T-58.6): màn admin đi bằng cookie HttpOnly {@code omniai_staff}, client API đi bằng HTTP Basic. API simulator {@code /api/simulator/**} cũng cần ADMIN (T-24.3,
 *   decisions #85: trước đây ai cũng đóng vai được người mua sàn). Mọi đường khác (store /api/products, /api/auth,
 *   /ws/chat, actuator, webhook kênh có kiểm chữ ký) vẫn mở.</li>
 * </ul>
 */
@Slf4j
@Configuration
public class SecurityConfig {

    static final String DEV_DEFAULT_PASSWORD = "admin";

    public static final String ROLE_CUSTOMER = "CUSTOMER";
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");
    /** Đường dùng phiên nhân viên (cookie omniai_staff): chỉ ở đây request ghi bằng cookie mới cần CSRF. */
    static final Pattern STAFF_PATHS = Pattern.compile("^/api/(admin|conversations|simulator)(/.*)?$");

    /** Request không có header Authorization mà có cookie phiên: thêm {@code Authorization: Bearer <cookie>} (T-58.5). */
    static final class SessionCookieBearerFilter extends OncePerRequestFilter {
        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            String token = request.getHeader(HttpHeaders.AUTHORIZATION) == null ? SessionCookies.read(request) : null;
            if (token == null) {
                chain.doFilter(request, response);
                return;
            }
            String value = "Bearer " + token;
            chain.doFilter(new HttpServletRequestWrapper(request) {
                @Override
                public String getHeader(String name) {
                    return HttpHeaders.AUTHORIZATION.equalsIgnoreCase(name) ? value : super.getHeader(name);
                }

                @Override
                public java.util.Enumeration<String> getHeaders(String name) {
                    return HttpHeaders.AUTHORIZATION.equalsIgnoreCase(name)
                            ? java.util.Collections.enumeration(List.of(value)) : super.getHeaders(name);
                }

                @Override
                public java.util.Enumeration<String> getHeaderNames() {
                    List<String> names = java.util.Collections.list(super.getHeaderNames());
                    names.add(HttpHeaders.AUTHORIZATION);
                    return java.util.Collections.enumeration(names);
                }
            }, response);
        }
    }

    /** Đọc token CSRF ở mọi request để Spring ghi cookie XSRF-TOKEN (token nạp lười, không đọc thì không có cookie). */
    static final class CsrfCookieFilter extends OncePerRequestFilter {
        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            CsrfToken token = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
            if (token != null) {
                token.getToken();
            }
            chain.doFilter(request, response);
        }
    }

    @Bean
    @Order(0)
    SecurityFilterChain internalFilterChain(HttpSecurity http, @Value("${omniai.internal.token:}") String token,
                                            CustomerContextTokens contextTokens) throws Exception {
        InternalTokenFilter filter = new InternalTokenFilter(token);
        if (!filter.configured()) {
            log.warn("INTERNAL_API_TOKEN trống: mọi request /api/internal/** (ai-brain đọc hồ sơ da) sẽ bị 401.");
        }
        http
                .securityMatcher("/api/internal/**")
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth.anyRequest().hasRole(InternalTokenFilter.ROLE))
                .addFilterBefore(filter, BasicAuthenticationFilter.class)
                .addFilterAfter(new InternalCustomerScopeFilter(contextTokens), BasicAuthenticationFilter.class)
                // Không có httpBasic/formLogin thì mặc định trả 403; thiếu/sai token phải là 401.
                .exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable);
        return http.build();
    }

    @Bean
    @Order(1)
    SecurityFilterChain customerFilterChain(HttpSecurity http) throws Exception {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(jwt -> List.of(new SimpleGrantedAuthority("ROLE_" + ROLE_CUSTOMER)));
        // T-58.5 (decisions #104): web gửi JWT trong cookie HttpOnly; bench / Postman vẫn gửi Bearer.
        // Cookie được chuyển thành header Authorization SAU CsrfFilter (SessionCookieBearerFilter): nếu resolver đọc
        // cookie, Spring coi request là "bearer" và tự bỏ qua CSRF cho nó.
        // CSRF chỉ cần khi trình duyệt tự gửi cookie phiên (request ghi, không có header Authorization).
        // Cookie XSRF-TOKEN đọc được bằng JS, web gửi lại ở header X-XSRF-TOKEN (kiểu SPA, không mã hoá XOR).
        RequestMatcher cookieWrite = request -> !SAFE_METHODS.contains(request.getMethod())
                && request.getHeader(HttpHeaders.AUTHORIZATION) == null && SessionCookies.read(request) != null;
        http
                .securityMatcher("/api/me", "/api/me/**", "/api/orders", "/api/orders/**")
                .csrf(c -> c.csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                        .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler())
                        .requireCsrfProtectionMatcher(cookieWrite))
                .addFilterAfter(new CsrfCookieFilter(), CsrfFilter.class)
                .addFilterAfter(new SessionCookieBearerFilter(), CsrfCookieFilter.class)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth.anyRequest().hasRole(ROLE_CUSTOMER))
                .oauth2ResourceServer(o -> o.jwt(j -> j.jwtAuthenticationConverter(converter)))
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable);
        return http.build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain securityFilterChain(HttpSecurity http, StaffSessions staffSessions, StaffService staff) throws Exception {
        // T-58.6 (decisions #105): màn admin đăng nhập bằng cookie HttpOnly omniai_staff (JWT nhân viên); bench / Postman
        // vẫn dùng Basic. CSRF chỉ khi request ghi đi bằng cookie (đăng nhập POST /api/admin/session thì chưa có phiên).
        // Chỉ đòi CSRF ở đường cần phiên nhân viên (khớp STAFF_API ở web/src/shared/lib/http.ts). Đường công khai như
        // POST /api/auth/otp không dùng phiên nhân viên: nếu đòi thì trình duyệt còn cookie admin sẽ không đăng nhập khách được.
        RequestMatcher staffCookieWrite = request -> !SAFE_METHODS.contains(request.getMethod())
                && request.getHeader(HttpHeaders.AUTHORIZATION) == null && StaffSessions.hasCookie(request)
                && STAFF_PATHS.matcher(request.getRequestURI()).matches()
                && !("POST".equals(request.getMethod()) && "/api/admin/session".equals(request.getRequestURI()));
        http
                .csrf(c -> c.csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                        .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler())
                        .requireCsrfProtectionMatcher(staffCookieWrite))
                .addFilterAfter(new CsrfCookieFilter(), CsrfFilter.class)
                .addFilterBefore(new StaffSessionFilter(staffSessions, staff), BasicAuthenticationFilter.class)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST, "/api/admin/session").permitAll()
                        .requestMatchers("/api/admin/session").hasAnyRole("ADMIN", "AGENT")
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        // Hội thoại là dữ liệu cá nhân của khách (US-11, decisions #31). AGENT chỉ vào được đây (T-58.6).
                        .requestMatchers("/api/conversations", "/api/conversations/**").hasAnyRole("ADMIN", "AGENT")
                        // Simulator nhận userId tuỳ ý nên chỉ admin/bench được gọi (T-24.3, decisions #85).
                        .requestMatchers("/api/simulator/**").hasRole("ADMIN")
                        .anyRequest().permitAll())
                .exceptionHandling(e -> e.accessDeniedHandler((request, response, denied) -> {
                    response.setStatus(HttpStatus.FORBIDDEN.value());
                    response.setContentType("application/problem+json;charset=UTF-8");
                    response.getWriter().write("{\"status\":403,\"title\":\"Forbidden\",\"detail\":\"Tài khoản của bạn không có quyền vào mục này\"}");
                }))
                .httpBasic(Customizer.withDefaults())
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable);
        return http.build();
    }

    /**
     * Mặc định mã hoá bằng bcrypt (mật khẩu/mã lưu DB). Thêm {@code {sha256-ct}} chỉ cho tài khoản admin trong bộ nhớ:
     * kiểm bcrypt ~90 ms mỗi request Basic là phần lớn độ trễ của API admin (US-43, xem InMemorySecretEncoder).
     */
    @Bean
    PasswordEncoder passwordEncoder() {
        return new DelegatingPasswordEncoder("bcrypt", Map.of(
                "bcrypt", new BCryptPasswordEncoder(),
                InMemorySecretEncoder.ID, new InMemorySecretEncoder()));
    }

    /**
     * Basic (bench, Postman) đọc tài khoản nhân viên trong DB (T-58.6). Màn admin không gửi Basic nữa mà dùng cookie phiên,
     * nên chi phí bcrypt (~90 ms) chỉ còn ở client API. Tài khoản bị khoá thì {@code disabled}.
     */
    @Bean
    UserDetailsService staffUsers(StaffAccountRepository accounts, @Value("${omniai.admin.password}") String bootstrapPassword) {
        if (DEV_DEFAULT_PASSWORD.equals(bootstrapPassword)) {
            log.warn("ADMIN_PASSWORD là mật khẩu mặc định của dev (dùng khi tạo ADMIN đầu tiên). Đặt ADMIN_PASSWORD trong .env nếu chạy ngoài máy dev.");
        }
        return username -> accounts.findByUsername(StaffService.normalize(username))
                .map(a -> User.withUsername(a.getUsername()).password(a.getPasswordHash()).roles(a.getRole().name())
                        .disabled(!a.isActive()).build())
                .orElseThrow(() -> new UsernameNotFoundException(username));
    }
}
