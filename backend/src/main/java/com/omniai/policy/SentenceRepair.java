package com.omniai.policy;

import com.omniai.common.ChannelType;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Viết lại thay vì chặn, bước rẻ (US-28, T-28.1, decisions #89): câu trả lời bị luật block (vd. nhắc "website" trên
 * Shopee) thì bỏ đúng các câu vi phạm bằng code, 0 token. Phần còn lại đủ ý ({@link #MIN_CHARS}) và qua được luật
 * kênh thì dùng; không thì để {@code MessageRouter} nhờ brain viết lại 1 lần.
 */
public final class SentenceRepair {

    static final int MIN_CHARS = 20;
    /** Một câu: tới dấu . ! ? hoặc xuống dòng (giữ dấu). */
    private static final Pattern SENTENCE = Pattern.compile("[^.!?\\n]+[.!?]*\\s*|\\n");

    private SentenceRepair() {
    }

    public static Optional<String> dropBlockedSentences(PolicyEngine engine, ChannelType channel, String text) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        List<String> kept = new ArrayList<>();
        boolean dropped = false;
        Matcher m = SENTENCE.matcher(text);
        while (m.find()) {
            String sentence = m.group();
            boolean blocks = engine.violations(channel, sentence).stream()
                    .anyMatch(v -> v.action() == PolicyAction.BLOCK);
            if (blocks) {
                dropped = true;
            } else {
                kept.add(sentence);
            }
        }
        String repaired = String.join("", kept).strip();
        if (!dropped || repaired.codePointCount(0, repaired.length()) < MIN_CHARS) {
            return Optional.empty();
        }
        return engine.apply(channel, repaired).blocked() ? Optional.empty() : Optional.of(repaired);
    }
}
