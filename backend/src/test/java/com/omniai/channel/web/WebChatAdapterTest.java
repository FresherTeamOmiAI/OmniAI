package com.omniai.channel.web;

import com.omniai.channel.MessageRouter;
import com.omniai.common.BotReply;
import com.omniai.common.CanonicalMessage;
import com.omniai.common.ChannelType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WebChatAdapterTest {

    private MessageRouter router;
    private JsonMapper jsonMapper;
    private WebChatAdapter adapter;
    private WebSocketSession session;

    @BeforeEach
    void setUp() {
        router = mock(MessageRouter.class);
        jsonMapper = JsonMapper.builder().build();
        adapter = new WebChatAdapter(router, jsonMapper);
        session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn("sess-123");
        when(session.isOpen()).thenReturn(true);
    }

    /** T-58.9: khách vãng lai có cookie omniai_guest thì giữ 1 hội thoại qua các lần nối lại (khác session id). */
    @Test
    void guestCookieKeepsOneConversationAcrossSessions() {
        WebChatInbound body = new WebChatInbound("m1", "Xin chào");
        var first = adapter.toCanonical(new WebChatAdapter.Inbound("session-1", body, null, null, "11111111-2222-3333-4444-555555555555"));
        var second = adapter.toCanonical(new WebChatAdapter.Inbound("session-2", body, null, null, "11111111-2222-3333-4444-555555555555"));
        assertThat(first.conversationId()).isEqualTo("web:g11111111-2222-3333-4444-555555555555").isEqualTo(second.conversationId());
        assertThat(first.channelUserId()).isEqualTo("g-11111111-2222-3333-4444-555555555555");
        // Không có cookie thì như trước: theo session.
        assertThat(adapter.toCanonical(new WebChatAdapter.Inbound("session-3", body)).conversationId()).isEqualTo("web:session-3");
    }

    @Test
    void channelIsWeb() {
        assertThat(adapter.channel()).isEqualTo(ChannelType.WEB);
    }

    @Test
    void toCanonicalPreservesProvidedMessageId() {
        WebChatInbound body = new WebChatInbound("custom-msg-id", "Xin chào shop");
        CanonicalMessage msg = adapter.toCanonical(new WebChatAdapter.Inbound("sess-1", body));

        assertThat(msg.messageId()).isEqualTo("custom-msg-id");
        assertThat(msg.channel()).isEqualTo(ChannelType.WEB);
        assertThat(msg.channelUserId()).isEqualTo("sess-1");
        assertThat(msg.conversationId()).isEqualTo("web:sess-1");
        assertThat(msg.customerId()).isNull();
        assertThat(msg.text()).isEqualTo("Xin chào shop");
        assertThat(msg.receivedAt()).isNotNull();
    }

    @Test
    void toCanonicalUsesCustomerIdWhenLoggedIn() {
        WebChatInbound body = new WebChatInbound("m-login", "Mình da dầu");
        CanonicalMessage msg = adapter.toCanonical(new WebChatAdapter.Inbound("sess-9", body, 42L));

        assertThat(msg.channelUserId()).isEqualTo("42");
        assertThat(msg.customerId()).isEqualTo(42L);
        assertThat(msg.conversationId()).isEqualTo("web:c42");
    }

    @Test
    void handleTextMessageReadsCustomerIdFromHandshakeAttributes() throws Exception {
        when(session.getAttributes()).thenReturn(new java.util.HashMap<>(java.util.Map.of(WebChatAuthInterceptor.CUSTOMER_ID, 7L)));
        when(router.handle(any(CanonicalMessage.class)))
                .thenReturn(new BotReply("m-7", ChannelType.WEB, "Raw", "Dạ", List.of(), false, false));

        adapter.handleTextMessage(session, new TextMessage("""
                {"messageId": "m-7", "text": "Chào shop"}
                """));

        ArgumentCaptor<CanonicalMessage> captor = ArgumentCaptor.forClass(CanonicalMessage.class);
        verify(router).handle(captor.capture());
        assertThat(captor.getValue().customerId()).isEqualTo(7L);
        assertThat(captor.getValue().conversationId()).isEqualTo("web:c7");
    }

    @Test
    void toCanonicalGeneratesUuidWhenMessageIdNullOrBlank() {
        WebChatInbound nullId = new WebChatInbound(null, "Hỏi giá kem");
        CanonicalMessage msg1 = adapter.toCanonical(new WebChatAdapter.Inbound("sess-2", nullId));
        assertThat(msg1.messageId()).isNotBlank();

        WebChatInbound blankId = new WebChatInbound("   ", "Hỏi giá kem");
        CanonicalMessage msg2 = adapter.toCanonical(new WebChatAdapter.Inbound("sess-2", blankId));
        assertThat(msg2.messageId()).isNotBlank().isNotEqualTo("   ");
    }

    @Test
    void handleTextMessageRoutesAndSendsBotReply() throws Exception {
        BotReply mockReply = new BotReply("msg-1", ChannelType.WEB, "Raw", "Dạ chào bạn", List.of(), false, false);
        when(router.handle(any(CanonicalMessage.class))).thenReturn(mockReply);

        String jsonPayload = """
                {"messageId": "msg-1", "text": "Chào shop mỹ phẩm"}
                """;
        adapter.handleTextMessage(session, new TextMessage(jsonPayload));

        ArgumentCaptor<CanonicalMessage> captor = ArgumentCaptor.forClass(CanonicalMessage.class);
        verify(router).handle(captor.capture());
        CanonicalMessage captured = captor.getValue();
        assertThat(captured.messageId()).isEqualTo("msg-1");
        assertThat(captured.channel()).isEqualTo(ChannelType.WEB);
        assertThat(captured.channelUserId()).isEqualTo("sess-123");
        assertThat(captured.text()).isEqualTo("Chào shop mỹ phẩm");

        ArgumentCaptor<TextMessage> textCaptor = ArgumentCaptor.forClass(TextMessage.class);
        verify(session).sendMessage(textCaptor.capture());
        assertThat(textCaptor.getValue().getPayload()).contains("Dạ chào bạn");
    }

    @Test
    void handleTextMessageRepliesInvalidMessageForBlankOrNullText() throws Exception {
        adapter.handleTextMessage(session, new TextMessage("""
                {"messageId": "m1", "text": "   "}
                """));
        adapter.handleTextMessage(session, new TextMessage("""
                {"messageId": "m2", "text": null}
                """));

        verify(router, never()).handle(any());
        ArgumentCaptor<TextMessage> captor = ArgumentCaptor.forClass(TextMessage.class);
        verify(session, times(2)).sendMessage(captor.capture());
        assertThat(captor.getAllValues().get(0).getPayload())
                .contains("\"error\":\"invalid_message\"").contains("\"messageId\":\"m1\"");
        assertThat(captor.getAllValues().get(1).getPayload())
                .contains("\"error\":\"invalid_message\"").contains("\"messageId\":\"m2\"");
    }

    @Test
    void handleTextMessageRepliesInvalidMessageForMalformedJsonWithoutClosing() throws Exception {
        adapter.handleTextMessage(session, new TextMessage("not-a-valid-json"));

        verify(router, never()).handle(any());
        ArgumentCaptor<TextMessage> captor = ArgumentCaptor.forClass(TextMessage.class);
        verify(session).sendMessage(captor.capture());
        assertThat(captor.getValue().getPayload()).contains("\"error\":\"invalid_message\"");
        verify(session, never()).close(any());
    }

    @Test
    void handleTransportErrorClosesOpenSession() throws Exception {
        adapter.handleTransportError(session, new RuntimeException("connection reset"));

        verify(session).close(CloseStatus.SERVER_ERROR);
    }

    @Test
    void guiDongThoiTuNhieuVirtualThreadKhongChongNhauVaDonKhoaKhiDong() throws Exception {
        // T-57.4: câu bot và câu nhân viên có thể gửi cùng lúc vào 1 session; WebSocketSession không cho gửi song song.
        java.util.concurrent.atomic.AtomicInteger inFlight = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger maxInFlight = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger sent = new java.util.concurrent.atomic.AtomicInteger();
        when(session.getAttributes()).thenReturn(new java.util.HashMap<>());
        org.mockito.Mockito.doAnswer(inv -> {
            maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
            Thread.sleep(2);
            inFlight.decrementAndGet();
            sent.incrementAndGet();
            return null;
        }).when(session).sendMessage(any());
        when(router.handle(any(CanonicalMessage.class)))
                .thenReturn(new BotReply("m", ChannelType.WEB, "Raw", "Dạ", List.of(), false, false));
        adapter.afterConnectionEstablished(session);

        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 20; i++) {
                int n = i;
                pool.submit(() -> {
                    if (n % 2 == 0) {
                        adapter.handleTextMessage(session, new TextMessage("{\"messageId\":\"m" + n + "\",\"text\":\"chào\"}"));
                    } else {
                        adapter.sendText("sess-123", java.util.Map.of("conversationId", "web:sess-123"), "Nhân viên đây");
                    }
                    return null;
                });
            }
        }

        assertThat(sent.get()).isEqualTo(20);
        assertThat(maxInFlight.get()).isEqualTo(1);
        assertThat(adapter.sendLockCount()).isEqualTo(1);
        adapter.afterConnectionClosed(session, CloseStatus.NORMAL);
        assertThat(adapter.sendLockCount()).isZero();
    }
}
