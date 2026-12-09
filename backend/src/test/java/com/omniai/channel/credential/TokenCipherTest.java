package com.omniai.channel.credential;

import com.omniai.TestcontainersConfig;
import com.omniai.brain.BrainClient;
import com.omniai.common.ChannelType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Instant;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** T-58.8 (decisions #107): token sàn lưu DB dạng AES-256-GCM; dòng cũ dạng rõ vẫn đọc được và được mã hoá lại khi ghi. */
@SpringBootTest
@Import(TestcontainersConfig.class)
class TokenCipherTest {

    private static final String KEY = Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes());

    @Autowired
    ChannelCredentialRepository credentials;

    @Autowired
    JdbcTemplate jdbc;

    @MockitoBean
    BrainClient brainClient;

    @Test
    void roundTripWithRandomIvAndLegacyPlaintext() {
        TokenCipher cipher = new TokenCipher(KEY);
        String a = cipher.convertToDatabaseColumn("ROW_access_token_123");
        String b = cipher.convertToDatabaseColumn("ROW_access_token_123");
        assertThat(a).startsWith(TokenCipher.PREFIX).doesNotContain("ROW_access_token_123").isNotEqualTo(b);
        assertThat(cipher.convertToEntityAttribute(a)).isEqualTo("ROW_access_token_123");
        assertThat(cipher.convertToEntityAttribute("token-cu-dang-ro")).isEqualTo("token-cu-dang-ro");
        assertThat(cipher.convertToEntityAttribute(null)).isNull();
    }

    @Test
    void wrongKeyOrTamperedValueFails() {
        String sealed = new TokenCipher(KEY).convertToDatabaseColumn("bi-mat");
        String other = Base64.getEncoder().encodeToString("ffffffffffffffffffffffffffffffff".getBytes());
        assertThatThrownBy(() -> new TokenCipher(other).convertToEntityAttribute(sealed)).isInstanceOf(IllegalStateException.class);
        String tampered = sealed.substring(0, sealed.length() - 4) + "AAAA";
        assertThatThrownBy(() -> new TokenCipher(KEY).convertToEntityAttribute(tampered)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new TokenCipher("c2hvcnQ=")).hasMessageContaining("32 byte");
    }

    @Test
    void repositoryStoresCiphertextAndReadsPlaintext() {
        ChannelCredential c = new ChannelCredential();
        c.setChannel(ChannelType.TIKTOK);
        c.setShopId("shop-cipher-" + System.nanoTime());
        c.setAccessToken("ROW_access_plain");
        c.setRefreshToken("ROW_refresh_plain");
        c.setAccessExpiresAt(Instant.now().plusSeconds(3600));
        c.setRefreshExpiresAt(Instant.now().plusSeconds(86400));
        c = credentials.save(c);

        String raw = jdbc.queryForObject("SELECT access_token FROM channel_credential WHERE id = ?", String.class, c.getId());
        assertThat(raw).startsWith(TokenCipher.PREFIX).doesNotContain("ROW_access_plain");
        assertThat(credentials.findById(c.getId()).orElseThrow().getAccessToken()).isEqualTo("ROW_access_plain");

        // Dòng cũ dạng rõ: đọc được, ghi lại thì thành bản mã.
        jdbc.update("UPDATE channel_credential SET refresh_token = 'legacy-plain' WHERE id = ?", c.getId());
        ChannelCredential legacy = credentials.findById(c.getId()).orElseThrow();
        assertThat(legacy.getRefreshToken()).isEqualTo("legacy-plain");
        legacy.setScopes("seller.order.info");
        credentials.saveAndFlush(legacy);
        assertThat(jdbc.queryForObject("SELECT refresh_token FROM channel_credential WHERE id = ?", String.class, c.getId()))
                .startsWith(TokenCipher.PREFIX);
        credentials.deleteById(c.getId());
    }
}
