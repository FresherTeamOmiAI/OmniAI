package com.omniai.privacy;

import com.omniai.identity.SessionCookies;
import com.omniai.identity.TokenRevocations;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Trang dữ liệu cá nhân của người mua (US-30, UC-12). Dưới /api/me nên cần JWT; khách = {@code sub}. Owner: LucVT.
 */
@RestController
public class MePrivacyController {

    /** Bước xác nhận thứ 2: khách gõ lại email tài khoản. */
    public record EraseRequest(@NotBlank(message = "Cần gõ lại email tài khoản để xác nhận") String confirmEmail) {
    }

    private final PersonalDataService service;
    private final TokenRevocations revocations;
    private final SessionCookies cookies;

    public MePrivacyController(PersonalDataService service, TokenRevocations revocations, SessionCookies cookies) {
        this.service = service;
        this.revocations = revocations;
        this.cookies = cookies;
    }

    @GetMapping("/api/me/data")
    public PersonalDataService.Overview overview(@AuthenticationPrincipal Jwt jwt) {
        return service.overview(customerId(jwt));
    }

    /** Tải về toàn bộ dữ liệu dạng JSON (file đính kèm). */
    @GetMapping("/api/me/data/export")
    public ResponseEntity<PersonalDataService.Export> export(@AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"omniai-du-lieu-ca-nhan.json\"")
                .contentType(MediaType.APPLICATION_JSON)
                .body(service.export(customerId(jwt)));
    }

    @DeleteMapping("/api/me/identities/{id}")
    public ResponseEntity<Void> unlink(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
        service.unlink(customerId(jwt), id);
        return ResponseEntity.noContent().build();
    }

    /** Xoá tài khoản: mọi phiên của khách (mọi máy) hết hiệu lực ngay, cookie bị xoá (T-58.5). */
    @PostMapping("/api/me/data/erase")
    public ResponseEntity<PersonalDataService.Erased> erase(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody EraseRequest request) {
        PersonalDataService.Erased erased = service.erase(customerId(jwt), request.confirmEmail());
        revocations.revokeAll(customerId(jwt));
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, cookies.clear().toString()).body(erased);
    }

    private static long customerId(Jwt jwt) {
        return Long.parseLong(jwt.getSubject());
    }
}
