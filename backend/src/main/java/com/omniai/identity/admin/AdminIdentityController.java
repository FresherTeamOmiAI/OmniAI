package com.omniai.identity.admin;

import com.omniai.common.ChannelType;
import com.omniai.common.PageResponse;
import com.omniai.identity.admin.IdentityAdminService.AuditRow;
import com.omniai.identity.admin.IdentityAdminService.CustomerDetail;
import com.omniai.identity.admin.IdentityAdminService.CustomerSummary;
import com.omniai.identity.admin.IdentityAdminService.SuggestionDetail;
import com.omniai.identity.admin.IdentityAdminService.SuggestionRow;
import com.omniai.identity.admin.IdentityAdminService.View;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.List;
import java.util.Locale;

/**
 * Admin duyệt gộp / tách danh tính (US-38, T-38.2). Basic ADMIN như mọi {@code /api/admin/**} (SecurityConfig); người
 * thao tác ghi vào nhật ký là tên đăng nhập admin. Admin không gắn liên kết thay khách (decisions #82).
 */
@RestController
@RequestMapping("/api/admin/identities")
public class AdminIdentityController {

    static final int MAX_PAGE_SIZE = 100;

    /** Body tuỳ chọn của duyệt / bác / tách. */
    public record NoteRequest(String note) {
    }

    private final IdentityAdminService service;

    public AdminIdentityController(IdentityAdminService service) {
        this.service = service;
    }

    @GetMapping("/suggestions")
    public PageResponse<SuggestionRow> suggestions(@RequestParam(defaultValue = "TO_REVIEW") String view,
                                                   @RequestParam(required = false) String channel,
                                                   @RequestParam(defaultValue = "0") int page,
                                                   @RequestParam(defaultValue = "20") int size) {
        return PageResponse.of(service.suggestions(parse(View.class, view, "view"), parseChannel(channel),
                checkPage(page), checkSize(size)));
    }

    @GetMapping("/suggestions/{id}")
    public SuggestionDetail suggestion(@PathVariable long id) {
        return service.suggestion(id);
    }

    @PostMapping("/suggestions/{id}/approve")
    public SuggestionRow approve(@PathVariable long id, @RequestBody(required = false) NoteRequest body,
                                 Authentication auth) {
        return service.approve(id, auth.getName(), note(body));
    }

    @PostMapping("/suggestions/{id}/reject")
    public SuggestionRow reject(@PathVariable long id, @RequestBody(required = false) NoteRequest body,
                                Authentication auth) {
        return service.reject(id, auth.getName(), note(body));
    }

    @GetMapping("/customers")
    public List<CustomerSummary> customers(@RequestParam(defaultValue = "") String q) {
        return service.searchCustomers(q);
    }

    @GetMapping("/customers/{id}")
    public CustomerDetail customer(@PathVariable long id) {
        return service.customer(id);
    }

    @PostMapping("/customers/{id}/scan")
    public CustomerDetail scan(@PathVariable long id) {
        return service.scan(id);
    }

    @PostMapping("/{identityId}/unlink")
    public AuditRow unlink(@PathVariable long identityId, @RequestBody(required = false) NoteRequest body,
                           Authentication auth) {
        return service.unlink(identityId, auth.getName(), note(body));
    }

    @GetMapping("/audit")
    public PageResponse<AuditRow> audit(@RequestParam(required = false) Long customerId,
                                        @RequestParam(defaultValue = "0") int page,
                                        @RequestParam(defaultValue = "20") int size) {
        return PageResponse.of(service.audit(customerId, checkPage(page), checkSize(size)));
    }

    // ---------- lỗi ----------

    @ExceptionHandler(AdminIdentityErrors.AdminIdentityError.class)
    ProblemDetail adminError(AdminIdentityErrors.AdminIdentityError e) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(e.status(), e.getMessage());
        pd.setProperty("code", e.code());
        return pd;
    }

    @ExceptionHandler({IllegalArgumentException.class, MethodArgumentTypeMismatchException.class})
    ProblemDetail badRequest(Exception e) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
        pd.setProperty("code", "invalid_request");
        return pd;
    }

    private static String note(NoteRequest body) {
        return body == null ? null : body.note();
    }

    private static ChannelType parseChannel(String channel) {
        if (channel == null || channel.isBlank()) {
            return null;
        }
        ChannelType c = parse(ChannelType.class, channel, "channel");
        if (c == ChannelType.WEB) {
            throw new IllegalArgumentException("channel phải là SHOPEE hoặc TIKTOK");
        }
        return c;
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String value, String name) {
        try {
            return Enum.valueOf(type, value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(name + " không hợp lệ: " + value);
        }
    }

    private static int checkPage(int page) {
        if (page < 0) {
            throw new IllegalArgumentException("page phải >= 0");
        }
        return page;
    }

    private static int checkSize(int size) {
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("size phải từ 1 đến " + MAX_PAGE_SIZE);
        }
        return size;
    }
}
