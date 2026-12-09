package com.omniai.channel.tiktok;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.Supplier;

/**
 * Khoá refresh token TikTok dùng chung mọi instance (T-29.5, decisions #95): {@code pg_advisory_xact_lock} theo shop
 * trong 1 transaction riêng. Instance khác đang refresh cùng shop thì chờ, rồi đọc lại credential đã commit và dùng
 * token mới, không gọi sàn lần nữa. Khoá tự nhả khi transaction kết thúc (kể cả khi instance chết).
 * <p>
 * Trong 1 JVM vẫn khoá bằng {@code ReentrantLock} trước, để các luồng cùng instance không giữ thêm kết nối DB khi chờ.
 */
@Component
class PgTiktokRefreshLock implements TiktokRefreshLock {

    private final TiktokRefreshLock local = TiktokRefreshLock.inMemory();
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    PgTiktokRefreshLock(JdbcTemplate jdbc, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactions);
        // Transaction riêng: khoá và credential ghi trong body commit cùng lúc, không phụ thuộc transaction bên gọi.
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    public <T> T run(String shopId, Supplier<T> body) {
        return local.run(shopId, () -> tx.execute(status -> {
            jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtext(?))", "tiktok-refresh:" + shopId);
            return body.get();
        }));
    }
}
