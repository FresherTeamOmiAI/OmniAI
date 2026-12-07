package com.omniai.channel.tiktok;

import com.omniai.channel.tiktok.TiktokModels.Conversation;
import com.omniai.channel.tiktok.TiktokModels.Participant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * {@code im_user_id} của người gửi tin → {@code user_id} của người mua (decisions #93).
 *
 * <p>Webhook NEW_MESSAGE chỉ có {@code sender.im_user_id}, là ID trong hệ chat; đơn hàng (Get Order Detail) ghi
 * {@code user_id}. Hub lấy {@code user_id} làm khoá danh tính TikTok để liên kết bằng mã đơn (US-26) và lịch sử đơn
 * (US-23) gặp đúng người đang chat. Ánh xạ lấy từ participant BUYER của Get Conversations, cache trong bộ nhớ (ID không
 * đổi theo người mua). Sàn lỗi hoặc không thấy participant thì trả lại {@code im_user_id}: bot vẫn trả lời, chỉ chưa nhận
 * ra người mua đã liên kết.
 */
@Component
public class TiktokBuyerIds {

    private static final Logger log = LoggerFactory.getLogger(TiktokBuyerIds.class);
    static final int MAX_CACHED = 10_000;

    private final TiktokShopClient client;
    private final Map<String, String> byImUser = Collections.synchronizedMap(new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > MAX_CACHED;
        }
    });

    public TiktokBuyerIds(TiktokShopClient client) {
        this.client = client;
    }

    /** {@code user_id} của người mua có {@code imUserId}; không tra được thì trả {@code imUserId}. */
    public String buyerId(String shopId, String imUserId) {
        if (imUserId == null || imUserId.isBlank()) {
            return imUserId;
        }
        String cached = byImUser.get(imUserId);
        if (cached != null) {
            return cached;
        }
        try {
            // 1 lượt Get Conversations điền cache cho mọi người mua của shop, nên chỉ người mua mới gây thêm lượt gọi.
            for (Conversation conversation : client.listConversations(shopId)) {
                if (conversation.participants() == null) {
                    continue;
                }
                for (Participant p : conversation.participants()) {
                    if ("BUYER".equals(p.role()) && notBlank(p.imUserId()) && notBlank(p.userId())) {
                        byImUser.put(p.imUserId(), p.userId());
                    }
                }
            }
        } catch (RuntimeException e) {
            log.warn("TikTok: không tra được user_id của người mua {} ở shop {}: {}", imUserId, shopId, e.getMessage());
            return imUserId;
        }
        String found = byImUser.get(imUserId);
        if (found == null) {
            log.warn("TikTok: không thấy người mua {} trong Get Conversations của shop {}, dùng im_user_id", imUserId,
                    shopId);
            return imUserId;
        }
        return found;
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
