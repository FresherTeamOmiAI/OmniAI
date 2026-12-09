package com.omniai.channel.web;

import com.omniai.channel.ChannelAdapter;
import com.omniai.channel.ChannelSender;
import com.omniai.channel.MessageRouter;
import com.omniai.common.BotReply;
import com.omniai.common.CanonicalMessage;
import com.omniai.common.ChannelType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Kênh chat trên website demo qua WebSocket /ws/chat. Owner: TuTM.
 * Khách đã đăng nhập (JWT qua {@code ?token=}, {@link WebChatAuthInterceptor}, US-13): channelUserId = customer id,
 * hội thoại {@code web:c<customerId>} nên nối lại vẫn cùng hội thoại. Khách vãng lai: channelUserId = WebSocket session id.
 * <p>
 * Cũng là {@link ChannelSender} của kênh WEB (US-35, T-35.2): admin trả lời thay bot thì đẩy frame {@link AgentFrame}
 * tới mọi tab đang mở của hội thoại đó. Tab nằm ở instance khác thì đẩy qua {@link WebPushBus} (Redis pub/sub, T-58.7).
 */
@Component
public class WebChatAdapter extends TextWebSocketHandler implements ChannelAdapter<WebChatAdapter.Inbound>, ChannelSender {

    private static final Logger log = LoggerFactory.getLogger(WebChatAdapter.class);

    /** Payload đã kèm session (và customerId nếu đã đăng nhập) để chuyển sang CanonicalMessage. */
    public record Inbound(String sessionId, WebChatInbound body, Long customerId, String clientIp, String guestId) {
        public Inbound(String sessionId, WebChatInbound body, Long customerId, String clientIp) {
            this(sessionId, body, customerId, clientIp, null);
        }

        public Inbound(String sessionId, WebChatInbound body, Long customerId) {
            this(sessionId, body, customerId, null, null);
        }

        public Inbound(String sessionId, WebChatInbound body) {
            this(sessionId, body, null, null, null);
        }
    }

    /** Frame lỗi gửi về widget: {"error":"invalid_message","messageId":...}. messageId null nếu JSON hỏng. */
    public record ErrorReply(String error, String messageId) {
        static final String INVALID_MESSAGE = "invalid_message";

        static ErrorReply invalidMessage(String messageId) {
            return new ErrorReply(INVALID_MESSAGE, messageId);
        }
    }

    /** Câu nhân viên gửi chủ động vào widget; {@code agent = true} để widget hiện là nhân viên, không phải bot. */
    public record AgentFrame(String messageId, ChannelType channel, String finalText, boolean agent, boolean handoff,
                             List<Object> products) {
    }

    private final MessageRouter router;
    private final JsonMapper jsonMapper;
    /** Hội thoại → các session đang mở (1 khách có thể mở nhiều tab). */
    private final Map<String, Set<WebSocketSession>> sessions = new ConcurrentHashMap<>();
    /**
     * Khoá gửi theo session: WebSocketSession không cho 2 luồng gửi cùng lúc (câu bot và câu nhân viên có thể trùng
     * lúc). Dùng ReentrantLock thay {@code synchronized} vì chạy trên virtual thread (T-57.4): Java 21 ghim virtual
     * thread vào carrier khi chờ I/O trong khối synchronized.
     */
    private final Map<String, ReentrantLock> sendLocks = new ConcurrentHashMap<>();

    private final WebPushBus bus;

    /** Chỉ 1 instance, không Redis (test đơn vị). */
    public WebChatAdapter(MessageRouter router, JsonMapper jsonMapper) {
        this(router, jsonMapper, new WebPushBus(null, null));
    }

    @org.springframework.beans.factory.annotation.Autowired
    public WebChatAdapter(MessageRouter router, JsonMapper jsonMapper, WebPushBus bus) {
        this.router = router;
        this.jsonMapper = jsonMapper;
        this.bus = bus;
        bus.onDeliver(this::deliverLocal);
    }

    /** Frame từ instance khác (WebPushBus): đẩy tới các tab của hội thoại đang mở ở instance này. */
    private void deliverLocal(String conversation, String frameJson) {
        TextMessage message = new TextMessage(frameJson);
        for (WebSocketSession session : sessions.getOrDefault(conversation, Set.of())) {
            try {
                sendIfOpen(session, message);
            } catch (Exception e) {
                log.warn("Không gửi được tin từ instance khác tới session {}: {}", session.getId(), e.toString());
            }
        }
    }

    @Override
    public ChannelType channel() {
        return ChannelType.WEB;
    }

    @Override
    public CanonicalMessage toCanonical(Inbound payload) {
        String rawMessageId = payload.body() != null ? payload.body().messageId() : null;
        String messageId = (rawMessageId != null && !rawMessageId.isBlank())
                ? rawMessageId
                : UUID.randomUUID().toString();
        String text = payload.body() != null ? payload.body().text() : "";
        Long customerId = payload.customerId();
        String guest = payload.guestId();
        // Khách vãng lai có cookie omniai_guest (T-58.9) thì giữ 1 hội thoại qua các lần nối lại.
        String channelUserId = customerId != null ? customerId.toString() : guest != null ? "g-" + guest : payload.sessionId();
        String conversationId = customerId != null ? "web:c" + customerId : guest != null ? "web:g" + guest : "web:" + payload.sessionId();
        return new CanonicalMessage(
                messageId,
                ChannelType.WEB,
                channelUserId,
                customerId,
                conversationId,
                text,
                Instant.now(),
                // IP để rate limit khách vãng lai theo IP (T-24.4): khách đổi session là thành người gửi mới.
                payload.clientIp() == null ? Map.of() : Map.of("clientIp", payload.clientIp()));
    }

