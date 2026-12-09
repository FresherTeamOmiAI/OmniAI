package com.omniai.channel;

import com.omniai.identity.ChannelIdentityLinked;
import com.omniai.policy.PolicyEngine;
import com.omniai.policy.PolicyResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Khách xác nhận liên kết trên web → bot báo "đã liên kết" trong chat sàn nơi khách gõ mã (T-22.3, UC-08 bước 5).
 * Chạy sau commit; gửi lỗi chỉ ghi log, việc liên kết vẫn thành công. Owner: TuTM.
 */
@Component
public class LinkConfirmedNotifier {

    private static final Logger log = LoggerFactory.getLogger(LinkConfirmedNotifier.class);

    private final LinkCodeChat linkChat;
    private final PolicyEngine policy;
    private final List<ChannelSender> senders;

    public LinkConfirmedNotifier(LinkCodeChat linkChat, PolicyEngine policy, List<ChannelSender> senders) {
        this.linkChat = linkChat;
        this.policy = policy;
        this.senders = senders;
    }

    @TransactionalEventListener
    public void onLinked(ChannelIdentityLinked event) {
        Optional<Map<String, Object>> target = linkChat.takeTarget(event.channel(), event.externalId());
        Optional<ChannelSender> sender = senders.stream().filter(s -> s.channel() == event.channel()).findFirst();
        if (target.isEmpty() || sender.isEmpty()) {
            log.info("Không báo đã liên kết cho {} khách {}: {}", event.channel(), event.customerId(),
                    target.isEmpty() ? "không còn nơi trả lời" : "kênh chưa hỗ trợ gửi chủ động");
            return;
        }
        PolicyResult checked = policy.apply(event.channel(), LinkCodeChat.CONFIRMED);
        try {
            sender.get().sendText(event.externalId(), target.get(), checked.finalText());
        } catch (RuntimeException e) {
            log.warn("Không gửi được câu báo đã liên kết ra {} cho khách {}: {}", event.channel(), event.customerId(),
                    e.toString());
        }
    }
}
