package com.omniai.conversation;

import com.omniai.common.CanonicalMessage;
import com.omniai.conversation.Conversation.HandoffReason;
import com.omniai.conversation.Conversation.HandoffStatus;
import com.omniai.conversation.ConversationMessage.Author;
import com.omniai.conversation.ConversationMessage.DeliveryStatus;
import com.omniai.conversation.ConversationMessage.Direction;
import com.omniai.policy.PolicyResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Chuyển nhân viên (US-35, T-35.1): trạng thái NONE → WAITING (bot lỗi, khách xin gặp người, gửi tin lỗi) →
 * ASSIGNED (admin nhận) → NONE (admin trả cho bot). Admin trả lời thay bot ghi câu OUT với {@code author = AGENT}
 * (T-35.2, gửi ra kênh ở {@code channel.AgentReplyService}). Owner: TuTM.
 */
@Service
public class HandoffService implements ConversationHandoff {

    private static final Logger log = LoggerFactory.getLogger(HandoffService.class);
    private static final List<HandoffStatus> OPEN = List.of(HandoffStatus.WAITING, HandoffStatus.ASSIGNED);
    private static final Sort QUEUE_SORT = Sort.by(Sort.Order.asc("handoffAt"), Sort.Order.asc("id"));

    /** Hội thoại không có. */
    public static class NotFound extends RuntimeException {
        public NotFound(Long id) {
            super("Không có hội thoại " + id);
        }
    }

    /** Hội thoại đã có admin khác nhận. */
    public static class AssignedToOther extends RuntimeException {
        private final String assignedTo;

        public AssignedToOther(String assignedTo) {
            super("Hội thoại đang do " + assignedTo + " xử lý");
            this.assignedTo = assignedTo;
        }

        public String assignedTo() {
            return assignedTo;
        }
    }

    private final ConversationRepository conversations;
    private final ConversationMessageRepository messages;
    private final Clock clock;

    public HandoffService(ConversationRepository conversations, ConversationMessageRepository messages, Clock clock) {
        this.conversations = conversations;
        this.messages = messages;
        this.clock = clock;
    }

    // ---------- cho MessageRouter ----------

    @Override
    @Transactional(readOnly = true)
    public boolean humanInCharge(CanonicalMessage message) {
        return conversations.findByChannelAndExternalId(message.channel(), ConversationService.externalIdOf(message))
                .map(Conversation::botSilenced)
                .orElse(false);
    }

    @Override
    @Transactional
    public void brainRecovered(CanonicalMessage message) {
        String externalId = ConversationService.externalIdOf(message);
        if (conversations.clearBrainErrorHandoff(message.channel(), externalId) > 0) {
            log.info("Hội thoại {}:{} về lại bot: Brain đã trả lời được", message.channel(), externalId);
        }
    }

    @Override
    @Transactional
    public void request(CanonicalMessage message, HandoffReason reason) {
        int changed = conversations.requestHandoff(message.channel(), ConversationService.externalIdOf(message),
                reason, clock.instant());
        if (changed == 0) {
            log.warn("Không có hội thoại để chuyển nhân viên: {}:{}", message.channel(), message.messageId());
        } else {
            log.info("Hội thoại {}:{} chuyển nhân viên ({})", message.channel(),
                    ConversationService.externalIdOf(message), reason);
        }
    }

    // ---------- cho admin ----------

    /** Hàng chờ: hội thoại WAITING / ASSIGNED, chuyển trước đứng trước. */
    @Transactional(readOnly = true)
    public Page<ConversationView> queue(int page, int size) {
        Page<Conversation> result = conversations.findByHandoffStatusIn(OPEN, PageRequest.of(page, size, QUEUE_SORT));
        Map<Long, ConversationRepository.Stats> stats = result.isEmpty() ? Map.of()
                : conversations.statsOf(result.map(Conversation::getId).getContent()).stream()
                .collect(Collectors.toMap(ConversationRepository.Stats::getConversationId, Function.identity()));
        return result.map(c -> ConversationView.of(c, stats.get(c.getId())));
    }

    /**
     * Admin nhận hội thoại. Đang NONE (admin chủ động vào) thì lý do ADMIN. Admin khác đã nhận thì
     * {@link AssignedToOther}; chính admin đó nhận lại thì không đổi gì.
     */
    @Transactional
    public Conversation claim(Long id, String admin) {
        Conversation c = conversations.lockById(id).orElseThrow(() -> new NotFound(id));
        if (c.getHandoffStatus() == HandoffStatus.ASSIGNED) {
            if (admin.equals(c.getAssignedTo())) {
                return c;
            }
            throw new AssignedToOther(c.getAssignedTo());
        }
        Instant now = clock.instant();
        if (c.getHandoffStatus() == HandoffStatus.NONE) {
            c.setHandoffReason(HandoffReason.ADMIN);
            c.setHandoffAt(now);
        }
        c.setHandoffStatus(HandoffStatus.ASSIGNED);
        c.setAssignedTo(admin);
        c.setAssignedAt(now);
        return c;
    }

    /** Trả hội thoại cho bot: tin khách sau đó lại đi AI Brain. */
    @Transactional
    public Conversation release(Long id) {
        Conversation c = conversations.lockById(id).orElseThrow(() -> new NotFound(id));
        c.setHandoffStatus(HandoffStatus.NONE);
        c.setAssignedTo(null);
        c.setAssignedAt(null);
        return c;
    }

    @Transactional(readOnly = true)
    public Conversation get(Long id) {
        return conversations.findById(id).orElseThrow(() -> new NotFound(id));
    }

    /** Lưu câu admin đã gửi ra kênh (author AGENT, đã qua PolicyEngine). */
    @Transactional
    public MessageView recordAgentReply(Long conversationId, String admin, String rawText, PolicyResult checked) {
        ConversationMessage row = new ConversationMessage();
        row.setConversationId(conversationId);
        row.setDirection(Direction.OUT);
        row.setMessageId("agent-" + UUID.randomUUID());
        row.setText(checked.finalText());
        row.setRawText(rawText);
        row.setBlocked(false);
        row.setHandoff(false);
        row.setAuthor(Author.AGENT);
        row.setAgentName(admin);
        row.setDeliveryStatus(DeliveryStatus.SENT);
        row.setDeliveryAttempts(1);
        row.setCreatedAt(clock.instant());
        checked.violations().forEach(v -> row.getViolations().add(StoredViolation.of(v)));
        messages.save(row);
        conversations.touch(conversationId, row.getCreatedAt());
        return MessageView.of(row);
    }
}
