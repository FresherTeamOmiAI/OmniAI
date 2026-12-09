package com.omniai.common;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Mặc định an toàn (T-24.8): prod không khởi động với giá trị dev, dev chỉ cảnh báo. */
class StartupSafetyCheckTest {

    @Test
    void devDefaultsOnlyWarnOutsideProd() {
        MockEnvironment env = new MockEnvironment();
        assertThat(StartupSafetyCheck.problems(env)).hasSize(6);
        assertThatCode(() -> new StartupSafetyCheck(env)).doesNotThrowAnyException();
    }

    @Test
    void prodProfileRefusesDevDefaultsAndNamesTheVariables() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");
        assertThatThrownBy(() -> new StartupSafetyCheck(env))
                .hasMessageContaining("ADMIN_PASSWORD").hasMessageContaining("JWT_SECRET")
                .hasMessageContaining("OTP_SENDER").hasMessageContaining("INTERNAL_API_TOKEN")
                .hasMessageContaining("AUTH_COOKIE_SECURE").hasMessageContaining("CHANNEL_TOKEN_KEY");
    }

    @Test
    void strictFlagWorksWithoutProdProfile() {
        MockEnvironment env = new MockEnvironment().withProperty("omniai.security.strict", "true");
        assertThatThrownBy(() -> new StartupSafetyCheck(env)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void prodStartsWhenEverySecretIsSet() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("omniai.admin.password", "mat-khau-that-dai")
                .withProperty("omniai.auth.jwt-secret", "khoa-jwt-that-dai-hon-32-byte-cho-prod!!")
                .withProperty("omniai.otp.sender", "smtp")
                .withProperty("omniai.auth.cookie-secure", "true")
                .withProperty("omniai.channels.token-key", "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=")
                .withProperty("omniai.internal.token", "token-noi-bo");
        env.setActiveProfiles("prod");
        assertThatCode(() -> new StartupSafetyCheck(env)).doesNotThrowAnyException();
    }
}
