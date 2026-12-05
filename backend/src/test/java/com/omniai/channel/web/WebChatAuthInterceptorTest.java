package com.omniai.channel.web;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.socket.WebSocketHandler;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Handshake /ws/chat (T-24.7): vé 1 lần hợp lệ thì gắn customerId; thiếu, sai, đã dùng thì vẫn nối như khách vãng lai.
 * JWT trên URL ({@code ?token=}) không còn được nhận.
 */
class WebChatAuthInterceptorTest {

    @SuppressWarnings("unchecked")
    private final WsTicketService tickets = new WsTicketService(mock(ObjectProvider.class), "memory", Clock.systemUTC());
    private final WebChatAuthInterceptor interceptor = new WebChatAuthInterceptor(tickets);

    @Test
    void validTicketAddsCustomerIdOnlyOnce() {
        String ticket = tickets.issue(42);
        assertThat(handshake("ticket=" + ticket)).containsEntry(WebChatAuthInterceptor.CUSTOMER_ID, 42L);
        // Dùng lại vé (vd. lộ trong log) thì không gắn được khách nữa.
        assertThat(handshake("ticket=" + ticket)).isEmpty();
    }

    @Test
    void missingOrUnknownTicketStaysAnonymous() {
        assertThat(handshake(null)).isEmpty();
        assertThat(handshake("ticket=")).isEmpty();
        assertThat(handshake("ticket=khong-co-ve-nay")).isEmpty();
    }

    @Test
    void jwtInQueryStringIsIgnored() {
        assertThat(handshake("token=eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiI0MiJ9.x")).isEmpty();
    }

    private Map<String, Object> handshake(String query) {
        MockHttpServletRequest servlet = new MockHttpServletRequest("GET", "/ws/chat");
        servlet.setQueryString(query);
        Map<String, Object> attributes = new HashMap<>();
        boolean accepted = interceptor.beforeHandshake(new ServletServerHttpRequest(servlet),
                new ServletServerHttpResponse(new MockHttpServletResponse()), mock(WebSocketHandler.class), attributes);
        assertThat(accepted).isTrue();
        return attributes;
    }
}
