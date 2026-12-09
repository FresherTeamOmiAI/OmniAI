package com.omniai.channel;

import com.omniai.conversation.Conversation;
import com.omniai.conversation.HandoffService;
import com.omniai.conversation.MessageView;
import com.omniai.policy.PolicyEngine;
import com.omniai.policy.PolicyResult;
import com.omniai.policy.PolicyViolation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Admin trả lời thay bot (US-35, T-35.2): nhận hội thoại nếu chưa nhận → chạy câu qua PolicyEngine của kênh (luật như
 * câu bot; bị chặn cả câu thì không gửi, trả vi phạm để admin sửa) → gửi bằng {@link ChannelSender} của đúng kênh →
 * lưu câu với {@code author = AGENT}. Owner: TuTM.
 */
@Service
public class AgentReplyService {

    private static final Logger log = LoggerFactory.getLogger(AgentReplyService.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    static final int MAX_LENGTH = 2000;

    /** Câu admin bị luật kênh chặn cả câu: không gửi. */
    public static class Blocked extends RuntimeException {
        private final List<PolicyViolation> violations;

        Blocked(List<PolicyViolation> violations) {
            super("Câu trả lời vi phạm luật kênh, không gửi");
            this.violations = violations;
        }

        public List<PolicyViolation> violations() {
            return violations;
        }
    }

    /** Kênh không nhận được tin (sàn lỗi, khách web đã đóng chat). */
    public static class NotDelivered extends RuntimeException {
        NotDelivered(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private final HandoffService handoff;
    private final PolicyEngine policy;
    private final List<ChannelSender> senders;

    public AgentReplyService(HandoffService handoff, PolicyEngine policy, List<ChannelSender> senders) {
        this.handoff = handoff;
        this.policy = policy;
        this.senders = senders;
    }

    public MessageView reply(Long conversationId, String admin, String text) {
        if (text == null || text.isBlank() || text.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("Câu trả lời phải có 1–" + MAX_LENGTH + " ký tự");
        }
        Conversation c = handoff.claim(conversationId, admin);
        PolicyResult checked = policy.apply(c.getChannel(), text.trim());
        if (checked.blocked()) {
            throw new Blocked(checked.violations());
        }
        ChannelSender sender = senders.stream().filter(s -> s.channel() == c.getChannel()).findFirst()
                .orElseThrow(() -> new IllegalStateException("Chưa gửi được ra kênh " + c.getChannel()));
        try {
            sender.sendAgentText(c.getChannelUserId(), metadataOf(c), checked.finalText());
        } catch (RuntimeException e) {
            log.warn("Admin {} gửi tin vào hội thoại {} lỗi: {}", admin, conversationId, e.toString());
            throw new NotDelivered("Không gửi được tới khách: " + e.getMessage(), e);
        }
        return handoff.recordAgentReply(conversationId, admin, text.trim(), checked);
    }

    /** Metadata đã lưu của tin khách gần nhất + {@code conversationId} (id hội thoại phía kênh, kênh WEB cần). */
    static Map<String, Object> metadataOf(Conversation c) {
        Map<String, Object> meta = new HashMap<>();
        if (c.getChannelMeta() != null && !c.getChannelMeta().isBlank()) {
            meta.putAll(JSON.readValue(c.getChannelMeta(), new TypeReference<Map<String, Object>>() {
            }));
        }
        meta.put("conversationId", c.getExternalId());
        return meta;
    }
}
