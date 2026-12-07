package com.omniai.conversation;

import com.omniai.policy.PolicyAction;
import com.omniai.policy.PolicyViolation;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Một luật policy đã kích hoạt trên câu bot (bảng message_violation, V11). */
@Embeddable
@Getter
@Setter
@NoArgsConstructor
public class StoredViolation {

    @Column(name = "rule_id", nullable = false, length = 100)
    private String ruleId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private PolicyAction action;

    @Column(columnDefinition = "text")
    private String matched;

    static StoredViolation of(PolicyViolation v) {
        StoredViolation s = new StoredViolation();
        s.ruleId = v.ruleId();
        s.action = v.action();
        // Đoạn bị ẩn (SĐT, link) là dữ liệu cá nhân: chỉ lưu bản che, đủ để admin biết luật nào đã bắt (T-24.6).
        s.matched = v.action() == PolicyAction.REDACT ? mask(v.matched()) : v.matched();
        return s;
    }

    /** Giữ 2 ký tự đầu và 2 ký tự cuối, giữa thay bằng *; chuỗi ≤ 4 ký tự thì che hết. */
    static String mask(String value) {
        if (value == null) {
            return null;
        }
        int n = value.codePointCount(0, value.length());
        if (n <= 4) {
            return "*".repeat(n);
        }
        int head = value.offsetByCodePoints(0, 2);
        int tail = value.offsetByCodePoints(0, n - 2);
        return value.substring(0, head) + "*".repeat(n - 4) + value.substring(tail);
    }

    PolicyViolation toViolation() {
        return new PolicyViolation(ruleId, action, matched);
    }
}
