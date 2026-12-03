package com.omniai.channel;

import java.text.Normalizer;
import java.util.regex.Pattern;

/**
 * Nhận ra khách xin gặp người thật (US-35, T-35.1): "cho mình gặp nhân viên", "nói chuyện với người thật",
 * "tư vấn viên đâu", kể cả gõ không dấu. Chỉ bắt câu có ý gặp người, không bắt "nhân viên giao hàng" kiểu khác.
 */
final class HumanRequest {

    /** Câu bot trả khi chuyển, không đi AI Brain. */
    static final String REPLY = "Dạ, em đã chuyển cuộc trò chuyện cho nhân viên của shop, bạn chờ một chút nhé ạ.";

    private static final Pattern ASK = Pattern.compile(
            "\\b(gap|noi chuyen voi|chat voi|lien he|ket noi|chuyen (cho|sang|qua)|cho (minh|em|toi|tui|to) (gap|noi chuyen))\\s+"
                    + "(voi\\s+)?(1\\s+|mot\\s+)?(nhan vien|nguoi that|tu van vien|cskh|admin|chu shop)\\b"
                    + "|\\b(tu van vien|nhan vien) (dau|oi)\\b"
                    + "|\\b(khong muon|ko muon|k muon) (noi chuyen|chat) voi (bot|may)\\b"
                    + "|\\b(gap|can) nguoi that\\b",
            Pattern.CASE_INSENSITIVE);

    private HumanRequest() {
    }

    static boolean matches(String text) {
        return text != null && ASK.matcher(fold(text)).find();
    }

    /** Bỏ dấu tiếng Việt, đ → d, chữ thường. */
    static String fold(String text) {
        String noMarks = Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return noMarks.replace('đ', 'd').replace('Đ', 'D').toLowerCase();
    }
}
