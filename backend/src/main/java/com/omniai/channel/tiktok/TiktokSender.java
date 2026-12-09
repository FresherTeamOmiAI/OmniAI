package com.omniai.channel.tiktok;

import com.omniai.channel.ChannelSender;
import com.omniai.common.ChannelType;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Gửi chủ động vào hội thoại TikTok Shop mà khách đã nhắn (T-22.3). Cần {@code shopId} và
 * {@code tiktokConversationId} trong metadata do {@link TiktokChatAdapter} gắn.
 */
@Component
public class TiktokSender implements ChannelSender {

    private final TiktokShopClient client;

    public TiktokSender(TiktokShopClient client) {
        this.client = client;
    }

    @Override
    public ChannelType channel() {
        return ChannelType.TIKTOK;
    }

    @Override
    public void sendText(String channelUserId, Map<String, Object> metadata, String text) {
        client.sendText(shopId(metadata), conversationId(metadata), text);
    }

    @Override
    public void sendAgentText(String channelUserId, Map<String, Object> metadata, String text) {
        client.sendAgentText(shopId(metadata), conversationId(metadata), text);
    }

    private static String shopId(Map<String, Object> metadata) {
        return required(metadata, "shopId");
    }

    private static String conversationId(Map<String, Object> metadata) {
        return required(metadata, "tiktokConversationId");
    }

    private static String required(Map<String, Object> metadata, String key) {
        Object value = metadata.get(key);
        if (value == null) {
            throw new IllegalArgumentException("Thiếu shopId hoặc tiktokConversationId để gửi tin TikTok");
        }
        return value.toString();
    }
}
