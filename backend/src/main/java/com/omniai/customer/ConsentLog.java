package com.omniai.customer;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

/**
 * Nhật ký consent tối thiểu (US-30, SRS G-03): mã ẩn danh {@code customer.privacy_ref}, loại, hành động, thời điểm.
 * Ghi trong transaction của bên gọi. Không có khách thì không ghi gì.
 */
@Component
public class ConsentLog {

    /** REMINDER: nhắc mua lại & hạn dùng trên web (US-39, V41). */
    public enum Type { PERSONAL_DATA, CHANNEL_LINK, HEALTH_DATA, REMINDER }

    public enum Action { GRANTED, WITHDRAWN }

    public record Entry(Type type, Action action, Instant at) {
    }

    private final JdbcTemplate jdbc;

    public ConsentLog(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void record(long customerId, Type type, Action action, Instant at) {
        jdbc.update("INSERT INTO consent_log (subject_ref, consent_type, action, occurred_at) "
                + "SELECT privacy_ref, ?, ?, ? FROM customer WHERE id = ?",
                type.name(), action.name(), OffsetDateTime.ofInstant(at, ZoneOffset.UTC), customerId);
    }

    public List<Entry> history(long customerId) {
        return jdbc.query("SELECT l.consent_type, l.action, l.occurred_at FROM consent_log l "
                        + "JOIN customer c ON c.privacy_ref = l.subject_ref WHERE c.id = ? ORDER BY l.occurred_at, l.id",
                (rs, i) -> new Entry(Type.valueOf(rs.getString(1)), Action.valueOf(rs.getString(2)),
                        rs.getObject(3, OffsetDateTime.class).toInstant()),
                customerId);
    }

    /** Mã ẩn danh của khách, null nếu không có khách. */
    public UUID subjectRef(long customerId) {
        List<UUID> refs = jdbc.queryForList("SELECT privacy_ref FROM customer WHERE id = ?", UUID.class, customerId);
        return refs.isEmpty() ? null : refs.get(0);
    }
}
