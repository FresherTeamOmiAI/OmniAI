package com.omniai.metrics;

import com.omniai.common.ChannelType;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Locale;

import com.omniai.conversation.ConversationFilter;

/**
 * Độ trễ & chi phí của bot cho admin (US-42, T-42.1). Basic ADMIN như mọi {@code /api/admin/**}. Mặc định 7 ngày gần
 * nhất (giờ VN), mọi kênh.
 */
@RestController
public class AdminMetricsController {

    static final int DEFAULT_DAYS = 7;

    private final MetricsService service;
    private final Clock clock;

    public AdminMetricsController(MetricsService service, Clock clock) {
        this.service = service;
        this.clock = clock;
    }

    @GetMapping("/api/admin/metrics")
    public MetricsService.Report report(@RequestParam(required = false)
                                        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                        @RequestParam(required = false)
                                        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                        @RequestParam(required = false) String channel) {
        LocalDate end = to != null ? to : LocalDate.now(clock.withZone(ConversationFilter.ZONE));
        LocalDate start = from != null ? from : end.minusDays(DEFAULT_DAYS - 1);
        return service.report(start, end, parseChannel(channel));
    }

    @ExceptionHandler({IllegalArgumentException.class, MethodArgumentTypeMismatchException.class})
    ProblemDetail badRequest(Exception e) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                e instanceof MethodArgumentTypeMismatchException ? "Ngày phải dạng yyyy-MM-dd" : e.getMessage());
        pd.setProperty("code", "invalid_request");
        return pd;
    }

    private static ChannelType parseChannel(String channel) {
        if (channel == null || channel.isBlank()) {
            return null;
        }
        try {
            return ChannelType.valueOf(channel.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("channel không hợp lệ: " + channel);
        }
    }
}
