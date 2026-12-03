package com.omniai.identity.match;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Điểm tương đồng giữa 2 danh tính kênh (US-37, T-37.1): khả năng 2 danh tính là cùng 1 người, từ 0 đến 1.
 *
 * <p>Cách tính theo Fellegi–Sunter: mỗi trường (tên, SĐT, email, tỉnh, quận, SKU đã mua) cộng hoặc trừ một trọng số
 * log-odds tuỳ khớp hay lệch, trường thiếu ở 1 phía thì không tính. Tổng cộng với log-odds tiên nghiệm rồi đưa qua hàm
 * sigmoid. Trọng số đặt tay theo độ hiếm của sự trùng: trùng 3 số cuối SĐT tình cờ ~1/1000 nên nặng, trùng tên thì
 * nhẹ hơn vì họ tên Việt lặp nhiều, SKU bán chạy ai cũng mua nên mỗi SKU chung chỉ cộng ít và có trần.
 *
 * <p>Điểm chỉ dùng để <b>gợi ý</b> cho khách xác nhận, không bao giờ tự gộp (SRS C-01, Luật 91/2025/QH15).
 * Đo trên {@code shared/identity/pairs.jsonl}: xem {@code IdentitySimilarityTest} và docs/specs/bench.md.
 */
public final class IdentitySimilarity {

    /** Ngưỡng gợi ý mặc định: precision trên dữ liệu tổng hợp phải ≥ 0,9 (AC US-37). */
    public static final double DEFAULT_THRESHOLD = 0.8;

    static final double PRIOR = -3.0;
    static final double NAME_SAME = 3.0;
    static final double NAME_PARTIAL = 2.0;
    static final double NAME_GIVEN_ONLY = 1.0;
    static final double NAME_CONFLICT = -2.0;
    static final double NAME_DIFFERENT = -3.0;
    static final double PHONE_SAME = 8.0;
    static final double PHONE_TAIL_SAME = 4.5;
    static final double PHONE_DIFFERENT = -3.0;
    static final double EMAIL_SAME = 8.0;
    static final double EMAIL_DIFFERENT = -1.0;
    static final double PROVINCE_SAME = 0.5;
    static final double PROVINCE_DIFFERENT = -1.5;
    static final double DISTRICT_SAME = 1.5;
    static final double DISTRICT_DIFFERENT = -0.3;
    static final double SKU_EACH = 0.8;
    static final double SKU_CAP = 2.4;
    static final double SKU_NONE = -0.3;

    /** Ít nhất bấy nhiêu số cuối lộ ra ở cả 2 phía mới so SĐT đã che. */
    static final int MIN_VISIBLE_DIGITS = 3;
    private static final double TYPO_TOLERANCE = 0.9;

    private final double threshold;

    public IdentitySimilarity() {
        this(DEFAULT_THRESHOLD);
    }

    public IdentitySimilarity(double threshold) {
        if (threshold <= 0 || threshold >= 1) {
            throw new IllegalArgumentException("threshold phải trong (0, 1): " + threshold);
        }
        this.threshold = threshold;
    }

    public double threshold() {
        return threshold;
    }

    /** Một bằng chứng: mã (để hiển thị lý do gợi ý) và trọng số log-odds đã cộng. */
    public record Evidence(String code, double weight) {
    }

    /** Kết quả so 2 danh tính. {@code suggest} = điểm đạt ngưỡng, nên hỏi khách "có phải bạn cũng mua ở X?". */
    public record Match(double score, boolean suggest, List<Evidence> evidence) {
    }

    public Match compare(IdentityProfile a, IdentityProfile b) {
        List<Evidence> ev = new ArrayList<>();
        name(a.name(), b.name(), ev);
        phone(a.phone(), b.phone(), ev);
        email(a.email(), b.email(), ev);
        location(a, b, ev);
        skus(a.skus(), b.skus(), ev);
        double z = PRIOR;
        for (Evidence e : ev) {
            z += e.weight();
        }
        double score = 1.0 / (1.0 + Math.exp(-z));
        return new Match(score, score >= threshold, List.copyOf(ev));
    }

    // ---- tên ----

