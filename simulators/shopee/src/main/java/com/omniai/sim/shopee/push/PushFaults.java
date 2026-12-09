package com.omniai.sim.shopee.push;

import com.omniai.sim.shopee.SimProperties;
import org.springframework.stereotype.Component;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Lỗi giả lập khi đẩy push tới hub (US-29, T-29.2): trùng, trễ, sai thứ tự. Giá trị lúc khởi động lấy từ
 * {@code sim.faults.*} (mặc định tắt); {@code POST /sim/faults} đổi lúc chạy, {@code POST /sim/reset} về lại cấu hình.
 */
@Component
public class PushFaults {

    public static final int MAX_DUPLICATES = 5;

    /** Body và kết quả của GET|POST /sim/faults. Trường null trong body thì giữ nguyên. */
    public record Settings(Long pushDelayMs, Integer pushDuplicates, Long pushReorderMs) {
    }

    private final SimProperties.Faults defaults;
    private volatile long pushDelayMs;
    private volatile int pushDuplicates;
    private volatile long pushReorderMs;

    public PushFaults(SimProperties props) {
        this.defaults = props.faults() == null ? new SimProperties.Faults(0, 0, 0) : props.faults();
        reset();
    }

    public synchronized Settings apply(Settings s) {
        if (s.pushDelayMs() != null) pushDelayMs = Math.max(0, s.pushDelayMs());
        if (s.pushDuplicates() != null) pushDuplicates = Math.clamp(s.pushDuplicates(), 0, MAX_DUPLICATES);
        if (s.pushReorderMs() != null) pushReorderMs = Math.max(0, s.pushReorderMs());
        return snapshot();
    }

    public synchronized void reset() {
        apply(new Settings(defaults.pushDelayMs(), defaults.pushDuplicates(), defaults.pushReorderMs()));
    }

    public Settings snapshot() {
        return new Settings(pushDelayMs, pushDuplicates, pushReorderMs);
    }

    int duplicates() {
        return pushDuplicates;
    }

    /** Chờ trước khi gửi một bản: trễ cố định + 0..reorder ms ngẫu nhiên, nên push phát sau có thể tới trước. */
    long nextWaitMs() {
        long jitter = pushReorderMs > 0 ? ThreadLocalRandom.current().nextLong(pushReorderMs + 1) : 0;
        return pushDelayMs + jitter;
    }
}