    /** Id hội thoại của session: đã đăng nhập theo khách, vãng lai theo session. */
    static String conversationOf(WebSocketSession session) {
        Object customerId = session.getAttributes().get(WebChatAuthInterceptor.CUSTOMER_ID);
        if (customerId instanceof Long id) {
            return "web:c" + id;
        }
        Object guest = session.getAttributes().get(WebChatAuthInterceptor.GUEST_ID);
        return guest instanceof String g ? "web:g" + g : "web:" + session.getId();
    }

    @Override
    public void sendText(String channelUserId, Map<String, Object> metadata, String text) {
        Object conversationId = metadata.get("conversationId");
        Set<WebSocketSession> open = conversationId == null ? Set.of()
                : sessions.getOrDefault(conversationId.toString(), Set.of());
        AgentFrame frame = new AgentFrame("agent-" + UUID.randomUUID(), ChannelType.WEB, text, true, false, List.of());
        int sent = 0;
        for (WebSocketSession session : open) {
            try {
                if (sendIfOpen(session, frame)) {
                    sent++;
                }
            } catch (Exception e) {
                log.warn("Không gửi được tin nhân viên tới session {}: {}", session.getId(), e.toString());
            }
        }
        if (sent == 0 && (conversationId == null || !bus.publishRemote(conversationId.toString(), toJson(frame)))) {
            throw new IllegalStateException("Khách không còn mở khung chat");
        }
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        sessions.computeIfAbsent(conversationOf(session), k -> ConcurrentHashMap.newKeySet()).add(session);
        bus.online(conversationOf(session));
        log.info("WebSocket chat mở kết nối: session={}, đăng nhập={}", session.getId(),
                session.getAttributes().containsKey(WebChatAuthInterceptor.CUSTOMER_ID));
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        WebChatInbound body;
        try {
            body = jsonMapper.readValue(message.getPayload(), WebChatInbound.class);
        } catch (Exception e) {
            log.warn("Tin nhắn không đúng định dạng JSON từ session {}: {}", session.getId(), e.getMessage());
            send(session, ErrorReply.invalidMessage(null));
            return;
        }

        if (body == null || body.text() == null || body.text().isBlank()) {
            send(session, ErrorReply.invalidMessage(body != null ? body.messageId() : null));
            return;
        }

        Long customerId = session.getAttributes().get(WebChatAuthInterceptor.CUSTOMER_ID) instanceof Long id ? id : null;
        String guest = customerId == null && session.getAttributes().get(WebChatAuthInterceptor.GUEST_ID) instanceof String g ? g : null;
        BotReply reply = router.handle(toCanonical(new Inbound(session.getId(), body, customerId, clientIp(session), guest)));
        send(session, WebReply.of(reply));
    }

    private static String clientIp(WebSocketSession session) {
        try {
            InetSocketAddress remote = session.getRemoteAddress();
            return remote == null || remote.getAddress() == null ? null : remote.getAddress().getHostAddress();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private void send(WebSocketSession session, Object payload) throws Exception {
        sendIfOpen(session, payload);
    }

    private String toJson(Object payload) {
        try {
            return jsonMapper.writeValueAsString(payload);
        } catch (RuntimeException e) {
            throw new IllegalStateException("Không chuyển được frame sang JSON", e);
        }
    }

    /** Gửi 1 frame dưới khoá của session; false nếu session đã đóng. */
    private boolean sendIfOpen(WebSocketSession session, Object payload) throws Exception {
        TextMessage message = payload instanceof TextMessage m ? m : new TextMessage(jsonMapper.writeValueAsString(payload));
        ReentrantLock lock = sendLocks.computeIfAbsent(session.getId(), id -> new ReentrantLock());
        lock.lock();
        try {
            if (!session.isOpen()) {
                return false;
            }
            session.sendMessage(message);
            return true;
        } finally {
            lock.unlock();
        }
    }

    /** Số khoá gửi đang giữ, để test kiểm khoá được dọn khi đóng kết nối. */
    int sendLockCount() {
        return sendLocks.size();
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        sessions.computeIfPresent(conversationOf(session), (k, set) -> {
            set.remove(session);
            if (set.isEmpty()) {
                bus.offline(k);
                return null;
            }
            return set;
        });
        sendLocks.remove(session.getId());
        log.info("WebSocket chat đóng kết nối: session={}, status={}", session.getId(), status);
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) throws Exception {
        log.warn("Lỗi transport WebSocket session {}: {}", session.getId(), exception.getMessage());
        if (session.isOpen()) {
            session.close(CloseStatus.SERVER_ERROR);
        }
    }
}
