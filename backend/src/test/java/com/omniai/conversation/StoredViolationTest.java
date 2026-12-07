package com.omniai.conversation;

import com.omniai.policy.PolicyAction;
import com.omniai.policy.PolicyViolation;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Đoạn bị ẩn (SĐT, link) chỉ lưu bản che (T-24.6). */
class StoredViolationTest {

    @Test
    void redactedPhoneIsStoredMasked() {
        StoredViolation v = StoredViolation.of(new PolicyViolation("no-phone", PolicyAction.REDACT, "0912345678"));
        assertThat(v.getMatched()).isEqualTo("09******78");
    }

    @Test
    void blockedWordIsKeptForAdminReview() {
        StoredViolation v = StoredViolation.of(new PolicyViolation("no-other-channel", PolicyAction.BLOCK, "zalo"));
        assertThat(v.getMatched()).isEqualTo("zalo");
    }

    @Test
    void shortValuesAreFullyMasked() {
        assertThat(StoredViolation.mask("abcd")).isEqualTo("****");
        assertThat(StoredViolation.mask(null)).isNull();
    }
}
