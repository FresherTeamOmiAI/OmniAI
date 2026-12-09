package com.omniai.channel.credential;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/**
 * Mã hoá token OAuth của sàn khi lưu DB (T-58.8, decisions #107): AES-256-GCM, IV ngẫu nhiên 12 byte mỗi lần ghi,
 * lưu {@code enc:v1:<base64(IV + bản mã + tag)>}. Lộ bản sao DB (backup, Supabase dashboard) không lộ token gọi API sàn.
 * <ul>
 *   <li>Khoá: {@code CHANNEL_TOKEN_KEY} = base64 của 32 byte ({@code openssl rand -base64 32}). Profile prod bắt buộc
 *   (StartupSafetyCheck). Dev chưa đặt thì dùng khoá dev cố định và cảnh báo.</li>
 *   <li>Dòng cũ dạng rõ (không có tiền tố) vẫn đọc được; lần ghi kế tiếp sẽ mã hoá.</li>
 * </ul>
 */
@Component
@Converter
public class TokenCipher implements AttributeConverter<String, String> {

    private static final Logger log = LoggerFactory.getLogger(TokenCipher.class);
    static final String PREFIX = "enc:v1:";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretKeySpec key;

    public TokenCipher(@Value("${omniai.channels.token-key:}") String base64Key) {
        this.key = new SecretKeySpec(keyBytes(base64Key), "AES");
    }

    static byte[] keyBytes(String base64Key) {
        if (base64Key == null || base64Key.isBlank()) {
            log.warn("CHANNEL_TOKEN_KEY trống: token sàn mã hoá bằng khoá dev cố định. Đặt CHANNEL_TOKEN_KEY (openssl rand -base64 32) khi chạy thật.");
            try {
                return MessageDigest.getInstance("SHA-256").digest("omniai-dev-channel-token-key".getBytes(StandardCharsets.UTF_8));
            } catch (GeneralSecurityException e) {
                throw new IllegalStateException(e);
            }
        }
        byte[] bytes = Base64.getDecoder().decode(base64Key.strip());
        if (bytes.length != 32) {
            throw new IllegalStateException("CHANNEL_TOKEN_KEY phải là base64 của đúng 32 byte (AES-256), đang là " + bytes.length + " byte");
        }
        return bytes;
    }

    @Override
    public String convertToDatabaseColumn(String plain) {
        if (plain == null) {
            return null;
        }
        try {
            byte[] iv = new byte[IV_BYTES];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] sealed = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] out = Arrays.copyOf(iv, IV_BYTES + sealed.length);
            System.arraycopy(sealed, 0, out, IV_BYTES, sealed.length);
            return PREFIX + Base64.getEncoder().encodeToString(out);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Không mã hoá được token sàn", e);
        }
    }

    @Override
    public String convertToEntityAttribute(String stored) {
        if (stored == null || !stored.startsWith(PREFIX)) {
            return stored; // dòng cũ dạng rõ (trước V45)
        }
        try {
            byte[] all = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, all, 0, IV_BYTES));
            return new String(cipher.doFinal(all, IV_BYTES, all.length - IV_BYTES), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("Không giải mã được token sàn: sai CHANNEL_TOKEN_KEY hoặc dữ liệu hỏng", e);
        }
    }
}
