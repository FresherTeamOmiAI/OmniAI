package com.omniai.inbox;

import java.time.Instant;

/** 1 dòng {@code inbound_event} cho admin xem (không kèm payload: có tin nhắn của khách). */
public record InboxEvent(long id, String channel, String eventKey, String status, int attempts, Instant nextAttemptAt,
                         String lastError, Instant createdAt, Instant updatedAt) {
}
