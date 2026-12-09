package com.omniai.reminder;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Ước tính ngày dùng hết và hạn sau mở của 1 món đã mua (T-39.1, US-39). Tất định, không gọi LLM.
 * <ul>
 *   <li>Dùng hết: {@code size_ml} / mức dùng mỗi ngày theo danh mục ({@link #DAILY_ML}, ước lượng cho 1 người dùng
 *       cho mặt theo hướng dẫn thông thường), mua nhiều thì dùng lần lượt từng chai.</li>
 *   <li>Hạn sau mở (PAO, {@code pao_months}): coi như mở chai đầu ngay ngày mua. Chỉ nhắc khi chai hết hạn sau mở
 *       <b>trước</b> lúc kịp dùng hết, vì nếu dùng hết trước thì nhắc mua lại đã đủ.</li>
 *   <li>Nhắc mua lại hiện trước ngày dùng hết {@link #REPURCHASE_LEAD_DAYS} ngày; nhắc hạn dùng trước
 *       {@link #EXPIRY_LEAD_DAYS} ngày; không sớm hơn ngày mua.</li>
 * </ul>
 * Danh mục không có trong bảng (hoặc thiếu dung tích) thì không ước tính được, không nhắc.
 */
public final class UsageEstimator {

    /** ml dùng mỗi ngày theo mã danh mục (bảng category, V15). */
    static final Map<String, Double> DAILY_ML = Map.of(
            "cleanser", 2.0,        // ~1 ml × sáng + tối
            "toner", 2.0,           // ~1 ml × 2 lần
            "serum", 0.6,           // 3 giọt (~0,3 ml) × 2 lần
            "moisturizer", 1.0,     // ~0,5 ml × 2 lần
            "sunscreen", 1.2,       // 2 mg/cm² cho mặt, 1 lần buổi sáng
            "exfoliant", 0.5,       // ~1,2 ml × 3 lần / tuần
            "mask", 1.1,            // ~4 ml × 2 lần / tuần
            "spot-treatment", 0.1,  // chấm vết mụn
            "eye-cream", 0.2,       // ~0,1 ml × 2 lần
            "lip-care", 0.15);
    static final int REPURCHASE_LEAD_DAYS = 7;
    static final int EXPIRY_LEAD_DAYS = 14;

    public enum Kind { REPURCHASE, EXPIRY }

    /** 1 lời nhắc dự kiến: {@code eventOn} là ngày dùng hết / hết hạn, {@code dueOn} là ngày bắt đầu hiện. */
    public record Planned(Kind kind, LocalDate eventOn, LocalDate dueOn) {
    }

    private UsageEstimator() {
    }

    /** Số ngày dùng hết 1 chai; rỗng nếu không ước tính được. */
    public static Optional<Integer> daysPerUnit(String category, Integer sizeMl) {
        Double daily = category == null ? null : DAILY_ML.get(category);
        if (daily == null || sizeMl == null || sizeMl <= 0) {
            return Optional.empty();
        }
        // + 1e-9: 30 / 0,1 trong số thực là 299,999..., không được làm tròn xuống thành 299
        return Optional.of(Math.max(1, (int) Math.floor(sizeMl / daily + 1e-9)));
    }

    public static List<Planned> plan(String category, Integer sizeMl, Integer paoMonths, int quantity,
                                     LocalDate purchasedOn) {
        Optional<Integer> perUnit = daysPerUnit(category, sizeMl);
        if (perUnit.isEmpty()) {
            return List.of();
        }
        List<Planned> out = new ArrayList<>();
        LocalDate runOut = purchasedOn.plusDays((long) perUnit.get() * Math.max(1, quantity));
        out.add(new Planned(Kind.REPURCHASE, runOut, notBefore(runOut.minusDays(REPURCHASE_LEAD_DAYS), purchasedOn)));
        if (paoMonths != null && paoMonths > 0) {
            LocalDate expiry = purchasedOn.plusMonths(paoMonths);
            LocalDate firstUnitEmpty = purchasedOn.plusDays(perUnit.get());
            if (expiry.isBefore(firstUnitEmpty)) {
                out.add(new Planned(Kind.EXPIRY, expiry, notBefore(expiry.minusDays(EXPIRY_LEAD_DAYS), purchasedOn)));
            }
        }
        return out;
    }

    private static LocalDate notBefore(LocalDate date, LocalDate min) {
        return date.isBefore(min) ? min : date;
    }
}
