package com.omniai.inbox;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Bảng {@code inbound_event} (V39) qua JDBC: câu UPDATE ... SKIP LOCKED ... RETURNING không hợp với JPA. Mọi câu
 * ghi kèm điều kiện {@code attempts = :lượt đã nhận}: worker có lease đã hết hạn (và bị worker khác nhận lại) không ghi
 * đè kết quả của lượt mới.
 */
@Repository
public class InboxStore implements Inbox {

    public enum Status { PENDING, PROCESSING, DONE, DEAD }

    /** Dòng vừa nhận để xử lý. {@code attempts} đã gồm lượt này. */
    public record Claimed(long id, String channel, String eventKey, String payload, int attempts) {
    }

    static final int MAX_ERROR = 1000;

    private static final RowMapper<InboxEvent> EVENT = (rs, i) -> new InboxEvent(rs.getLong("id"),
            rs.getString("channel_code"), rs.getString("event_key"), rs.getString("status"), rs.getInt("attempts"),
            instant(rs, "next_attempt_at"), rs.getString("last_error"), instant(rs, "created_at"),
            instant(rs, "updated_at"));
    private static final String EVENT_COLUMNS =
            "id, channel_code, event_key, status, attempts, next_attempt_at, last_error, created_at, updated_at";

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public InboxStore(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public boolean accept(String channel, String eventKey, String payload) {
        Timestamp now = Timestamp.from(clock.instant());
        return jdbc.update("""
                INSERT INTO inbound_event (channel_code, event_key, payload, next_attempt_at, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (channel_code, event_key) DO NOTHING
                """, channel, eventKey, payload, now, now, now) == 1;
    }

    /** Nhận tối đa {@code limit} dòng đến hạn: PENDING tới giờ, hoặc PROCESSING có lease đã hết (worker cũ đã chết). */
    public List<Claimed> claimDue(Instant now, Instant leaseUntil, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        Timestamp at = Timestamp.from(now);
        return jdbc.query("""
                UPDATE inbound_event e
                   SET status = 'PROCESSING', locked_until = ?, attempts = e.attempts + 1, updated_at = ?
                 WHERE e.id IN (SELECT id FROM inbound_event
                                 WHERE (status = 'PENDING' AND next_attempt_at <= ?)
                                    OR (status = 'PROCESSING' AND locked_until <= ?)
                                 ORDER BY id
                                 LIMIT ?
                                 FOR UPDATE SKIP LOCKED)
                RETURNING e.id, e.channel_code, e.event_key, e.payload, e.attempts
                """, (rs, i) -> new Claimed(rs.getLong("id"), rs.getString("channel_code"), rs.getString("event_key"),
                rs.getString("payload"), rs.getInt("attempts")), Timestamp.from(leaseUntil), at, at, at, limit);
    }

    public boolean markDone(Claimed c) {
        return jdbc.update("""
                UPDATE inbound_event SET status = 'DONE', locked_until = NULL, last_error = NULL, updated_at = ?
                 WHERE id = ? AND status = 'PROCESSING' AND attempts = ?
                """, Timestamp.from(clock.instant()), c.id(), c.attempts()) == 1;
    }

    /** Lỗi: hẹn lần sau ({@code retryAt} khác null) hoặc DEAD. */
    public boolean markFailed(Claimed c, String error, Instant retryAt) {
        String status = retryAt == null ? Status.DEAD.name() : Status.PENDING.name();
        Instant now = clock.instant();
        return jdbc.update("""
                UPDATE inbound_event SET status = ?, locked_until = NULL, last_error = ?, next_attempt_at = ?,
                       updated_at = ?
                 WHERE id = ? AND status = 'PROCESSING' AND attempts = ?
                """, status, truncate(error), Timestamp.from(retryAt == null ? now : retryAt), Timestamp.from(now),
                c.id(), c.attempts()) == 1;
    }

    /** Admin thử lại 1 dòng DEAD: về PENDING, đếm lượt lại từ 0. */
    public boolean retryDead(long id) {
        Timestamp now = Timestamp.from(clock.instant());
        return jdbc.update("""
                UPDATE inbound_event SET status = 'PENDING', attempts = 0, next_attempt_at = ?, last_error = NULL,
                       updated_at = ?
                 WHERE id = ? AND status = 'DEAD'
                """, now, now, id) == 1;
    }

    public Optional<InboxEvent> find(long id) {
        return jdbc.query("SELECT " + EVENT_COLUMNS + " FROM inbound_event WHERE id = ?", EVENT, id).stream().findFirst();
    }

    /** Mới nhất trước. {@code status} null = mọi trạng thái. */
    public List<InboxEvent> list(Status status, int page, int size) {
        String where = status == null ? "" : " WHERE status = '" + status.name() + "'"; // enum, không phải chuỗi khách gửi
        return jdbc.query("SELECT " + EVENT_COLUMNS + " FROM inbound_event" + where
                + " ORDER BY updated_at DESC, id DESC LIMIT ? OFFSET ?", EVENT, size, (long) page * size);
    }

    public long count(Status status) {
        Long n = status == null
                ? jdbc.queryForObject("SELECT COUNT(*) FROM inbound_event", Long.class)
                : jdbc.queryForObject("SELECT COUNT(*) FROM inbound_event WHERE status = ?", Long.class, status.name());
        return n == null ? 0 : n;
    }

    /** Số dòng theo trạng thái, đủ 4 khoá. */
    public Map<String, Long> summary() {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (Status s : Status.values()) {
            counts.put(s.name(), 0L);
        }
        jdbc.query("SELECT status, COUNT(*) AS n FROM inbound_event GROUP BY status",
                rs -> {
                    counts.put(rs.getString("status"), rs.getLong("n"));
                });
        return counts;
    }

    /** Xoá DONE cũ hơn {@code doneBefore}, DEAD cũ hơn {@code deadBefore}. */
    public int purge(Instant doneBefore, Instant deadBefore) {
        return jdbc.update("""
                DELETE FROM inbound_event
                 WHERE (status = 'DONE' AND updated_at < ?) OR (status = 'DEAD' AND updated_at < ?)
                """, Timestamp.from(doneBefore), Timestamp.from(deadBefore));
    }

    private static String truncate(String s) {
        if (s == null) {
            return null;
        }
        return s.length() <= MAX_ERROR ? s : s.substring(0, MAX_ERROR);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }
}
