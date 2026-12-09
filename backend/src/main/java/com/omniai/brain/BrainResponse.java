package com.omniai.brain;

import com.fasterxml.jackson.annotation.JsonCreator;

import java.util.List;

/**
 * Câu trả lời của AI Brain ({@code ChatResponse} của ai-brain).
 *
 * @param products sản phẩm có dòng thẻ trong {@code reply}, đúng thứ tự (T-43.3). Brain cũ không gửi thì rỗng.
 * @param usage    token của lượt gọi LLM (US-42, T-42.1); null khi câu không gọi LLM hoặc Brain cũ
 */
public record BrainResponse(String reply, String provider, List<String> warnings, boolean handoff,
                            List<BrainProduct> products, BrainUsage usage) {

    @JsonCreator
    public BrainResponse {
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
        products = products == null ? List.of() : List.copyOf(products);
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
