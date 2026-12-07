package com.omniai.metrics;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Map;

/**
 * Cấu hình tính chi phí LLM (US-42, T-42.1, decisions #91). {@code omniai.metrics.*} trong application.yml.
 *
 * @param freeTier     true: đang dùng free tier nên chi phí thật là 0đ; vẫn trả chi phí ước tính theo bảng giá để
 *                     biết nếu trả phí thì tốn bao nhiêu
 * @param usdVnd       tỉ giá quy đổi USD → VND
 * @param defaultPrice giá dùng khi model không có trong {@code pricing}
 * @param pricing      giá theo tên model (khớp đúng {@code usage.model} của ai-brain)
 */
@ConfigurationProperties("omniai.metrics")
public record MetricsProperties(boolean freeTier, double usdVnd, Price defaultPrice, Map<String, Price> pricing) {

    /** Giá USD cho 1 triệu token vào / ra. */
    public record Price(double inputPer1m, double outputPer1m) {
    }

    public MetricsProperties {
        if (usdVnd <= 0) {
            throw new IllegalArgumentException("omniai.metrics.usd-vnd phải > 0");
        }
        defaultPrice = defaultPrice == null ? new Price(0, 0) : defaultPrice;
        pricing = pricing == null ? Map.of() : Map.copyOf(pricing);
    }

    public Price priceOf(String model) {
        return model == null ? new Price(0, 0) : pricing.getOrDefault(model, defaultPrice);
    }

    /** Chi phí ước tính (VND) của số token cho 1 model. */
    public double costVnd(String model, long inputTokens, long outputTokens) {
        Price p = priceOf(model);
        return (inputTokens * p.inputPer1m() + outputTokens * p.outputPer1m()) / 1_000_000d * usdVnd;
    }
}
