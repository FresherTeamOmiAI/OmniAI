package com.omniai.profile;

import com.omniai.common.TtlCache;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.util.Optional;

/**
 * Hồ sơ da ai-brain đọc mỗi câu chat của khách đã liên kết ({@code GET /api/internal/customers/{id}/profile}) nhớ ngắn
 * hạn (T-58.1). Trên DB ở xa mỗi lần đọc ~1,3 s. Nhớ cả kết quả "chưa có hồ sơ" (Optional rỗng).
 *
 * <p>Xoá đúng khách đó khi hồ sơ được lưu / xoá ({@link SkinProfileService}) hoặc khách xoá tài khoản
 * (PersonalDataService): xoá ngay và xoá lại sau commit, để lần đọc chen giữa không nạp lại bản cũ. Nhiều instance thì
 * instance khác có thể dùng bản cũ tối đa {@code omniai.profile.read-cache-ttl} (mặc định 60 s). TTL 0 = tắt.
 */
@Component
public class ProfileReadCache {

    private final TtlCache<Long, Optional<SkinProfileView>> profiles;

    public ProfileReadCache(@Value("${omniai.profile.read-cache-ttl:60s}") Duration ttl) {
        this.profiles = new TtlCache<>(ttl);
    }

    Optional<Optional<SkinProfileView>> get(long customerId) {
        return profiles.get(customerId);
    }

    void put(long customerId, Optional<SkinProfileView> profile) {
        profiles.put(customerId, profile);
    }

    /** Gọi trong transaction ghi: xoá ngay, và xoá lại sau khi commit. */
    public void evict(long customerId) {
        profiles.remove(customerId);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    profiles.remove(customerId);
                }
            });
        }
    }

    int size() {
        return profiles.size();
    }
}
