package com.omniai.brain;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Câu trả lời của AI Brain ({@code ChatResponse} của ai-brain).
 *
 * @param products     sản phẩm có dòng thẻ trong {@code reply}, đúng thứ tự (T-43.3). Brain cũ không gửi thì rỗng.
 * @param usage        token của lượt gọi LLM (US-42, T-42.1); null khi câu không gọi LLM hoặc Brain cũ
 * @param focusSku     SKU duy nhất khách nêu trong câu (T-59.2); hub ghi vào sản phẩm khách quan tâm. Có thể null.
 * @param orderRequest khách nhờ lên đơn trên kênh sàn (T-59.3); null khi không
 */
public record BrainResponse(String reply, String provider, List<String> warnings, boolean handoff,
                            List<BrainProduct> products, BrainUsage usage,
                            @JsonProperty("focus_sku") String focusSku,
                            @JsonProperty("order_request") BrainOrderRequest orderRequest) {

    @JsonCreator
    public BrainResponse {
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
        products = products == null ? List.of() : List.copyOf(products);
    }

    public BrainResponse(String reply, String provider, List<String> warnings, boolean handoff,
                         List<BrainProduct> products, BrainUsage usage) {
        this(reply, provider, warnings, handoff, products, usage, null, null);
    }

    public BrainResponse(String reply, String provider, List<String> warnings, boolean handoff,
                         List<BrainProduct> products) {
        this(reply, provider, warnings, handoff, products, null);
    }

    public BrainResponse(String reply, String provider, List<String> warnings, boolean handoff) {
        this(reply, provider, warnings, handoff, List.of());
    }

    public static BrainResponse unavailable() {
        return new BrainResponse("Dạ, hệ thống tư vấn đang bận, nhân viên của shop sẽ phản hồi bạn sớm nhất ạ.",
                "none", List.of(), true);
    }
}
