package com.omniai.identity;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Mã liên kết OMNI phía web (US-22, T-22.1): lấy mã (T-22.2) và xác nhận/từ chối yêu cầu liên kết (T-22.4);
 * liên kết bằng mã đơn sàn (US-26); gợi ý liên kết xác suất (US-37, T-37.4).
 * Nằm dưới /api/me nên cần JWT của khách; {@code customerId} = {@code sub}.
 */
@RestController
public class MeLinkController {

    public record ConfirmRequest(
            @NotNull(message = "Cần đồng ý xử lý dữ liệu cá nhân")
            @AssertTrue(message = "Cần đồng ý xử lý dữ liệu cá nhân") Boolean consent) {
    }

    /** US-26: mã đơn sàn + 3 số cuối SĐT nhận hàng + đồng ý. */
    public record OrderClaimRequest(String channel, String orderId, String phoneLast3,
            @NotNull(message = "Cần đồng ý xử lý dữ liệu cá nhân")
            @AssertTrue(message = "Cần đồng ý xử lý dữ liệu cá nhân") Boolean consent) {
    }

    private final LinkCodeService links;
    private final OrderClaimService orderClaims;
    private final LinkSuggestionService suggestions;

    public MeLinkController(LinkCodeService links, OrderClaimService orderClaims, LinkSuggestionService suggestions) {
        this.links = links;
        this.orderClaims = orderClaims;
        this.suggestions = suggestions;
    }

    /** US-37, UC-11: "có phải bạn cũng mua ở X?". Chỉ gợi ý, không gắn gì cho tới khi khách xác nhận. */
    @GetMapping("/api/me/link-suggestions")
    public List<LinkSuggestionService.SuggestionView> suggestions(@AuthenticationPrincipal Jwt jwt) {
        return suggestions.list(customerId(jwt));
    }

    @PostMapping("/api/me/link-suggestions/{id}/confirm")
    public LinkCodeService.Linked confirmSuggestion(@AuthenticationPrincipal Jwt jwt, @PathVariable long id,
                                                    @Valid @RequestBody ConfirmRequest request) {
        return suggestions.confirm(customerId(jwt), id);
    }

    @PostMapping("/api/me/link-suggestions/{id}/reject")
    public ResponseEntity<Void> rejectSuggestion(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
        suggestions.reject(customerId(jwt), id);
        return ResponseEntity.noContent().build();
    }

    /** Liên kết bằng mã đơn (US-26, UC-10). 200 kèm kênh + người mua đã che. */
    @PostMapping("/api/me/order-claims")
    public LinkCodeService.Linked claimOrder(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody OrderClaimRequest request) {
        return orderClaims.claim(customerId(jwt), request.channel(), request.orderId(), request.phoneLast3());
    }

    @PostMapping("/api/me/link-codes")
    public ResponseEntity<LinkCodeService.LinkCodeIssued> issue(@AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.status(HttpStatus.CREATED).body(links.issue(customerId(jwt)));
    }

    @GetMapping("/api/me/link-requests")
    public List<LinkCodeService.LinkRequestView> pending(@AuthenticationPrincipal Jwt jwt) {
        return links.pending(customerId(jwt));
    }

    @PostMapping("/api/me/link-requests/{id}/confirm")
    public LinkCodeService.Linked confirm(@AuthenticationPrincipal Jwt jwt, @PathVariable long id,
                                          @Valid @RequestBody ConfirmRequest request) {
        return links.confirm(customerId(jwt), id);
    }

    @PostMapping("/api/me/link-requests/{id}/reject")
    public ResponseEntity<Void> reject(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
        links.reject(customerId(jwt), id);
        return ResponseEntity.noContent().build();
    }

    private static long customerId(Jwt jwt) {
        return Long.parseLong(jwt.getSubject());
    }
}
