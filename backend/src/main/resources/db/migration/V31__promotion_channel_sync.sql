-- T-52.1 (US-52): đồng bộ khuyến mãi hub -> sàn. Owner: TuTM.
-- Mỗi khuyến mãi thuộc đúng 1 kênh nên 1 dòng / khuyến mãi. Không FK tới promotion: admin xoá khuyến mãi thì dòng này
-- vẫn còn để gửi lệnh tắt ra sàn (desired = OFF), gửi xong mới không cần nữa.
CREATE TABLE promotion_channel_sync (
    promotion_id    BIGINT       PRIMARY KEY,
    channel_code    VARCHAR(20)  NOT NULL REFERENCES sales_channel (code),
    -- Trạng thái mong muốn trên sàn: LIVE = đang bật và chưa hết hạn; OFF = tắt / xoá / hết hạn
    desired         VARCHAR(10)  NOT NULL,
    -- PENDING: chờ gửi; SYNCED: sàn đã khớp; FAILED: hết lượt / lỗi không thử lại được;
    -- UNSUPPORTED: sàn không có API cho loại này (vd. TikTok không có API tạo voucher) hoặc chưa có connector
    status          VARCHAR(12)  NOT NULL,
    content_hash    VARCHAR(64)  NOT NULL,
    synced_hash     VARCHAR(64),
    -- Mã khuyến mãi phía sàn (TikTok activity_id) sau lần tạo đầu
    external_id     VARCHAR(64),
    -- SKU phía sàn đã gắn vào khuyến mãi ở lần gửi thành công gần nhất (cách nhau dấu phẩy), để gỡ SKU admin đã bỏ
    pushed_skus     TEXT,
    attempts        INT          NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMP WITH TIME ZONE NOT NULL,
    last_error      TEXT,
    synced_at       TIMESTAMP WITH TIME ZONE,
    updated_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT ck_promotion_channel_sync_desired CHECK (desired IN ('LIVE', 'OFF')),
    CONSTRAINT ck_promotion_channel_sync_status CHECK (status IN ('PENDING', 'SYNCED', 'FAILED', 'UNSUPPORTED')),
    CONSTRAINT ck_promotion_channel_sync_attempts CHECK (attempts >= 0)
);

CREATE INDEX ix_promotion_channel_sync_due ON promotion_channel_sync (next_attempt_at) WHERE status = 'PENDING';
