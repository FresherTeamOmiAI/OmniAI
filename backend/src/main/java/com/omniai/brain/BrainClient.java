package com.omniai.brain;

import com.omniai.common.CanonicalMessage;

import java.util.List;

/** Gọi AI Brain (service Python). Tách interface để test router không cần chạy Python. */
public interface BrainClient {

    BrainResponse ask(CanonicalMessage message, List<BrainTurn> history);

    /**
     * Nhờ brain viết lại câu {@code draft} cho đúng luật kênh (US-28, T-28.1), gọi tối đa 1 lần mỗi lượt khi bỏ câu vi
     * phạm bằng code không đủ. Rỗng = không viết lại được (lỗi, brain từ chối): hub dùng câu fallback như trước.
     */
    default java.util.Optional<String> rewrite(CanonicalMessage message, String draft, List<String> rules) {
        return java.util.Optional.empty();
    }
}
