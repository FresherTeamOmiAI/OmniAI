package com.omniai.sim.tiktok;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.List;

/** Cấu hình `sim.*` trong application.yml. */
@ConfigurationProperties(prefix = "sim")
public record SimProperties(
        String appKey,
        String appSecret,
        String redirectUri,
        @DefaultValue("false") boolean autoApprove,
        Shop shop,
        List<String> grantedScopes,
        String defaultWebhookAddress,
        @DefaultValue("7d") Duration accessTokenTtl,
        @DefaultValue("365d") Duration refreshTokenTtl,
        @DefaultValue("5m") Duration timestampSkew,
        RateLimit rateLimit,
        Webhook webhook,
        @DefaultValue Products products,
        @DefaultValue FaultDefaults faults,
        @DefaultValue Audit audit) {

    /**
     * Simulator tự duyệt sản phẩm hub tạo/sửa (US-54, T-54.2).
     *
     * @param delay        kết luận sau chừng này (sàn thật mất vài phút tới vài ngày)
     * @param policyFiles  YAML luật kênh dùng để duyệt, cùng bộ với PolicyEngine của hub; file thiếu thì bỏ qua,
     *                     không file nào đọc được thì dùng luật dựng sẵn (link, số điện thoại, kênh khác, y khoa)
     */
    public record Audit(@DefaultValue("1500ms") Duration delay,
                        @DefaultValue({"../../shared/policies/common.yaml", "../../shared/policies/tiktok.yaml"})
                        List<String> policyFiles) {
    }

    public record Shop(String id, String name, String region, String sellerType, String cipher, String code) {
    }

    /**
     * Nhóm Products (US-50). Kho và danh mục là của shop giả lập; danh mục thật lấy từ Get Categories (chưa giả lập).
     *
     * @param warehouseId kho duy nhất của shop (Get Warehouse List chưa giả lập)
     * @param categories  category_id lá được phép đăng
     */
    public record Products(@DefaultValue("7494049642642500001") String warehouseId,
                           @DefaultValue({"601450", "601451", "601452", "601453", "601454", "601455", "601456",
                                   "601457", "601458", "601459"}) List<String> categories,
                           @DefaultValue("99999") int maxQuantity) {
    }

    /**
     * Lỗi bật sẵn lúc khởi động và sau POST /sim/reset (US-29, T-29.2). POST /sim/faults đổi lúc đang chạy.
     *
     * @param webhookDuplicates số bản gửi thêm của mỗi webhook (0..5)
     * @param webhookReorderMs  mỗi bản chờ thêm ngẫu nhiên 0..n ms để xáo thứ tự
     */
    public record FaultDefaults(@DefaultValue("0") long apiLatencyMs,
                                @DefaultValue("0") long webhookDelayMs,
                                @DefaultValue("0") int webhookDuplicates,
                                @DefaultValue("0") long webhookReorderMs) {
    }

    public record RateLimit(@DefaultValue("50") int maxConcurrent) {
    }

    public record Webhook(@DefaultValue("3s") Duration timeout,
                          @DefaultValue("3") int maxAttempts,
                          @DefaultValue("1s") Duration backoff) {
    }
}
