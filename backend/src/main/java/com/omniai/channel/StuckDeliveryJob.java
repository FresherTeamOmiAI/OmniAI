package com.omniai.channel;

import com.omniai.conversation.Conversation;
import com.omniai.conversation.ConversationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * Gửi lại câu bot còn {@code RETRYING} sau restart (T-29.5, US-29).
 * <p>
 * Kênh gửi async (TikTok) thử lại trong bộ nhớ vài giây; tắt app giữa chừng thì câu đó nằm mãi ở RETRYING và khách
 * không nhận được. Job này nhặt các câu RETRYING cũ hơn {@code resend-after} (lâu hơn hẳn lượt thử lại trong bộ nhớ,
 * nên không gửi trùng với lượt đó), gửi lại qua {@link ChannelSender} của kênh với metadata đã lưu của hội thoại:
 * <ul>
 *   <li>Mỗi câu được khoá dòng ({@code FOR UPDATE SKIP LOCKED}) trong lúc gửi, nên nhiều instance cùng chạy thì chỉ
 *       1 nơi gửi; mỗi lần gửi tăng {@code delivery_attempts}.</li>
 *   <li>Gửi được → SENT. Lỗi mà chưa hết {@code max-attempts} → giữ RETRYING, lượt sau thử tiếp. Hết lượt, thiếu
 *       metadata, kênh không gửi chủ động được → FAILED + chuyển nhân viên (DELIVERY_FAILED), như khi gửi lỗi hẳn.</li>
 *   <li>Hội thoại đã ở hàng chờ nhân viên thì không gửi câu bot cũ nữa, chỉ đánh FAILED.</li>
 * </ul>
 */
@Component
public class StuckDeliveryJob {

    private static final Logger log = LoggerFactory.getLogger(StuckDeliveryJob.class);
    private static final int BATCH = 50;
    private static final int MAX_ERROR = 1000;

    record Stuck(long id, long conversationId, String text, int attempts) {
    }

    private final JdbcTemplate jdbc;
    private final ConversationRepository conversations;
    private final List<ChannelSender> senders;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final boolean enabled;
    private final Duration resendAfter;
    private final int maxAttempts;

    public StuckDeliveryJob(JdbcTemplate jdbc, ConversationRepository conversations, List<ChannelSender> senders,
                            PlatformTransactionManager transactions, Clock clock,
                            @Value("${omniai.delivery.resend-enabled:true}") boolean enabled,
                            @Value("${omniai.delivery.resend-after:2m}") Duration resendAfter,
                            @Value("${omniai.delivery.max-attempts:6}") int maxAttempts) {
        this.jdbc = jdbc;
        this.conversations = conversations;
        this.senders = senders;
        this.tx = new TransactionTemplate(transactions);
        this.clock = clock;
        this.enabled = enabled;
        this.resendAfter = resendAfter;
        this.maxAttempts = maxAttempts;
    }

    @Scheduled(initialDelayString = "${omniai.delivery.resend-initial-delay-ms:30000}",
            fixedDelayString = "${omniai.delivery.resend-interval-ms:60000}")
    public void poll() {
        if (!enabled) {
            return;
        }
        try {
            resendStuck();
        } catch (RuntimeException e) {
            log.error("Job gửi lại câu RETRYING lỗi: {}", e.toString());
        }
    }

    /** Gửi lại 1 lượt các câu RETRYING đã quá hạn; trả số câu gửi được. Test gọi trực tiếp. */
    public int resendStuck() {
        List<Long> ids = jdbc.queryForList("""
                SELECT id FROM conversation_message
                 WHERE direction = 'OUT' AND delivery_status = 'RETRYING' AND created_at < ?
                 ORDER BY created_at, id LIMIT ?
                """, Long.class, java.sql.Timestamp.from(clock.instant().minus(resendAfter)), BATCH);
        int sent = 0;
        for (Long id : ids) {
            if (Boolean.TRUE.equals(tx.execute(status -> resendLocked(id)))) {
                sent++;
            }
        }
        return sent;
    }

    /**
     * Khoá dòng trong lúc gửi ({@code FOR UPDATE SKIP LOCKED}): instance khác bỏ qua câu đang được gửi, và khi khoá
     * nhả thì câu đã thành SENT / FAILED hoặc đã tăng lượt. App chết giữa chừng thì transaction rollback, lượt sau gửi
     * lại (ít nhất 1 lần).
     */
    private boolean resendLocked(long id) {
        List<Stuck> rows = jdbc.query("""
                SELECT id, conversation_id, text, delivery_attempts FROM conversation_message
                 WHERE id = ? AND delivery_status = 'RETRYING'
                 FOR UPDATE SKIP LOCKED
                """, (rs, i) -> new Stuck(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getInt(4)), id);
        if (rows.isEmpty()) {
            return false; // instance khác đang gửi, hoặc đã xong
        }
        Stuck s = rows.get(0);
        int attempt = s.attempts() + 1;
        jdbc.update("UPDATE conversation_message SET delivery_attempts = ? WHERE id = ?", attempt, s.id());
        Optional<Conversation> found = conversations.findById(s.conversationId());
        if (found.isEmpty()) {
            return false;
        }
        Conversation c = found.get();
        if (c.getHandoffStatus() != Conversation.HandoffStatus.NONE) {
            markFailed(s, c, "Hội thoại đã chuyển nhân viên, không gửi lại câu bot cũ", false);
            return false;
        }
        Optional<ChannelSender> sender = senders.stream().filter(x -> x.channel() == c.getChannel()).findFirst();
        if (sender.isEmpty()) {
            markFailed(s, c, "Kênh " + c.getChannel() + " không gửi chủ động được", true);
            return false;
        }
        try {
            sender.get().sendText(c.getChannelUserId(), AgentReplyService.metadataOf(c), s.text());
        } catch (IllegalArgumentException e) {
            markFailed(s, c, e.getMessage(), true);
            return false;
        } catch (RuntimeException e) {
            if (attempt >= maxAttempts) {
                log.error("Gửi lại câu {} của hội thoại {} lỗi lần {}/{}, chuyển nhân viên: {}", s.id(), c.getId(),
                        attempt, maxAttempts, e.toString());
                markFailed(s, c, e.toString(), true);
            } else {
                log.warn("Gửi lại câu {} của hội thoại {} lỗi lần {}/{}, lượt sau thử tiếp: {}", s.id(), c.getId(),
                        attempt, maxAttempts, e.toString());
                jdbc.update("UPDATE conversation_message SET delivery_error = ? WHERE id = ?", truncate(e.toString()),
                        s.id());
            }
            return false;
        }
        jdbc.update("UPDATE conversation_message SET delivery_status = 'SENT', delivery_error = NULL WHERE id = ?",
                s.id());
        log.info("Đã gửi lại câu {} (RETRYING sau restart) vào hội thoại {} ở lần {}", s.id(), c.getId(), attempt);
        return true;
    }

    private void markFailed(Stuck s, Conversation c, String error, boolean handoff) {
        jdbc.update("UPDATE conversation_message SET delivery_status = 'FAILED', handoff = TRUE, delivery_error = ? "
                + "WHERE id = ?", truncate(error), s.id());
        if (handoff) {
            conversations.requestHandoff(c.getChannel(), c.getExternalId(), Conversation.HandoffReason.DELIVERY_FAILED,
                    clock.instant());
        }
    }

    private static String truncate(String s) {
        if (s == null) {
            return null;
        }
        return s.length() <= MAX_ERROR ? s : s.substring(0, MAX_ERROR);
    }
}
