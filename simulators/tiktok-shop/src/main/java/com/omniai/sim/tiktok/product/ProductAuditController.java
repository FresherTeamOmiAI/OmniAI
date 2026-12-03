package com.omniai.sim.tiktok.product;

import com.omniai.sim.tiktok.common.ApiException;
import com.omniai.sim.tiktok.product.ProductModels.StoredProduct;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Điều khiển duyệt sản phẩm (không phải API sàn, T-54.2): {@code POST /sim/products/{product_id}/audit
 * {"status": "FAILED"|"APPROVED", "reasons": [...]}} ép kết quả ngay và bắn PRODUCT_AUDIT_STATUS_CHANGE, cho test
 * case và demo khi muốn từ chối sản phẩm có mô tả sạch hoặc duyệt lại sản phẩm đã bị từ chối.
 */
@RestController
public class ProductAuditController {

    public record AuditRequest(String status, List<String> reasons) {
    }

    private final ProductAuditor auditor;

    public ProductAuditController(ProductAuditor auditor) {
        this.auditor = auditor;
    }

    @PostMapping("/sim/products/{productId}/audit")
    public ResponseEntity<?> audit(@PathVariable String productId, @RequestBody(required = false) AuditRequest body) {
        String status = body == null || body.status() == null ? "" : body.status().trim().toUpperCase();
        if (!ProductCatalog.FAILED.equals(status) && !ProductCatalog.APPROVED.equals(status)) {
            return ResponseEntity.badRequest().body(Map.of("error", "invalid_request",
                    "message", "status phải là FAILED hoặc APPROVED"));
        }
        try {
            StoredProduct p = auditor.force(productId, status, body.reasons());
            return ResponseEntity.ok(p);
        } catch (ApiException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "not_found",
                    "message", "Không có sản phẩm " + productId));
        }
    }
}
