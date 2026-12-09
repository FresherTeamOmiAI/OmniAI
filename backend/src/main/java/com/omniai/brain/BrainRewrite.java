package com.omniai.brain;

import java.util.Optional;

/**
 * Kết quả POST /rewrite của AI Brain (US-28). {@code reply} rỗng = không viết lại được (lỗi, brain bỏ câu bịa số);
 * {@code usage} là token đã tốn cho lượt viết lại, kể cả khi câu bị bỏ (T-42.1 bổ sung), null khi không gọi LLM.
 */
public record BrainRewrite(String reply, BrainUsage usage) {

    public static final BrainRewrite NONE = new BrainRewrite(null, null);

    public Optional<String> text() {
        return reply == null || reply.isBlank() ? Optional.empty() : Optional.of(reply.strip());
    }
}
