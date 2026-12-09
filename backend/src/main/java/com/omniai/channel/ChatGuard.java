package com.omniai.channel;

import com.omniai.common.CanonicalMessage;
import com.omniai.common.ChannelType;

import java.time.Duration;

/**
 * Cửa chặn rẻ trước khi gọi AI Brain (T-24.4, decisions #84): tin quá dài, hoặc người gửi nhắn quá nhanh thì không
 * gọi LLM. Đây mới là thứ chặn spam/đốt token; lọc câu lạc đề ở brain chỉ làm mỗi tin spam rẻ hơn.
 * <ul>
 *   <li>Mỗi người gửi (kênh + channelUserId): tối đa {@code perMinute} tin/phút và {@code perDay} tin/ngày.</li>
 *   <li>Khách WEB chưa đăng nhập đổi session là thành người gửi mới, nên còn đếm thêm theo IP ({@code ipPerMinute}).</li>
 *   <li>Tin đầu tiên vượt hạn trong cửa sổ nhận câu nhắc cố định; các tin sau trong cùng cửa sổ bị bỏ im lặng.</li>
 * </ul>
 */
public class ChatGuard {

    public enum Verdict { OK, TOO_LONG, SLOW_DOWN, DROP }

    public static final String SLOW_DOWN_REPLY = "Bạn nhắn hơi nhanh, shop xin phép trả lời chậm lại một chút. "
            + "Bạn đợi khoảng 1 phút rồi nhắn tiếp giúp shop nhé.";
    static final String TOO_LONG_REPLY = "Tin nhắn hơi dài, bạn rút gọn giúp shop dưới %d ký tự nhé.";

    /** Không chặn gì (test, chỗ không cần). */
    public static final ChatGuard DISABLED = new ChatGuard(null, 0, 0, 0, 0);

    private static final Duration MINUTE = Duration.ofMinutes(1);
    private static final Duration DAY = Duration.ofDays(1);

    private final ChatRateLimiter limiter;
    private final int perMinute;
    private final int perDay;
    private final int ipPerMinute;
    private final int maxChars;

    /** Giá trị {@code <= 0} nghĩa là không giới hạn mục đó. */
    public ChatGuard(ChatRateLimiter limiter, int perMinute, int perDay, int ipPerMinute, int maxChars) {
        this.limiter = limiter;
        this.perMinute = perMinute;
        this.perDay = perDay;
        this.ipPerMinute = ipPerMinute;
        this.maxChars = maxChars;
    }

    public Verdict check(CanonicalMessage message) {
        String text = message.text() == null ? "" : message.text();
        if (maxChars > 0 && text.codePointCount(0, text.length()) > maxChars) {
            return Verdict.TOO_LONG;
        }
        if (limiter == null) {
            return Verdict.OK;
        }
        String sender = "u:" + message.channel() + ":" + message.channelUserId();
        Verdict worst = Verdict.OK;
        worst = worse(worst, over(sender, MINUTE, perMinute));
        worst = worse(worst, over(sender, DAY, perDay));
        Object ip = message.metadata().get("clientIp");
        if (message.channel() == ChannelType.WEB && message.customerId() == null && ip != null) {
            worst = worse(worst, over("ip:" + ip, MINUTE, ipPerMinute));
        }
        return worst;
    }

    public String tooLongReply() {
        return TOO_LONG_REPLY.formatted(maxChars);
    }

    private Verdict over(String key, Duration window, int limit) {
        if (limit <= 0) {
            return Verdict.OK;
        }
        long count = limiter.hit(key, window);
        if (count <= limit) {
            return Verdict.OK;
        }
        return count == limit + 1L ? Verdict.SLOW_DOWN : Verdict.DROP;
    }

    private static Verdict worse(Verdict a, Verdict b) {
        return b.ordinal() > a.ordinal() ? b : a;
    }
}
