package com.omniai.channel.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;

/**
 * Đẩy frame xuống widget ở instance đang giữ WebSocket của khách (T-58.7, decisions #106). Trước đây câu nhân viên trả
 * lời (US-35) chỉ tới được khách nếu admin gọi đúng instance giữ kết nối; chạy 2 instance sau load balancer thì ~50% lỗi
 * "Khách không còn mở khung chat".
 * <ul>
 *   <li>Mỗi instance có id ngẫu nhiên. Khi khách mở kết nối, instance ghi id của mình vào tập
 *   {@code omniai:web-online:<hội thoại>} (TTL 6 giờ, làm mới mỗi lần mở / nhắn); đóng tab cuối thì xoá.</li>
 *   <li>Gửi: instance không giữ kết nối thì PUBLISH lên kênh {@code omniai:web-push}; mọi instance nghe, instance nào
 *   giữ hội thoại đó thì đẩy xuống widget. Gửi được = có instance khác đang giữ hội thoại.</li>
 *   <li>Không có Redis ({@code omniai.chat.rate-store=memory}) hoặc Redis lỗi: chỉ gửi trong instance hiện tại như trước.</li>
 * </ul>
 */
@Component
public class WebPushBus implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(WebPushBus.class);
    static final String TOPIC = "omniai:web-push";
    static final String ONLINE = "omniai:web-online:";
    static final Duration ONLINE_TTL = Duration.ofHours(6);
    private static final String SEP = "\n";

    private final String instanceId = UUID.randomUUID().toString();
    private final StringRedisTemplate redis;
    private final RedisMessageListenerContainer container;
    /** (hội thoại, frame JSON) → đẩy xuống các session của hội thoại đó trong instance này. WebChatAdapter đăng ký. */
    private volatile BiConsumer<String, String> deliver = (conversation, frame) -> { };

    @Autowired
    public WebPushBus(ObjectProvider<StringRedisTemplate> redis, ObjectProvider<RedisConnectionFactory> factory,
                      @Value("${omniai.chat.rate-store:redis}") String store) {
        this("redis".equalsIgnoreCase(store == null ? "" : store.trim()) ? redis.getIfAvailable() : null,
                "redis".equalsIgnoreCase(store == null ? "" : store.trim()) ? factory.getIfAvailable() : null);
    }

    WebPushBus(StringRedisTemplate redis, RedisConnectionFactory factory) {
        this.redis = redis;
        RedisMessageListenerContainer c = null;
        if (redis != null && factory != null) {
            try {
                c = new RedisMessageListenerContainer();
                c.setConnectionFactory(factory);
                c.addMessageListener((message, pattern) -> onMessage(new String(message.getBody(), StandardCharsets.UTF_8)),
                        new ChannelTopic(TOPIC));
                c.afterPropertiesSet();
                c.start();
            } catch (RuntimeException e) {
                log.warn("Không nghe được kênh Redis {} ({}): tin nhân viên chỉ tới khách nối vào instance này", TOPIC, e.toString());
                c = null;
            }
        }
        this.container = c;
    }

    String instanceId() {
        return instanceId;
    }

    boolean distributed() {
        return container != null;
    }

    void onDeliver(BiConsumer<String, String> deliver) {
        this.deliver = deliver;
    }

    /** Instance này đang giữ ít nhất 1 session của hội thoại. */
    void online(String conversation) {
        if (!distributed()) {
            return;
        }
        try {
            redis.opsForSet().add(ONLINE + conversation, instanceId);
            redis.expire(ONLINE + conversation, ONLINE_TTL);
        } catch (RuntimeException e) {
            log.warn("Redis không ghi được hội thoại web đang mở {}: {}", conversation, e.toString());
        }
    }

    /** Instance này không còn session nào của hội thoại. */
    void offline(String conversation) {
        if (!distributed()) {
            return;
        }
        try {
            redis.opsForSet().remove(ONLINE + conversation, instanceId);
        } catch (RuntimeException e) {
            log.warn("Redis không xoá được hội thoại web đã đóng {}: {}", conversation, e.toString());
        }
    }

    /**
     * Gửi frame tới instance khác đang giữ hội thoại. false nếu không instance nào khác giữ (khách đã đóng mọi tab) hoặc
     * không có Redis.
     */
    boolean publishRemote(String conversation, String frameJson) {
        if (!distributed()) {
            return false;
        }
        try {
            Set<String> holders = redis.opsForSet().members(ONLINE + conversation);
            if (holders == null || holders.stream().noneMatch(h -> !h.equals(instanceId))) {
                return false;
            }
            redis.convertAndSend(TOPIC, instanceId + SEP + conversation + SEP + frameJson);
            return true;
        } catch (RuntimeException e) {
            log.warn("Redis không đẩy được tin tới instance khác cho {}: {}", conversation, e.toString());
            return false;
        }
    }

    private void onMessage(String raw) {
        String[] parts = raw.split(SEP, 3);
        if (parts.length != 3 || parts[0].equals(instanceId)) {
            return; // tin của chính mình đã gửi tại chỗ
        }
        try {
            deliver.accept(parts[1], parts[2]);
        } catch (RuntimeException e) {
            log.warn("Không đẩy được tin từ instance khác xuống hội thoại {}: {}", parts[1], e.toString());
        }
    }

    @Override
    public void destroy() throws Exception {
        if (container != null) {
            container.stop();
            container.destroy();
        }
    }
}
