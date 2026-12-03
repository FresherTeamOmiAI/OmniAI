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

    /** true khi hội thoại của tin này đang WAITING hoặc ASSIGNED: nhân viên lo, bot im. */
    boolean humanInCharge(CanonicalMessage message);

    /** Đưa hội thoại vào hàng chờ (NONE → WAITING; đang ASSIGNED thì giữ người nhận). */
    void request(CanonicalMessage message, Conversation.HandoffReason reason);
}
