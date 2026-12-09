package com.omniai.sim.shopee;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.List;

/** Cấu hình `sim.*` trong application.yml. Khóa test, không phải khóa sàn thật. */
@ConfigurationProperties(prefix = "sim")
public record SimProperties(
        @DefaultValue("2000001") long partnerId,
        @DefaultValue("test-partner-key") String partnerKey,
        @DefaultValue("10001") long shopId,
        @DefaultValue("OmniAI Beauty (simulator)") String shopName,
        @DefaultValue("test-access-token") String accessToken,
        @DefaultValue("http://127.0.0.1:8080/api/channels/shopee/push") String pushCallbackUrl,
        @DefaultValue Push push,
        @DefaultValue Datasource datasource,
        @DefaultValue Faults faults,
        @DefaultValue Review review) {

    /**
     * Tự duyệt item sau add_item / update_item (US-54, T-54.1): chờ {@code delay} rồi kiểm theo {@code policyFiles}
     * (YAML luật kênh dùng chung với hub). Không đọc được file nào thì dùng luật dựng sẵn.
     */
    public record Review(@DefaultValue("1500ms") Duration delay, List<String> policyFiles) {
    }

    /**
     * Lỗi bật sẵn khi đẩy push (US-29, T-29.2). {@code pushDuplicates}: số bản gửi thêm (0..5), gửi song song;
     * {@code pushReorderMs}: mỗi bản chờ thêm ngẫu nhiên 0..n ms để xáo thứ tự.
     */
    public record Faults(@DefaultValue("0") long pushDelayMs,
                         @DefaultValue("0") int pushDuplicates,
                         @DefaultValue("0") long pushReorderMs) {
    }

    /** Gửi push tới hub: hết {@code timeout} hoặc không 2xx thì gửi lại, tối đa {@code maxAttempts} lần. */
    public record Push(@DefaultValue("30s") Duration timeout,
                       @DefaultValue("3") int maxAttempts,
                       @DefaultValue("1s") Duration backoff) {
    }

    /** Postgres của simulator, không dùng database của hub. */
    public record Datasource(@DefaultValue("jdbc:postgresql://localhost:5432/shopee") String url,
                             @DefaultValue("omniai") String username,
                             @DefaultValue("omniai") String password) {
    }
}
