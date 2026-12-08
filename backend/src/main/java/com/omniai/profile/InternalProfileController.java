package com.omniai.profile;

import java.util.Optional;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Hồ sơ da cho ai-brain (US-19): T-19.2 {@code get_customer_profile} đọc, T-19.1 ghi sau khi khách xác nhận và đồng ý
 * trong chat. Dưới /api/internal/** nên cần header {@code X-Internal-Token} (SecurityConfig, decisions #48).
 * {@code customerId} lấy từ {@code ChatRequest.customer_id} (chỉ có khi danh tính kênh đã liên kết). Owner: LucVT.
 */
@RestController
@RequestMapping("/api/internal/customers/{customerId}/profile")
public class InternalProfileController {

    private final SkinProfileService service;
    private final ProfileReadCache cache;

    public InternalProfileController(SkinProfileService service, ProfileReadCache cache) {
        this.service = service;
        this.cache = cache;
    }

    /** T-58.1: nhớ ngắn hạn ({@link ProfileReadCache}), kể cả khi khách chưa có hồ sơ (404). */
    @GetMapping
    public SkinProfileView get(@PathVariable long customerId) {
        Optional<SkinProfileView> cached = cache.get(customerId).orElseGet(() -> {
            Optional<SkinProfileView> loaded;
            try {
                loaded = Optional.of(service.get(customerId));
            } catch (SkinProfileService.ProfileNotFound e) {
                loaded = Optional.empty();
            }
            cache.put(customerId, loaded);
            return loaded;
        });
        return cached.orElseThrow(SkinProfileService.ProfileNotFound::new);
    }

    @PutMapping
    public SkinProfileView save(@PathVariable long customerId, @RequestBody SkinProfileRequest request) {
        return service.save(customerId, request, SkinProfile.Source.CHAT);
    }
}
