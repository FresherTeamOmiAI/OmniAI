package com.omniai.identity;

import com.omniai.customer.Customer;
import com.omniai.customer.CustomerRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

/**
 * Đăng ký/đăng nhập người mua bằng email + OTP (US-13). {@code /api/auth/**} mở công khai;
 * {@code /api/me} cần {@code Authorization: Bearer <token>} (SecurityConfig).
 */
@RestController
public class AuthController {

    public record OtpRequest(
            @NotBlank(message = "Nhập email") @Email(message = "Email không hợp lệ") @Size(max = 255) String email,
            @NotNull(message = "Cần đồng ý xử lý dữ liệu cá nhân")
            @AssertTrue(message = "Cần đồng ý xử lý dữ liệu cá nhân") Boolean consent) {
    }

    public record VerifyRequest(
            @NotBlank(message = "Nhập email") @Email(message = "Email không hợp lệ") @Size(max = 255) String email,
            @NotBlank(message = "Nhập mã") @Pattern(regexp = "\\d{6}", message = "Mã gồm 6 chữ số") String code) {
    }

    public record CustomerView(Long id, String email, String displayName) {
        static CustomerView of(Customer c) {
            return new CustomerView(c.getId(), c.getEmail(), c.getDisplayName());
        }
    }

    public record LoginView(String token, Instant expiresAt, CustomerView customer, boolean newCustomer) {
    }

    private final OtpService otp;
    private final CustomerRepository customers;
    private final SessionCookies cookies;
    private final TokenRevocations revocations;

    public AuthController(OtpService otp, CustomerRepository customers, SessionCookies cookies, TokenRevocations revocations) {
        this.otp = otp;
        this.customers = customers;
        this.cookies = cookies;
        this.revocations = revocations;
    }

    @PostMapping("/api/auth/otp")
    public ResponseEntity<OtpService.OtpIssued> requestOtp(@Valid @RequestBody OtpRequest request) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(otp.request(request.email()));
    }

    /**
     * Đúng mã: đặt cookie phiên HttpOnly cho web (T-58.5) và vẫn trả token trong body cho client API (bench, Postman
     * gửi {@code Authorization: Bearer}). Web không lưu token này.
     */
    @PostMapping("/api/auth/otp/verify")
    public ResponseEntity<LoginView> verify(@Valid @RequestBody VerifyRequest request) {
        OtpService.LoginResult result = otp.verify(request.email(), request.code());
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookies.issue(result.token().token(), result.token().expiresAt()).toString())
                .body(new LoginView(result.token().token(), result.token().expiresAt(),
                        CustomerView.of(result.customer()), result.newCustomer()));
    }

    /** Đăng xuất: thu hồi token của phiên này (cookie hoặc Bearer) và xoá cookie (T-58.5). */
    @PostMapping("/api/me/logout")
    public ResponseEntity<Void> logout(@AuthenticationPrincipal Jwt jwt) {
        revocations.revoke(jwt);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookies.clear().toString()).build();
    }

    @GetMapping("/api/me")
    public ResponseEntity<CustomerView> me(@AuthenticationPrincipal Jwt jwt) {
        return customers.findById(Long.valueOf(jwt.getSubject()))
                .map(CustomerView::of)
                .map(ResponseEntity::ok)
                // Token hợp lệ nhưng khách đã bị xoá (US-30): coi như chưa đăng nhập.
                .orElseGet(() -> ResponseEntity.status(HttpStatus.UNAUTHORIZED).build());
    }
}
