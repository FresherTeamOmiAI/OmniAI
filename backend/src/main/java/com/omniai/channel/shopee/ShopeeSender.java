package com.omniai.channel.shopee;

import com.omniai.channel.ChannelSender;
import com.omniai.common.ChannelType;
import org.springframework.stereotype.Component;

import java.util.Map;

/** Gửi chủ động tới buyer Shopee qua {@code send_message} (T-22.3). channelUserId là {@code from_id} của buyer. */
@Component
public class ShopeeSender implements ChannelSender {

    private final ShopeeChatClient chat;

    public ShopeeSender(ShopeeChatClient chat) {
        this.chat = chat;
    }

    @Override
    public ChannelType channel() {
        return ChannelType.SHOPEE;
    }

    @Override
    public void sendText(String channelUserId, Map<String, Object> metadata, String text) {
        chat.sendText(Long.parseLong(channelUserId), text);
    }
}
