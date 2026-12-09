package com.omniai.channel.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.Map;

/**
 * Gắn khách đã đăng nhập vào kết nối /ws/chat (US-13). Trình duyệt không gửi được header khi mở WebSocket, nên widget
 * lấy vé 1 lần ở {@code POST /api/me/ws-ticket} rồi mở {@code /ws/chat?ticket=...} (T-24.7). Vé đúng thì lưu
 * {@code customerId} vào attribute của session; thiếu, sai, đã dùng hoặc hết hạn thì vẫn cho nối như khách vãng lai
 * (không chặn chat). JWT không còn được nhận qua URL: {@code ?token=} bị bỏ qua. Không log vé.
 */
@Component
public class WebChatAuthInterceptor implements HandshakeInterceptor {

    static final String CUSTOMER_ID = "omniai.customerId";
    /** Id khách vãng lai từ cookie omniai_guest (T-58.9): nối lại vẫn cùng hội thoại. */
    static final String GUEST_ID = "omniai.guestId";

    private static final Logger log = LoggerFactory.getLogger(WebChatAuthInterceptor.class);

    private final WsTicketService tickets;

    public WebChatAuthInterceptor(WsTicketService tickets) {
        this.tickets = tickets;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler wsHandler, Map<String, Object> attributes) {
        String ticket = UriComponentsBuilder.fromUri(request.getURI()).build().getQueryParams().getFirst("ticket");
        if (ticket != null && !ticket.isBlank()) {
            tickets.consume(ticket).ifPresentOrElse(
                    id -> attributes.put(CUSTOMER_ID, id),
                    () -> log.info("WebSocket chat: vé không hợp lệ hoặc đã dùng, nối như khách vãng lai"));
        }
        if (!attributes.containsKey(CUSTOMER_ID) && request instanceof ServletServerHttpRequest servlet) {
            // Widget gọi GET /api/chat/history trước khi nối nên cookie thường đã có; chưa có thì dùng id session như cũ.
            String guest = GuestCookies.read(servlet.getServletRequest());
            if (guest != null) {
                attributes.put(GUEST_ID, guest);
            }
        }
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler wsHandler, Exception exception) {
    }
}
