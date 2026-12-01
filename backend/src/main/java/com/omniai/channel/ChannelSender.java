package com.omniai.channel;

import com.omniai.common.ChannelType;

import java.util.Map;

/**
 * Gửi chủ động 1 tin chữ ra kênh sàn, ngoài luồng trả lời tin khách (vd. báo đã liên kết, T-22.3).
 * {@code metadata} là metadata của {@link com.omniai.common.CanonicalMessage} khách đã gửi trước đó
 * (shopId, id hội thoại trên sàn). Chữ truyền vào đã qua PolicyEngine.
 */
public interface ChannelSender {

    ChannelType channel();

    void sendText(String channelUserId, Map<String, Object> metadata, String text);
}