    private static void name(String a, String b, List<Evidence> ev) {
        List<String> ta = VietnameseText.nameTokens(a);
        List<String> tb = VietnameseText.nameTokens(b);
        if (ta.isEmpty() || tb.isEmpty()) {
            return;
        }
        List<String> shorter = ta.size() <= tb.size() ? ta : tb;
        List<String> longer = shorter == ta ? tb : ta;
        boolean[] used = new boolean[longer.size()];
        int full = 0;
        int initials = 0;
        // Chữ đầy đủ trước, chữ viết tắt ("Lan N") sau, để viết tắt không chiếm chỗ của chữ đầy đủ.
        for (String t : shorter) {
            if (t.length() > 1 && take(longer, used, t, false)) {
                full++;
            }
        }
        for (String t : shorter) {
            if (t.length() == 1 && take(longer, used, t, true)) {
                initials++;
            }
        }
        int unmatchedShort = shorter.size() - full - initials;
        int unmatchedLong = 0;
        for (boolean u : used) {
            if (!u) {
                unmatchedLong++;
            }
        }
        if (full + initials == 0) {
            ev.add(new Evidence("NAME_DIFFERENT", NAME_DIFFERENT));
        } else if (unmatchedShort > 0) {
            // Mỗi bên có 1 chữ bên kia không có ("Lê Kim Huyền" / "Lê Phương Huyền"): nhiều khả năng 2 người.
            ev.add(new Evidence("NAME_CONFLICT", NAME_CONFLICT));
        } else if (unmatchedLong == 0 && initials == 0) {
            ev.add(new Evidence("NAME_SAME", NAME_SAME));
        } else if (full >= 2) {
            ev.add(new Evidence("NAME_PARTIAL", NAME_PARTIAL));
        } else {
            ev.add(new Evidence("NAME_GIVEN_ONLY", NAME_GIVEN_ONLY));
        }
    }

    private static boolean take(List<String> tokens, boolean[] used, String t, boolean initial) {
        int best = -1;
        double bestScore = 0;
        for (int i = 0; i < tokens.size(); i++) {
            if (used[i]) {
                continue;
            }
            String u = tokens.get(i);
            double s = initial ? (u.charAt(0) == t.charAt(0) ? 1.0 : 0.0) : VietnameseText.jaroWinkler(t, u);
            if (s > bestScore) {
                bestScore = s;
                best = i;
            }
        }
        if (best >= 0 && bestScore >= TYPO_TOLERANCE) {
            used[best] = true;
            return true;
        }
        return false;
    }

    // ---- SĐT, email ----

    private static void phone(String a, String b, List<Evidence> ev) {
        String da = digits(a);
        String db = digits(b);
        if (da.isEmpty() || db.isEmpty()) {
            return;
        }
        boolean fullA = !isMasked(a);
        boolean fullB = !isMasked(b);
        if (fullA && fullB) {
            ev.add(da.equals(db) ? new Evidence("PHONE_SAME", PHONE_SAME)
                    : new Evidence("PHONE_DIFFERENT", PHONE_DIFFERENT));
            return;
        }
        int k = Math.min(da.length(), db.length());
        if (k < MIN_VISIBLE_DIGITS) {
            return;
        }
        boolean same = da.substring(da.length() - k).equals(db.substring(db.length() - k));
        ev.add(same ? new Evidence("PHONE_TAIL_SAME", PHONE_TAIL_SAME)
                : new Evidence("PHONE_DIFFERENT", PHONE_DIFFERENT));
    }

    private static boolean isMasked(String phone) {
        return phone.indexOf('*') >= 0 || phone.toLowerCase(Locale.ROOT).indexOf('x') >= 0;
    }

    /** Chỉ giữ chữ số; +84 / 84 đầu số đổi về 0 để SĐT đầy đủ so được với nhau. */
    static String digits(String phone) {
        if (phone == null) {
            return "";
        }
        String d = phone.replaceAll("\\D", "");
        if (!isMasked(phone) && d.startsWith("84") && d.length() == 11) {
            d = "0" + d.substring(2);
        }
        return d;
    }

    private static void email(String a, String b, List<Evidence> ev) {
        if (a == null || b == null || a.isBlank() || b.isBlank()) {
            return;
        }
        boolean same = a.trim().toLowerCase(Locale.ROOT).equals(b.trim().toLowerCase(Locale.ROOT));
        ev.add(same ? new Evidence("EMAIL_SAME", EMAIL_SAME) : new Evidence("EMAIL_DIFFERENT", EMAIL_DIFFERENT));
    }

    // ---- địa chỉ, sản phẩm ----

    private static void location(IdentityProfile a, IdentityProfile b, List<Evidence> ev) {
        String pa = VietnameseText.province(a.province());
        String pb = VietnameseText.province(b.province());
        if (pa == null || pb == null) {
            return;
        }
        if (!pa.equals(pb)) {
            ev.add(new Evidence("PROVINCE_DIFFERENT", PROVINCE_DIFFERENT));
            return;
        }
        ev.add(new Evidence("PROVINCE_SAME", PROVINCE_SAME));
        String da = VietnameseText.district(a.district());
        String db = VietnameseText.district(b.district());
        if (da != null && db != null) {
            ev.add(da.equals(db) ? new Evidence("DISTRICT_SAME", DISTRICT_SAME)
                    : new Evidence("DISTRICT_DIFFERENT", DISTRICT_DIFFERENT));
        }
    }

    private static void skus(Set<String> a, Set<String> b, List<Evidence> ev) {
        if (a.isEmpty() || b.isEmpty()) {
            return;
        }
        Set<String> shared = new HashSet<>(a);
        shared.retainAll(b);
        ev.add(shared.isEmpty() ? new Evidence("SKU_NONE", SKU_NONE)
                : new Evidence("SKU_SHARED", Math.min(SKU_CAP, shared.size() * SKU_EACH)));
    }
}
