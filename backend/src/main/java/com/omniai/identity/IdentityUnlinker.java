package com.omniai.identity;

import com.omniai.common.ChannelType;
import com.omniai.customer.ChannelIdentity;
import com.omniai.customer.ChannelIdentityRepository;
import com.omniai.customer.ConsentLog;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * Gỡ 1 danh tính sàn khỏi khách, dùng chung cho khách tự gỡ ({@code DELETE /api/me/identities/{id}}, US-30) và admin
 * tách liên kết sai (US-38). Sau khi gỡ, "dữ liệu của khách" tự tách lại đúng:
 * <ul>
 *   <li>hội thoại của danh tính đó bỏ {@code customer_id} (bot không còn nhớ khách khi người mua sàn này nhắn);</li>
 *   <li>đơn sàn không cần sửa: đơn của khách tra qua {@code channel_identity} lúc đọc (decisions #52);</li>
 *   <li>consent liên kết kênh ghi WITHDRAWN.</li>
 * </ul>
 * Dòng {@code channel_identity} giữ lại (không còn khách) để lần sau người mua nhắn vẫn nhận ra là cùng 1 người.
 */
@Component
public class IdentityUnlinker {

    private final ChannelIdentityRepository identities;
    private final ConsentLog consents;
    private final JdbcTemplate jdbc;

    public IdentityUnlinker(ChannelIdentityRepository identities, ConsentLog consents, JdbcTemplate jdbc) {
        this.identities = identities;
        this.consents = consents;
        this.jdbc = jdbc;
    }

    /**
     * @param identity danh tính sàn đang gắn khách (gọi trong transaction của bên gọi)
     * @return id khách vừa bị gỡ
     * @throws IllegalArgumentException danh tính WEB (chính là tài khoản) hoặc chưa gắn khách nào
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public long unlink(ChannelIdentity identity, Instant at) {
        if (identity.getChannel() == ChannelType.WEB) {
            throw new IllegalArgumentException("Danh tính WEB chính là tài khoản, không tách được");
        }
        if (identity.getCustomer() == null) {
            throw new IllegalArgumentException("Danh tính chưa gắn khách nào");
        }
        long customerId = identity.getCustomer().getId();
        jdbc.update("UPDATE conversation SET customer_id = NULL WHERE customer_id = ? AND channel = ? AND channel_user_id = ?",
                customerId, identity.getChannel().name(), identity.getExternalId());
        identity.setCustomer(null);
        identity.setLinkedBy(null);
        identity.setConfidence(null);
        identity.setConsentAt(null);
        identities.flush();
        consents.record(customerId, ConsentLog.Type.CHANNEL_LINK, ConsentLog.Action.WITHDRAWN, at);
        return customerId;
    }
}
