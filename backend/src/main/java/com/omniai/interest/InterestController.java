package com.omniai.interest;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Sản phẩm khách quan tâm gần đây (T-59.2).
 * <ul>
 *   <li>{@code /api/internal/customers/{id}/interests}: cho ai-brain, cần {@code X-Internal-Token} và
 *   {@code X-Customer-Context} đúng khách của lượt chat (SecurityConfig, decisions #48, #86).</li>
 *   <li>{@code /api/admin/customers/{id}/interests}: trang danh tính của admin (chỉ ADMIN).</li>
 * </ul>
 */
@RestController
public class InterestController {

    private final CustomerInterests interests;

    public InterestController(CustomerInterests interests) {
        this.interests = interests;
    }

    @GetMapping("/api/internal/customers/{customerId}/interests")
    public CustomerInterests.InterestList forBrain(@PathVariable long customerId,
                                                  @RequestParam(defaultValue = "" + CustomerInterests.DEFAULT_LIMIT) int limit) {
        return interests.recent(customerId, limit);
    }

    @GetMapping("/api/admin/customers/{customerId}/interests")
    public CustomerInterests.InterestList forAdmin(@PathVariable long customerId,
                                                  @RequestParam(defaultValue = "10") int limit) {
        return interests.recent(customerId, limit);
    }
}
