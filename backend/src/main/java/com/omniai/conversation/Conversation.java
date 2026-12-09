package com.omniai.conversation;

import com.omniai.common.ChannelType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * Một hội thoại trên một kênh (bảng conversation, V11). Khóa tự nhiên: (channel, externalId),
 * với externalId = {@code CanonicalMessage.conversationId}. Owner: TuTM.
 */
@Entity
@Table(name = "conversation")
@Getter
@Setter
@NoArgsConstructor
public class Conversation {

    /** NONE: bot trả lời; WAITING: chờ nhân viên, bot ngừng trả lời; ASSIGNED: nhân viên đã nhận (US-35, V32). */
    public enum HandoffStatus { NONE, WAITING, ASSIGNED }

    /** Vì sao hội thoại chuyển nhân viên lần gần nhất. */
    public enum HandoffReason { BRAIN_ERROR, CUSTOMER_REQUEST, DELIVERY_FAILED, ADMIN }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ChannelType channel;

    @Column(name = "external_id", nullable = false)
    private String externalId;

    @Column(name = "channel_user_id", nullable = false)
    private String channelUserId;

    /** Null khi danh tính kênh chưa liên kết với khách (US-13, US-22). */
    @Column(name = "customer_id")
    private Long customerId;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "last_message_at", nullable = false)
    private Instant lastMessageAt;

    /** Số dòng tin (IN + OUT). */
    @Column(name = "message_count", nullable = false)
    private int messageCount;

    @Enumerated(EnumType.STRING)
    @Column(name = "handoff_status", nullable = false, length = 10)
    private HandoffStatus handoffStatus = HandoffStatus.NONE;

    @Enumerated(EnumType.STRING)
    @Column(name = "handoff_reason", length = 20)
    private HandoffReason handoffReason;

    @Column(name = "handoff_at")
    private Instant handoffAt;

    /** Tên đăng nhập admin đã nhận hội thoại. */
    @Column(name = "assigned_to", length = 100)
    private String assignedTo;

    @Column(name = "assigned_at")
    private Instant assignedAt;

    /** Metadata (JSON) của tin khách gần nhất, để admin gửi lại đúng hội thoại trên sàn. */
    @Column(name = "channel_meta", columnDefinition = "text")
    private String channelMeta;

    /**
     * Bot có phải im không (US-35): admin đã nhận, hoặc đang chờ vì khách xin gặp người / gửi lỗi. Chờ chỉ vì Brain
     * lỗi mà chưa ai nhận thì bot vẫn thử trả lời, trả lời được thì {@code MessageRouter} gỡ khỏi hàng chờ.
     */
    public boolean botSilenced() {
        return handoffStatus == HandoffStatus.ASSIGNED
                || handoffStatus == HandoffStatus.WAITING && handoffReason != HandoffReason.BRAIN_ERROR;
    }
}
