package com.omniai.policy;

import java.util.regex.Pattern;

/**
 * Một luật kênh. {@code contentOnly} ({@code scope: content} trong YAML, T-20.1): chỉ dùng để kiểm nội dung sản phẩm /
 * khuyến mãi trước khi đẩy ra sàn (T-54.4), không áp cho câu chat (vd. "tốt nhất" bình thường trong lời khuyên, nhưng là
 * cam kết tuyệt đối trên trang sản phẩm theo Luật Quảng cáo).
 */
public record PolicyRule(String id, String description, Pattern pattern, PolicyAction action, String replacement,
                         boolean contentOnly) {

    static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS;

    public PolicyRule(String id, String description, Pattern pattern, PolicyAction action, String replacement) {
        this(id, description, pattern, action, replacement, false);
    }

    static PolicyRule of(String id, String description, String regex, PolicyAction action, String replacement) {
        return of(id, description, regex, action, replacement, false);
    }

    static PolicyRule of(String id, String description, String regex, PolicyAction action, String replacement,
                         boolean contentOnly) {
        return new PolicyRule(id, description, Pattern.compile(regex, FLAGS), action, replacement, contentOnly);
    }
}
