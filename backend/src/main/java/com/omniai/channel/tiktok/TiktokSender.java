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
        Object shopId = metadata.get("shopId");
        Object conversationId = metadata.get("tiktokConversationId");
        if (shopId == null || conversationId == null) {
            throw new IllegalArgumentException("Thiếu shopId hoặc tiktokConversationId để gửi tin TikTok");
        }
        client.sendText(shopId.toString(), conversationId.toString(), text);
    }
}
