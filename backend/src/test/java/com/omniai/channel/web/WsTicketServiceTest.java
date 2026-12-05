package com.omniai.channel.web;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** Vé mở WebSocket (T-24.7): ngẫu nhiên, dùng 1 lần, hết hạn sau 30 s. */
class WsTicketServiceTest {

    private static final Instant T0 = Instant.parse("2026-12-05T08:00:00Z");

    @SuppressWarnings("unchecked")
    private static WsTicketService service(Clock clock) {
        return new WsTicketService(mock(ObjectProvider.class), "memory", clock);
    }

    @Test
    void ticketIsSingleUse() {
        WsTicketService tickets = service(Clock.fixed(T0, ZoneOffset.UTC));
        String ticket = tickets.issue(7);
        assertThat(ticket).hasSizeGreaterThanOrEqualTo(32);
        assertThat(tickets.issue(7)).isNotEqualTo(ticket);
        assertThat(tickets.consume(ticket)).contains(7L);
        assertThat(tickets.consume(ticket)).isEmpty();
    }

    @Test
    void expiredTicketIsRejected() {
        MovingClock clock = new MovingClock();
        WsTicketService tickets = service(clock);
        String ticket = tickets.issue(7);
        clock.now = T0.plus(WsTicketService.TTL).plusSeconds(1);
        assertThat(tickets.consume(ticket)).isEmpty();
    }

    private static final class MovingClock extends Clock {
        Instant now = T0;

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
