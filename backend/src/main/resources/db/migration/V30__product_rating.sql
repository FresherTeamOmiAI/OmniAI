-- US-55 (T-55.3): đánh giá của khách trên sàn, hub đọc chủ động (Shopee get_comment, TikTok: API riêng của simulator).
-- Đặt tên "rating" để không lẫn với product_channel_review (trạng thái duyệt sản phẩm, V29).
-- 1 đánh giá của sàn có thể ứng với nhiều sản phẩm hub khi 1 sản phẩm sàn gom nhiều SKU hub, nên khoá chống trùng là
-- (channel_code, external_review_id, product_id). buyer_name chỉ lưu dạng đã che (decisions #61). Xoá sản phẩm thì xoá theo.
CREATE TABLE product_rating (
    id                  BIGSERIAL    PRIMARY KEY,
    product_id          BIGINT       NOT NULL REFERENCES product (id) ON DELETE CASCADE,
    channel_code        VARCHAR(20)  NOT NULL REFERENCES sales_channel (code),
    external_product_id VARCHAR(64)  NOT NULL,
    external_review_id  VARCHAR(64)  NOT NULL,
    external_order_id   VARCHAR(64),
    rating              SMALLINT     NOT NULL,
    content             TEXT,
    buyer_name          VARCHAR(40),
    channel_created_at  TIMESTAMPTZ  NOT NULL,
    received_at         TIMESTAMPTZ  NOT NULL,
    CONSTRAINT uq_product_rating UNIQUE (channel_code, external_review_id, product_id),
    CONSTRAINT ck_product_rating_rating CHECK (rating BETWEEN 1 AND 5),
    CONSTRAINT ck_product_rating_content CHECK (content IS NULL OR length(content) <= 2000)
);

-- Admin xem theo sản phẩm, mới nhất trước.
CREATE INDEX ix_product_rating_product ON product_rating (product_id, channel_created_at DESC);
-- Job tìm mốc đã đọc tới của từng sản phẩm sàn.
CREATE INDEX ix_product_rating_watermark ON product_rating (channel_code, external_product_id, channel_created_at DESC);
