-- US-51 (T-51.4): đơn từ sàn về thì trừ tồn kho hub đúng 1 lần cho mỗi đơn.
-- stock_order: mỗi đơn sàn 1 dòng, khoá chống trừ trùng khi sàn gửi lại cùng đơn (INSERT ... ON CONFLICT DO NOTHING).
-- stock_order_line: số đã trừ theo sản phẩm, để huỷ đơn (US-53) cộng lại đúng số.
CREATE TABLE stock_order (
    channel_code      VARCHAR(20) NOT NULL REFERENCES sales_channel (code),
    external_order_id VARCHAR(64) NOT NULL,
    status            VARCHAR(16) NOT NULL DEFAULT 'DEDUCTED',
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (channel_code, external_order_id),
    CONSTRAINT ck_stock_order_status CHECK (status IN ('DEDUCTED', 'RESTORED'))
);

CREATE TABLE stock_order_line (
    channel_code      VARCHAR(20) NOT NULL,
    external_order_id VARCHAR(64) NOT NULL,
    product_id        BIGINT      NOT NULL REFERENCES product (id) ON DELETE CASCADE,
    requested         INT         NOT NULL CHECK (requested > 0),
    deducted          INT         NOT NULL CHECK (deducted >= 0),
    PRIMARY KEY (channel_code, external_order_id, product_id),
    FOREIGN KEY (channel_code, external_order_id) REFERENCES stock_order (channel_code, external_order_id) ON DELETE CASCADE
);
