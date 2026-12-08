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

    /**
     * Câu nhân viên gõ (US-35). Mặc định như {@link #sendText}; kênh phân biệt được người gửi thì ghi là nhân viên
     * (TikTok: {@code sender_role=CUSTOMER_SERVICE} thay vì ROBOT, T-58.4) để người mua biết đã có người thật trả lời.
     */
    default void sendAgentText(String channelUserId, Map<String, Object> metadata, String text) {
        sendText(channelUserId, metadata, text);
    }
}
