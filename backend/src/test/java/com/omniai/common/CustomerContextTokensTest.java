package com.omniai.common;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

/** Token ngữ cảnh khách (T-24.6): đúng khách, còn hạn, đúng chữ ký. */
class CustomerContextTokensTest {

    private static final Instant NOW = Instant.parse("2026-12-05T08:00:00Z");
    private final CustomerContextTokens tokens =
            new CustomerContextTokens("test-internal-token", Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void issuedTokenOnlyWorksForThatCustomer() {
        String token = tokens.issue(42).orElseThrow();
        assertThat(tokens.verify(token, 42)).isTrue();
        assertThat(tokens.verify(token, 43)).isFalse();
    }

    @Test
    void expiredTamperedOrForeignTokensAreRejected() {
        String token = tokens.issue(42).orElseThrow();
        CustomerContextTokens later = new CustomerContextTokens("test-internal-token",
                Clock.fixed(NOW.plus(CustomerContextTokens.TTL).plus(Duration.ofSeconds(1)), ZoneOffset.UTC));
        assertThat(later.verify(token, 42)).isFalse();

        String[] parts = token.split("\\.");
        assertThat(tokens.verify(parts[0] + ".43." + parts[2] + "." + parts[3], 43)).isFalse();
        assertThat(tokens.verify(parts[0] + "." + parts[1] + ".9999999999." + parts[3], 42)).isFalse();

        CustomerContextTokens otherKey = new CustomerContextTokens("khoa-khac", Clock.fixed(NOW, ZoneOffset.UTC));
        assertThat(otherKey.verify(token, 42)).isFalse();
        assertThat(tokens.verify(null, 42)).isFalse();
        assertThat(tokens.verify("rac", 42)).isFalse();
    }

    @Test
    void withoutInternalTokenNothingIsIssuedOrAccepted() {
        CustomerContextTokens none = new CustomerContextTokens("", Clock.fixed(NOW, ZoneOffset.UTC));
        assertThat(none.configured()).isFalse();
        assertThat(none.issue(42)).isEmpty();
        assertThat(none.verify(tokens.issue(42).orElseThrow(), 42)).isFalse();
    }
}
