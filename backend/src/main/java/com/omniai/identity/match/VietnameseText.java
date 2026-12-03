package com.omniai.identity.match;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Chuẩn hoá tên người, tỉnh, quận tiếng Việt để so khớp: bỏ dấu, chữ thường, bỏ danh xưng và tiền tố hành chính. */
final class VietnameseText {

    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern NON_WORD = Pattern.compile("[^a-z0-9]+");

    /** Danh xưng hay gặp trong tên người nhận / tên chat ("Chị Lan", "a Huy"). */
    private static final Set<String> HONORIFICS = Set.of("chi", "anh", "em", "co", "c", "a", "e", "ms", "mr", "mrs",
            "ban", "be");

    private static final List<String> ADMIN_PREFIXES = List.of("thanh pho", "tinh", "tp", "quan", "huyen", "thi xa",
            "tx", "q");

    /**
     * Tên viết tắt hay dùng. Viết tắt có thể là 2 nơi (DN: Đà Nẵng hay Đồng Nai) thì coi là không biết, trả null.
     */
    private static final Map<String, String> PROVINCE_ALIASES = Map.ofEntries(
            Map.entry("hcm", "ho chi minh"), Map.entry("tphcm", "ho chi minh"), Map.entry("sai gon", "ho chi minh"),
            Map.entry("sg", "ho chi minh"), Map.entry("hn", "ha noi"), Map.entry("hanoi", "ha noi"),
            Map.entry("hp", "hai phong"), Map.entry("ct", "can tho"), Map.entry("bd", "binh duong"),
            Map.entry("dn", ""), Map.entry("hue", "thua thien hue"));

    private VietnameseText() {
    }

    /** Bỏ dấu (kể cả đ), chữ thường, chỉ giữ chữ và số, cách nhau 1 dấu cách. */
    static String fold(String s) {
        if (s == null) {
            return "";
        }
        String noD = s.replace('đ', 'd').replace('Đ', 'D');
        String plain = MARKS.matcher(Normalizer.normalize(noD, Normalizer.Form.NFD)).replaceAll("");
        return NON_WORD.matcher(plain.toLowerCase(Locale.ROOT)).replaceAll(" ").trim();
    }

    /** Các chữ trong tên người, đã bỏ dấu và danh xưng. */
    static List<String> nameTokens(String name) {
        String folded = fold(name);
        if (folded.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String t : folded.split(" ")) {
            if (!HONORIFICS.contains(t)) {
                out.add(t);
            }
        }
        // Chỉ có danh xưng ("Chị") thì giữ lại để không mất hẳn tên.
        return out.isEmpty() ? Arrays.asList(folded.split(" ")) : out;
    }

    /** Tên tỉnh dạng chuẩn để so; null nếu trống hoặc viết tắt không rõ là tỉnh nào. */
    static String province(String raw) {
        String s = stripAdminPrefix(fold(raw));
        if (s.isEmpty()) {
            return null;
        }
        String alias = PROVINCE_ALIASES.get(s);
        if (alias == null) {
            alias = PROVINCE_ALIASES.get(s.replace(" ", ""));
        }
        if (alias != null) {
            return alias.isEmpty() ? null : alias;
        }
        return s;
    }

    /** Quận / huyện dạng chuẩn để so ("Quận 1", "Q.1", "q1" đều thành "1"); null nếu trống. */
    static String district(String raw) {
        String s = fold(raw);
        if (s.matches("q\\d+")) {
            s = s.substring(1);
        }
        s = stripAdminPrefix(s);
        return s.isEmpty() ? null : s;
    }

    private static String stripAdminPrefix(String s) {
        for (String p : ADMIN_PREFIXES) {
            if (s.startsWith(p + " ")) {
                return s.substring(p.length() + 1);
            }
        }
        return s;
    }

    /** Độ giống Jaro-Winkler (0..1), dùng để bỏ qua lỗi gõ 1–2 ký tự. */
    static double jaroWinkler(String a, String b) {
        if (a.equals(b)) {
            return 1.0;
        }
        int la = a.length();
        int lb = b.length();
        if (la == 0 || lb == 0) {
            return 0.0;
        }
        int window = Math.max(0, Math.max(la, lb) / 2 - 1);
        boolean[] ma = new boolean[la];
        boolean[] mb = new boolean[lb];
        int matches = 0;
        for (int i = 0; i < la; i++) {
            for (int j = Math.max(0, i - window); j < Math.min(lb, i + window + 1); j++) {
                if (!mb[j] && a.charAt(i) == b.charAt(j)) {
                    ma[i] = mb[j] = true;
                    matches++;
                    break;
                }
            }
        }
        if (matches == 0) {
            return 0.0;
        }
        int transpositions = 0;
        int k = 0;
        for (int i = 0; i < la; i++) {
            if (ma[i]) {
                while (!mb[k]) {
                    k++;
                }
                if (a.charAt(i) != b.charAt(k)) {
                    transpositions++;
                }
                k++;
            }
        }
        double m = matches;
        double jaro = (m / la + m / lb + (m - transpositions / 2.0) / m) / 3.0;
        int prefix = 0;
        while (prefix < Math.min(4, Math.min(la, lb)) && a.charAt(prefix) == b.charAt(prefix)) {
            prefix++;
        }
        return jaro + prefix * 0.1 * (1 - jaro);
    }
}
