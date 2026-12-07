package com.omniai.channel.web;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** {@code POST /api/me/ws-ticket} (JWT người mua): đổi JWT lấy vé 1 lần để mở /ws/chat?ticket= (T-24.7). */
@RestController
public class WsTicketController {

    public record TicketView(String ticket, long expiresInSeconds) {
    }

    private final WsTicketService tickets;

    public WsTicketController(WsTicketService tickets) {
        this.tickets = tickets;
    }

    @PostMapping("/api/me/ws-ticket")
    public TicketView issue(@AuthenticationPrincipal Jwt jwt) {
        return new TicketView(tickets.issue(Long.parseLong(jwt.getSubject())), WsTicketService.TTL.toSeconds());
    }
}
