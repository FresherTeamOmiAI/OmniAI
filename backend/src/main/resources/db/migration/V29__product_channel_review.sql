-- US-54 (T-54.3): trạng thái duyệt / vi phạm của sản phẩm trên từng sàn, sàn báo về qua webhook / push.
-- status là trạng thái chung của hub, channel_status giữ nguyên giá trị của sàn để tra. reasons là mảng JSON
-- [{position, reason, suggestion}] (lý do từ chối, gợi ý sửa). channel_updated_at là giờ sàn đổi trạng thái: event
-- đến muộn mà cũ hơn bản đang lưu thì bỏ qua. Xoá sản phẩm thì xoá theo.
CREATE TABLE product_channel_review (
    product_id         BIGINT      NOT NULL REFERENCES product (id) ON DELETE CASCADE,
    channel_code       VARCHAR(20) NOT NULL REFERENCES sales_channel (code),
    status             VARCHAR(12) NOT NULL,
    channel_status     VARCHAR(40) NOT NULL,
    reasons            TEXT        NOT NULL DEFAULT '[]',
    channel_updated_at TIMESTAMPTZ NOT NULL,
    updated_at         TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (product_id, channel_code),
    CONSTRAINT ck_product_channel_review_status CHECK (status IN ('REVIEWING', 'APPROVED', 'REJECTED', 'BANNED'))
);
