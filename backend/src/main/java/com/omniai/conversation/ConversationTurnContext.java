package com.omniai.conversation;

import com.omniai.brain.BrainTurn;
import com.omniai.common.CanonicalMessage;
import com.omniai.conversation.Conversation.HandoffStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Trạng thái chuyển nhân viên + các lượt trước của 1 tin, đọc trong 1 transaction (T-58.1, decisions #97).
 *
 * <p>Trước đây {@link HandoffService#humanInCharge} và {@link ConversationHistory#before} mỗi cái 1 transaction và đều
 * tra lại dòng conversation: trên DB ở xa (Supabase ~170 ms mỗi vòng) tốn 5 vòng mạng cho mỗi tin chat. Ở đây 3 vòng
 * (1 SELECT conversation, 1 SELECT tin, COMMIT), kết quả giống hệt 2 cách cũ:
 * <ul>
 *   <li>nhân viên đang lo: tra theo {@link ConversationService#externalIdOf} (như HandoffService);</li>
 *   <li>lịch sử: chỉ khi tin có {@code conversationId} (như ConversationHistory), đúng người gửi.</li>
 * </ul>
 */
@Service
public class ConversationTurnContext {

    /** {@code earlier}: lượt đã xong của cuộc chat, không gồm tin đang xử lý. */
    public record TurnContext(boolean humanInCharge, List<BrainTurn> earlier) {
    }

    private final ConversationRepository conversations;
    private final ConversationMessageRepository messages;

    public ConversationTurnContext(ConversationRepository conversations, ConversationMessageRepository messages) {
        this.conversations = conversations;
        this.messages = messages;
    }

    @Transactional(readOnly = true)
    public TurnContext load(CanonicalMessage message) {
        Conversation conversation = conversations
                .findByChannelAndExternalId(message.channel(), ConversationService.externalIdOf(message))
                .orElse(null);
        boolean human = conversation != null && conversation.getHandoffStatus() != null
                && conversation.getHandoffStatus() != HandoffStatus.NONE;
        List<BrainTurn> earlier = message.conversationId() == null
                ? List.of()
                : ConversationHistory.turnsOf(conversation, message, messages);
        return new TurnContext(human, earlier);
    }
}
