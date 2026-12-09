package com.omniai.conversation;

import com.omniai.common.ChannelType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

public interface ConversationRepository extends JpaRepository<Conversation, Long>, JpaSpecificationExecutor<Conversation> {

    /** Số liệu cho 1 trang danh sách (T-14.2): 1 câu SQL cho cả trang, không N+1. */
    interface Stats {
        Long getConversationId();

        /** Câu bot bị policy can thiệp: có luật vi phạm hoặc bị chặn. */
        long getFlaggedCount();

        long getHandoffCount();

        /** Tin cuối cùng (IN hoặc OUT) để xem nhanh ở inbox. */
        String getLastText();
    }

    @Query(value = """
            SELECT c.id AS conversationId,
                   (SELECT COUNT(*) FROM conversation_message m
                     WHERE m.conversation_id = c.id AND m.direction = 'OUT'
                       AND (m.blocked OR EXISTS (SELECT 1 FROM message_violation v WHERE v.message_id = m.id))
                   ) AS flaggedCount,
                   (SELECT COUNT(*) FROM conversation_message m
                     WHERE m.conversation_id = c.id AND m.direction = 'OUT' AND m.handoff) AS handoffCount,
                   (SELECT m.text FROM conversation_message m WHERE m.conversation_id = c.id
                     ORDER BY m.created_at DESC, m.id DESC LIMIT 1) AS lastText
              FROM conversation c
             WHERE c.id IN (:ids)
            """, nativeQuery = true)
    List<Stats> statsOf(Collection<Long> ids);

    /** Kết quả của {@link #upsertAndCheck}: id hội thoại và tin này đã được lưu trước đó chưa. */
    interface Upserted {
        Long getId();

        Boolean getDuplicate();
    }

    /**
     * Tạo hội thoại nếu chưa có (ON CONFLICT: 2 tin đầu của cùng hội thoại đến đồng thời không tạo 2 dòng hay làm hỏng
     * transaction), trả id, và kiểm luôn tin (chiều, mã tin) đã lưu chưa, trong 1 câu SQL (T-58.1): trước đây là 2 câu,
     * mỗi câu 1 vòng mạng tới DB ở xa (~170 ms). Bảng tin không bị sửa trong câu này nên EXISTS đọc đúng dữ liệu đã có.
     */
    @Query(value = """
            WITH c AS (
                INSERT INTO conversation (channel, external_id, channel_user_id, customer_id, started_at, last_message_at,
                                          message_count, channel_meta)
                VALUES (:channel, :externalId, :channelUserId, :customerId, :at, :at, 0, :channelMeta)
                ON CONFLICT (channel, external_id) DO UPDATE
                    SET customer_id = COALESCE(EXCLUDED.customer_id, conversation.customer_id),
                        channel_meta = COALESCE(EXCLUDED.channel_meta, conversation.channel_meta)
                RETURNING id)
            SELECT c.id AS id,
                   EXISTS (SELECT 1 FROM conversation_message m
                            WHERE m.conversation_id = c.id AND m.direction = :direction
                              AND m.message_id = :messageId) AS duplicate
              FROM c
            """, nativeQuery = true)
    Upserted upsertAndCheck(String channel, String externalId, String channelUserId, Long customerId, Instant at,
                            String channelMeta, String direction, String messageId);

    /**
     * Chuyển sang chờ nhân viên (US-35). Đang ASSIGNED thì giữ người đã nhận, chỉ đổi lý do / mốc; trả số dòng đổi.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE Conversation c
               SET c.handoffStatus = CASE WHEN c.handoffStatus = com.omniai.conversation.Conversation.HandoffStatus.NONE
                                          THEN com.omniai.conversation.Conversation.HandoffStatus.WAITING
                                          ELSE c.handoffStatus END,
                   c.handoffReason = :reason,
                   c.handoffAt = CASE WHEN c.handoffStatus = com.omniai.conversation.Conversation.HandoffStatus.NONE
                                      THEN :at ELSE c.handoffAt END
             WHERE c.channel = :channel AND c.externalId = :externalId
            """)
    int requestHandoff(ChannelType channel, String externalId, Conversation.HandoffReason reason, Instant at);

    @Query("SELECT c.handoffStatus FROM Conversation c WHERE c.channel = :channel AND c.externalId = :externalId")
    java.util.Optional<Conversation.HandoffStatus> handoffStatusOf(ChannelType channel, String externalId);

    /**
     * Bot trả lời lại được: gỡ hội thoại khỏi hàng chờ nếu nó chỉ chờ vì Brain lỗi và chưa admin nào nhận.
     * Khách xin gặp người, gửi lỗi, hay admin đã nhận thì giữ nguyên. Trả số dòng đổi.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE Conversation c
               SET c.handoffStatus = com.omniai.conversation.Conversation.HandoffStatus.NONE
             WHERE c.channel = :channel AND c.externalId = :externalId
               AND c.handoffStatus = com.omniai.conversation.Conversation.HandoffStatus.WAITING
               AND c.handoffReason = com.omniai.conversation.Conversation.HandoffReason.BRAIN_ERROR
            """)
    int clearBrainErrorHandoff(ChannelType channel, String externalId);

    /** Hàng chờ nhân viên: WAITING trước ASSIGNED không quan trọng, xếp theo lúc chuyển, cũ trước. */
    org.springframework.data.domain.Page<Conversation> findByHandoffStatusIn(
            Collection<Conversation.HandoffStatus> statuses, org.springframework.data.domain.Pageable pageable);

    /** Khoá dòng khi admin nhận / trả / trả lời để 2 admin không cùng nhận một hội thoại. */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM Conversation c WHERE c.id = :id")
    java.util.Optional<Conversation> lockById(Long id);

    /** Tăng số tin và dời mốc tin cuối (không lùi khi tin đến trễ). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE Conversation c
               SET c.messageCount = c.messageCount + 1,
                   c.lastMessageAt = CASE WHEN c.lastMessageAt < :at THEN :at ELSE c.lastMessageAt END
             WHERE c.id = :id
            """)
    void touch(Long id, Instant at);

    java.util.Optional<Conversation> findByChannelAndExternalId(ChannelType channel, String externalId);

    /** Hội thoại của 1 khách ở mọi kênh, mới nhất trước (T-58.9). */
    java.util.List<Conversation> findByCustomerIdOrderByLastMessageAtDesc(Long customerId);

    /** Xoá tin của hội thoại trước khi xoá hội thoại (DB có CASCADE, gọi rõ để không phụ thuộc thứ tự flush của JPA). */
    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.data.jpa.repository.Query(value = "DELETE FROM conversation_message WHERE conversation_id = :id", nativeQuery = true)
    int deleteMessagesOf(@org.springframework.data.repository.query.Param("id") Long id);
}
