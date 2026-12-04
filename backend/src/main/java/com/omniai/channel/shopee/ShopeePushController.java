package com.omniai.channel.shopee;

import com.omniai.channel.IdempotencyConfig.IdempotencyProperties;
import com.omniai.channel.IdempotencyStore;
import com.omniai.channel.MemoryIdempotencyStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.util.Map;

/**
 * POST /api/channels/shopee/push: hub nhận push Shopee (S2: từ simulator). Owner: ChienPX.
 * Chữ ký là HMAC của {@code callbackUrl + "|" + body}. Sai chữ ký thì từ chối, không trả lời khách.
 * <p>T-21.6 (LucVT): tin chữ của khách (code 10) vào {@link ShopeePushQueue}, trả 200 ngay rồi mới gọi Brain và
 * {@code send_message}; hàng đợi đầy thì 503 để simulator gửi lại. Push đơn (code 3) và vi phạm (code 16) nhanh nên
 * vẫn xử lý ngay trong request: lỗi thì 500 để sàn gửi lại (decisions #76).
 */
@RestController
@RequestMapping("/api/channels/shopee")
public class ShopeePushController {

    private static final Logger log = LoggerFactory.getLogger(ShopeePushController.class);
    private static final long MAX_SKEW_SECONDS = 300;
    private static final Map<String, Object> ACK = Map.of("error", "");

    private final ShopeeChannelProperties properties;
    private final ShopeePushProcessor processor;
    private final ShopeePushQueue queue;
    private final Clock clock;
    private final JsonMapper json = JsonMapper.builder().build();
    private final IdempotencyStore seen;
    private final IdempotencyProperties idem;

    @Autowired
    public ShopeePushController(ShopeeChannelProperties properties, ShopeePushProcessor processor,
                                ShopeePushQueue queue, IdempotencyStore seen, IdempotencyProperties idem) {
        this(properties, processor, queue, Clock.systemUTC(), seen, idem);
    }

    /** Test: chống trùng trong bộ nhớ. */
    ShopeePushController(ShopeeChannelProperties properties, ShopeePushProcessor processor, ShopeePushQueue queue,
                         Clock clock) {
        this(properties, processor, queue, clock, new MemoryIdempotencyStore(),
                new IdempotencyProperties("memory", null, null, null));
    }

    ShopeePushController(ShopeeChannelProperties properties, ShopeePushProcessor processor, ShopeePushQueue queue,
                         Clock clock, IdempotencyStore seen, IdempotencyProperties idem) {
        this.properties = properties;
        this.processor = processor;
        this.queue = queue;
        this.clock = clock;
        this.seen = seen;
        this.idem = idem;
    }

    @PostMapping("/push")
    public ResponseEntity<Map<String, Object>> receive(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String signature,
            @RequestBody(required = false) String rawBody) {
        if (rawBody == null || rawBody.isBlank()) {
            return error(HttpStatus.BAD_REQUEST, "empty_body");
        }
        String expected = ShopeeSign.push(properties.getPushCallbackUrl(), rawBody, properties.getPartnerKey());
        if (!ShopeeSign.equals(expected, signature)) {
            log.warn("Shopee push sai chữ ký, từ chối");
            return error(HttpStatus.UNAUTHORIZED, "error_sign");
        }
        JsonNode push;
        try {
            push = json.readTree(rawBody);
        } catch (RuntimeException e) {
            return error(HttpStatus.BAD_REQUEST, "invalid_payload");
        }
        long skew = Math.abs(clock.instant().getEpochSecond() - push.path("timestamp").asLong(0));
        if (skew > MAX_SKEW_SECONDS) {
            return error(HttpStatus.UNAUTHORIZED, "stale_timestamp");
        }
        String messageId = push.path("data").path("content").path("message_id").asString("");
        String key = "shopee:message:" + push.path("shop_id").asString("") + ":" + messageId;
        if (!messageId.isBlank() && !seen.claim(key, idem.ttl())) {
            log.info("Shopee push {} trùng, bỏ qua", messageId);
            return ResponseEntity.ok(ACK);
        }
        if (ShopeeChatAdapter.isBuyerText(push)) {
            boolean queued = queue.offer(() -> {
                try {
                    processor.onPush(push);
                } catch (RuntimeException e) {
                    // Đã trả 200 nên Shopee không gửi lại; nhả khoá để lần push lặp (nếu có) được xử lý.
                    if (!messageId.isBlank()) {
                        seen.release(key);
                    }
                    log.error("Shopee: xử lý tin {} lỗi: {}", messageId, e.toString());
                }
            });
            if (!queued) {
                if (!messageId.isBlank()) {
                    seen.release(key);
                }
                log.warn("Hàng đợi push Shopee đầy, trả 503 để simulator gửi lại {}", messageId);
                return error(HttpStatus.SERVICE_UNAVAILABLE, "busy");
            }
            return ResponseEntity.ok(ACK);
        }
        try {
            processor.onPush(push);
            return ResponseEntity.ok(ACK);
        } catch (RuntimeException e) {
            if (!messageId.isBlank()) {
                seen.release(key);
            }
            log.error("Shopee: xử lý push lỗi: {}", e.toString());
            return error(HttpStatus.INTERNAL_SERVER_ERROR, "process_failed");
        }
    }


    private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String error) {
        return ResponseEntity.status(status).body(Map.of("error", error));
    }
}
