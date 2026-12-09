package com.omniai.channel.web;

import com.omniai.channel.MessageRouter;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T-58.7 (decisions #106): 2 instance backend dùng chung 1 Redis. Khách mở widget ở instance B, nhân viên trả lời qua
 * instance A: câu vẫn tới widget (Redis pub/sub). Khách đóng tab thì A báo không gửi được như trước.
 * Mỗi "instance" là 1 WebChatAdapter + 1 WebPushBus với kết nối Redis riêng.
 */
class WebPushBusIT {

    private static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);
    private static LettuceConnectionFactory factoryA;
    private static LettuceConnectionFactory factoryB;

    @BeforeAll
    static void start() {
        REDIS.start();
        factoryA = factory();
        factoryB = factory();
    }

    private static LettuceConnectionFactory factory() {
        LettuceConnectionFactory f = new LettuceConnectionFactory(new RedisStandaloneConfiguration(REDIS.getHost(), REDIS.getMappedPort(6379)));
        f.afterPropertiesSet();
        f.start();
        return f;
    }

    @AfterAll
    static void stop() {
        factoryA.destroy();
        factoryB.destroy();
        REDIS.stop();
    }

    private static WebSocketSession customerSession(long customerId) {
        WebSocketSession session = mock(WebSocketSession.class);
        Map<String, Object> attrs = new HashMap<>();
        attrs.put(WebChatAuthInterceptor.CUSTOMER_ID, customerId);
        when(session.getAttributes()).thenReturn(attrs);
        when(session.getId()).thenReturn("s-" + customerId);
        when(session.isOpen()).thenReturn(true);
        return session;
    }

    @Test
    void agentReplyOnOtherInstanceReachesTheWidget() throws Exception {
        JsonMapper json = JsonMapper.builder().build();
        WebPushBus busA = new WebPushBus(new StringRedisTemplate(factoryA), factoryA);
        WebPushBus busB = new WebPushBus(new StringRedisTemplate(factoryB), factoryB);
        try {
            WebChatAdapter instanceA = new WebChatAdapter(mock(MessageRouter.class), json, busA);
            WebChatAdapter instanceB = new WebChatAdapter(mock(MessageRouter.class), json, busB);
            assertThat(busA.distributed()).isTrue();
            assertThat(busA.instanceId()).isNotEqualTo(busB.instanceId());

            WebSocketSession widget = customerSession(4242);
            instanceB.afterConnectionEstablished(widget);

            instanceA.sendText("4242", Map.of("conversationId", "web:c4242"), "Dạ em là Lan, em hỗ trợ bạn nhé");

            ArgumentCaptor<TextMessage> frame = ArgumentCaptor.forClass(TextMessage.class);
            verify(widget, timeout(5_000)).sendMessage(frame.capture());
            assertThat(frame.getValue().getPayload()).contains("Dạ em là Lan, em hỗ trợ bạn nhé").contains("\"agent\":true");

            // Khách đóng tab cuối ở B: A không còn ai để gửi.
            instanceB.afterConnectionClosed(widget, CloseStatus.NORMAL);
            assertThatThrownBy(() -> instanceA.sendText("4242", Map.of("conversationId", "web:c4242"), "Bạn còn đó không?"))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("Khách không còn mở khung chat");
        } finally {
            busA.destroy();
            busB.destroy();
        }
    }

    @Test
    void withoutRedisOnlyLocalSessionsCount() {
        WebPushBus local = new WebPushBus(null, null);
        assertThat(local.distributed()).isFalse();
        assertThat(local.publishRemote("web:c1", "{}")).isFalse();
    }
}
