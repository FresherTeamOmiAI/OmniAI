package com.omniai.reminder;

import com.omniai.common.Problems;
import com.omniai.reminder.ReminderService.Reminders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Nhắc mua lại & hạn dùng của người mua (T-39.2, US-39). Dưới /api/me/** nên cần JWT người mua; chỉ web gọi.
 */
@RestController
public class MeReminderController {

    /** {@code enabled}: bật / tắt nhắc (consent REMINDER). */
    public record ConsentRequest(Boolean enabled) {
    }

    private final ReminderService reminders;

    public MeReminderController(ReminderService reminders) {
        this.reminders = reminders;
    }

    @GetMapping("/api/me/reminders")
    public Reminders list(@AuthenticationPrincipal Jwt jwt) {
        return reminders.list(Long.parseLong(jwt.getSubject()));
    }

    @PutMapping("/api/me/reminders/consent")
    public ResponseEntity<?> consent(@AuthenticationPrincipal Jwt jwt, @RequestBody ConsentRequest body) {
        if (body == null || body.enabled() == null) {
            return ResponseEntity.badRequest().body(Problems.of(HttpStatus.BAD_REQUEST, "Yêu cầu không hợp lệ",
                    "Thiếu trường enabled (true / false)"));
        }
        return ResponseEntity.ok(reminders.setEnabled(Long.parseLong(jwt.getSubject()), body.enabled()));
    }

    @PostMapping("/api/me/reminders/{id}/dismiss")
    public ResponseEntity<Void> dismiss(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
        reminders.dismiss(Long.parseLong(jwt.getSubject()), id);
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(ReminderService.ReminderNotFound.class)
    ProblemDetail notFound(ReminderService.ReminderNotFound e) {
        return Problems.of(HttpStatus.NOT_FOUND, "Không tìm thấy", e.getMessage(), "reminder_not_found");
    }
}
