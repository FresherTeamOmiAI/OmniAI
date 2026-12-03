package com.omniai.sim.tiktok.control;

import com.omniai.sim.tiktok.SimProperties;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Lỗi bật/tắt được qua POST /sim/faults để test kịch bản biên (docs/channel-api/tiktok.md mục 9) và đo độ bền
 * adapter (US-29, T-29.2: webhook trùng, trễ, sai thứ tự). Giá trị lúc khởi động lấy từ {@code sim.faults.*}
 * (mặc định tắt hết); POST /sim/reset đưa về giá trị đó.
 */
@Component
public class Faults {

    /** Trùng tối đa chừng này bản thêm cho mỗi webhook. */
    public static final int MAX_DUPLICATES = 5;

    private final SimProperties.FaultDefaults defaults;

    /** Mỗi request API mở ngủ thêm chừng này ms (để dồn request đồng thời, thử rate limit). */
    private volatile long apiLatencyMs;
    /** Ngủ trước khi gửi webhook (thử webhook trễ). */
    private volatile long webhookDelayMs;
    /** Số bản gửi thêm của mỗi webhook, cùng tts_notification_id, gửi song song (thử chống trùng). */
    private volatile int webhookDuplicates;
    /** Mỗi bản webhook chờ thêm ngẫu nhiên 0..n ms, nên webhook phát sau có thể tới trước (sai thứ tự). */
    private volatile long webhookReorderMs;
    /** Tin TEXT chứa một trong các từ này thì Send Message trả 45101006. */
    private final Set<String> sensitiveWords = new CopyOnWriteArraySet<>();
    /** Scope bị seller thu hồi: API cần scope này trả SCOPE_NOT_AUTHORIZED. */
    private final Set<String> revokedScopes = new CopyOnWriteArraySet<>();
    /** Hội thoại mới tạo có can_send_message=false: Send Message trả 45109001. */
    private volatile boolean blockSending;

    /**
     * @param webhookDuplicate true khi có ít nhất 1 bản trùng (giữ cho UI và test cũ)
     */
    public record Snapshot(long apiLatencyMs, long webhookDelayMs, boolean webhookDuplicate, int webhookDuplicates,
                           long webhookReorderMs, List<String> sensitiveWords, List<String> revokedScopes,
                           boolean blockSending) {
    }

    /**
     * Body của POST /sim/faults: trường null thì giữ nguyên. {@code webhookDuplicate} là cách bật cũ:
     * true = 1 bản trùng, false = 0; có {@code webhookDuplicates} thì dùng số đó.
     */
    public record Update(Long apiLatencyMs, Long webhookDelayMs, Boolean webhookDuplicate, Integer webhookDuplicates,
                         Long webhookReorderMs, List<String> sensitiveWords, List<String> revokedScopes,
                         Boolean blockSending) {
    }

    public Faults(SimProperties props) {
        this.defaults = props.faults() == null ? new SimProperties.FaultDefaults(0, 0, 0, 0) : props.faults();
        reset();
    }

    public synchronized Snapshot apply(Update u) {
        if (u.apiLatencyMs() != null) apiLatencyMs = Math.max(0, u.apiLatencyMs());
        if (u.webhookDelayMs() != null) webhookDelayMs = Math.max(0, u.webhookDelayMs());
        if (u.webhookDuplicate() != null) webhookDuplicates = u.webhookDuplicate() ? Math.max(1, webhookDuplicates) : 0;
        if (u.webhookDuplicates() != null) webhookDuplicates = Math.clamp(u.webhookDuplicates(), 0, MAX_DUPLICATES);
        if (u.webhookReorderMs() != null) webhookReorderMs = Math.max(0, u.webhookReorderMs());
        if (u.blockSending() != null) blockSending = u.blockSending();
        if (u.sensitiveWords() != null) {
            sensitiveWords.clear();
            u.sensitiveWords().forEach(w -> sensitiveWords.add(w.toLowerCase()));
        }
        if (u.revokedScopes() != null) {
            revokedScopes.clear();
            revokedScopes.addAll(u.revokedScopes());
        }
        return snapshot();
    }

    public synchronized void reset() {
        apply(new Update(defaults.apiLatencyMs(), defaults.webhookDelayMs(), null, defaults.webhookDuplicates(),
                defaults.webhookReorderMs(), List.of(), List.of(), false));
    }

    public Snapshot snapshot() {
        return new Snapshot(apiLatencyMs, webhookDelayMs, webhookDuplicates > 0, webhookDuplicates, webhookReorderMs,
                List.copyOf(sensitiveWords), List.copyOf(revokedScopes), blockSending);
    }

    public long apiLatencyMs() {
        return apiLatencyMs;
    }

    public long webhookDelayMs() {
        return webhookDelayMs;
    }

    public int webhookDuplicates() {
        return webhookDuplicates;
    }

    /** Thời gian chờ của một bản webhook: trễ cố định + phần ngẫu nhiên để xáo thứ tự. */
    public long nextWebhookWaitMs() {
        long jitter = webhookReorderMs > 0 ? ThreadLocalRandom.current().nextLong(webhookReorderMs + 1) : 0;
        return webhookDelayMs + jitter;
    }

    public boolean blockSending() {
        return blockSending;
    }

    public boolean isRevoked(String scope) {
        return revokedScopes.contains(scope);
    }

    public boolean containsSensitive(String text) {
        String lower = text.toLowerCase();
        return sensitiveWords.stream().anyMatch(lower::contains);
    }
}
