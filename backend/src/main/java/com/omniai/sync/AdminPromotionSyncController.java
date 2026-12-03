package com.omniai.sync;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Trạng thái đồng bộ khuyến mãi ra sàn (T-52.1, US-52). Cần Basic ADMIN như mọi {@code /api/admin/**}.
 */
@RestController
@RequestMapping("/api/admin/sync/promotions")
public class AdminPromotionSyncController {

    /** {@code status}: PENDING / SYNCED / FAILED / UNSUPPORTED; {@code desired}: LIVE (đang bật) / OFF (tắt, xoá, hết hạn). */
    public record PromotionSyncView(Long promotionId, String channel, String desired, String status, String externalId,
                                    int attempts, String lastError, Instant syncedAt, Instant updatedAt) {
        static PromotionSyncView of(PromotionSyncState s) {
            return new PromotionSyncView(s.getPromotionId(), s.getChannel(), s.getDesired().name(), s.getStatus().name(),
                    s.getExternalId(), s.getAttempts(), s.getLastError(), s.getSyncedAt(), s.getUpdatedAt());
        }
    }

    private final PromotionSyncService service;

    public AdminPromotionSyncController(PromotionSyncService service) {
        this.service = service;
    }

    /** {@code ids}: tối đa 100 id khuyến mãi; khuyến mãi chưa từng xếp đồng bộ (vd. kênh WEB) không có dòng. */
    @GetMapping
    public ResponseEntity<?> byIds(@RequestParam List<Long> ids) {
        if (ids.isEmpty() || ids.size() > 100) {
            return ResponseEntity.badRequest().body(Map.of("error", "ids phải có 1 tới 100 phần tử"));
        }
        return ResponseEntity.ok(service.of(ids).stream().map(PromotionSyncView::of).toList());
    }

    @PostMapping("/{promotionId}/retry")
    public ResponseEntity<PromotionSyncView> retry(@PathVariable Long promotionId) {
        return service.retry(promotionId).map(PromotionSyncView::of).map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/channels")
    public List<String> channels() {
        return service.connectedChannels();
    }
}
