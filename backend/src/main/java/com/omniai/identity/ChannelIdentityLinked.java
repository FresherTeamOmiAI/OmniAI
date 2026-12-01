package com.omniai.identity;

import com.omniai.common.ChannelType;

/**
 * Khách vừa xác nhận liên kết danh tính sàn bằng mã OMNI (US-22, UC-08 bước 5). Phát trong transaction của
 * {@link LinkCodeService#confirm}; kênh nghe sau khi commit để bot báo "đã liên kết" trong chat sàn (T-22.3).
 */
public record ChannelIdentityLinked(ChannelType channel, String externalId, long customerId) {
}
