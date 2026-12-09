package com.omniai.inbox;

import com.omniai.common.Problems;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Admin xem inbox webhook và thử lại event DEAD (T-29.4). Không trả payload: có tin nhắn của khách.
 * <ul>
 *   <li>{@code GET /api/admin/inbox/summary}: số dòng theo trạng thái.</li>
 *   <li>{@code GET /api/admin/inbox?status=DEAD&page=0&size=20}: mới nhất trước.</li>
 *   <li>{@code POST /api/admin/inbox/{id}/retry}: DEAD → PENDING; dòng không DEAD là 409.</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/admin/inbox")
public class AdminInboxController {

    static final int MAX_SIZE = 100;

    private final InboxStore store;

    public AdminInboxController(InboxStore store) {
        this.store = store;
    }

    public record Page(List<InboxEvent> items, int page, int size, long total) {
    }

    @GetMapping("/summary")
    public Map<String, Long> summary() {
        return store.summary();
    }

    @GetMapping
    public Page list(@RequestParam(required = false) String status, @RequestParam(defaultValue = "0") int page,
                     @RequestParam(defaultValue = "20") int size) {
        if (page < 0 || size < 1 || size > MAX_SIZE) {
            throw new IllegalArgumentException("page >= 0, size trong 1.." + MAX_SIZE);
        }
        InboxStore.Status s = parse(status);
        return new Page(store.list(s, page, size), page, size, store.count(s));
    }

    @PostMapping("/{id}/retry")
    public ResponseEntity<?> retry(@PathVariable long id) {
        if (store.retryDead(id)) {
            return ResponseEntity.ok(store.find(id).orElseThrow());
        }
        return store.find(id)
                .<ResponseEntity<?>>map(e -> ResponseEntity.status(HttpStatus.CONFLICT).body(Problems.of(
                        HttpStatus.CONFLICT, "Không thử lại được", "Chỉ thử lại được event DEAD (đang " + e.status() + ")",
                        "inbox_not_dead")))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND).body(Problems.of(HttpStatus.NOT_FOUND,
                        "Không tìm thấy", "Không có event " + id, "inbox_not_found")));
    }

    @org.springframework.web.bind.annotation.ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return Problems.of(HttpStatus.BAD_REQUEST, "Yêu cầu không hợp lệ", e.getMessage(), "invalid_request");
    }

    private static InboxStore.Status parse(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        try {
            return InboxStore.Status.valueOf(status.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("status phải là PENDING, PROCESSING, DONE hoặc DEAD");
        }
    }
}
