-- US-55 (T-55.1): đánh giá sản phẩm, hub đọc chủ động bằng v2.product.get_comment (Shopee không có push đánh giá).
-- Field theo docs/channel-api/de-xuat-event-US54-US55.md, chưa đối chiếu schema thật.
CREATE TABLE tbl_shopee_comment (
    comment_id     BIGINT GENERATED ALWAYS AS IDENTITY (START WITH 9000001) PRIMARY KEY,
    shop_id        BIGINT NOT NULL,
    item_id        BIGINT NOT NULL,
    model_id       BIGINT NOT NULL DEFAULT 0,
    order_sn       VARCHAR(32),
    buyer_username VARCHAR(100) NOT NULL DEFAULT '',
    rating_star    SMALLINT NOT NULL,
    comment        VARCHAR(1000) NOT NULL DEFAULT '',
    create_time    BIGINT NOT NULL,
    CONSTRAINT ck_tbl_shopee_comment_star CHECK (rating_star BETWEEN 1 AND 5)
);

CREATE INDEX idx_tbl_shopee_comment_item ON tbl_shopee_comment (item_id, comment_id DESC);
