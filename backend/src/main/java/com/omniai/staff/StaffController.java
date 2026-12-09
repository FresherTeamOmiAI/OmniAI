package com.omniai.staff;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Đăng nhập màn admin bằng tài khoản nhân viên + quản lý nhân viên (T-58.6, decisions #105).
 * <ul>
 *   <li>{@code POST /api/admin/session} mở công khai: đúng mật khẩu thì đặt cookie {@code omniai_staff}.</li>
 *   <li>{@code GET /api/admin/session}: ai đang đăng nhập (ADMIN hoặc AGENT); {@code DELETE}: đăng xuất, thu hồi phiên.</li>
 *   <li>{@code /api/admin/staff/**}: chỉ ADMIN.</li>
 * </ul>
 */
@RestController
public class StaffController {

    public record LoginRequest(String username, String password) {
    }

    public record Me(String username, StaffAccount.Role role) {
    }

    public record CreateRequest(String username, String password, StaffAccount.Role role) {
    }

    public record UpdateRequest(Boolean active, StaffAccount.Role role) {
    }

    public record PasswordRequest(String password) {
    }

    private final StaffService staff;
    private final StaffSessions sessions;

    public StaffController(StaffService staff, StaffSessions sessions) {
        this.staff = staff;
        this.sessions = sessions;
    }

    @PostMapping("/api/admin/session")
    public ResponseEntity<Me> login(@RequestBody LoginRequest request) {
        return staff.authenticate(request.username(), request.password())
                .map(a -> ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, sessions.issue(a).toString())
                        .body(new Me(a.getUsername(), a.getRole())))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.UNAUTHORIZED).build());
    }

    @GetMapping("/api/admin/session")
    public Me me(Authentication auth) {
        StaffAccount.Role role = auth.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN")) ? StaffAccount.Role.ADMIN : StaffAccount.Role.AGENT;
        return new Me(auth.getName(), role);
    }

    @DeleteMapping("/api/admin/session")
    public ResponseEntity<Void> logout(Authentication auth, HttpServletRequest request) {
        if (auth.getCredentials() instanceof Jwt jwt) {
            sessions.revoke(jwt);
        }
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, sessions.clear().toString()).build();
    }

    @GetMapping("/api/admin/staff")
    public List<StaffService.StaffView> list() {
        return staff.list();
    }

    @PostMapping("/api/admin/staff")
    public ResponseEntity<StaffService.StaffView> create(@RequestBody CreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(staff.create(request.username(), request.password(), request.role()));
    }

    @PatchMapping("/api/admin/staff/{id}")
    public StaffService.StaffView update(@PathVariable long id, @RequestBody UpdateRequest request, Authentication auth) {
        return staff.update(id, request.active(), request.role(), auth.getName());
    }

    @PostMapping("/api/admin/staff/{id}/password")
    public ResponseEntity<Void> password(@PathVariable long id, @RequestBody PasswordRequest request) {
        staff.resetPassword(id, request.password());
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(StaffService.StaffError.class)
    ResponseEntity<ProblemDetail> error(StaffService.StaffError e) {
        HttpStatus status = e.conflict() ? HttpStatus.CONFLICT : HttpStatus.BAD_REQUEST;
        return ResponseEntity.status(status).body(ProblemDetail.forStatusAndDetail(status, e.getMessage()));
    }
}
