package com.omniai.channel.web;

import com.omniai.catalog.ProductCard;
import com.omniai.common.BotReply;
import com.omniai.common.ChannelType;

import java.util.List;

/**
 * Frame câu trả lời gửi xuống trình duyệt (T-24.6, decisions #86). Chỉ có thứ khách được thấy: không có {@code rawText}
 * (câu của AI trước khi áp luật kênh) và {@code violations}, vì ai mở DevTools cũng đọc được frame WebSocket, nên gửi
 * rawText là vô hiệu hoá luật kênh. Admin vẫn xem rawText ở {@code /admin/conversations}.
 */
public record WebReply(String messageId, ChannelType channel, String finalText, boolean blocked, boolean handoff,
                       List<ProductCard> products) {

    public static WebReply of(BotReply reply) {
        return new WebReply(reply.messageId(), reply.channel(), reply.finalText(), reply.blocked(), reply.handoff(),
                reply.products());
    }
}
