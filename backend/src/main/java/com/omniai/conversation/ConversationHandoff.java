package com.omniai.conversation;

import com.omniai.common.CanonicalMessage;

/**
 * Cổng chuyển nhân viên cho {@code MessageRouter} (US-35, T-35.1): hội thoại đang chờ hoặc đã có nhân viên nhận thì
 * bot không trả lời; bot lỗi hoặc khách xin gặp người thì đưa hội thoại vào hàng chờ.
 */
public interface ConversationHandoff {

    /** Không bao giờ chuyển (test, chỗ chưa cần). */
    ConversationHandoff DISABLED = new ConversationHandoff() {
        @Override
        public boolean humanInCharge(CanonicalMessage message) {
            return false;
        }

        @Override
        public void request(CanonicalMessage message, Conversation.HandoffReason reason) {
        }
    };

    /**
     * true khi nhân viên lo hội thoại này, bot im: ASSIGNED, hoặc WAITING vì khách xin gặp người / gửi lỗi.
     * WAITING chỉ vì Brain lỗi (chưa ai nhận) thì false: bot vẫn thử trả lời.
     */
    boolean humanInCharge(CanonicalMessage message);

    /** Đưa hội thoại vào hàng chờ (NONE → WAITING; đang ASSIGNED thì giữ người nhận). */
    void request(CanonicalMessage message, Conversation.HandoffReason reason);

    /** Brain đã trả lời được: hội thoại đang WAITING vì BRAIN_ERROR (chưa ai nhận) thì về NONE. */
    default void brainRecovered(CanonicalMessage message) {
    }
}
