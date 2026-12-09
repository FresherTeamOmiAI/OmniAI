-- T-59.2 (decisions #112): sản phẩm khách quan tâm ở mọi kênh, để kênh này nhớ món khách hỏi ở kênh kia
-- ("hỏi giá trên Shopee, sang TikTok nhắn tạo đơn"). ASKED: brain trả focus_sku cho khách đã biết là ai.
-- ORDERED: hub lên đơn thay khách trong chat sàn (T-59.4). Chỉ ghi khi biết customer_id (đã đăng nhập / đã liên kết).
CREATE TABLE customer_product_interest (
    id          BIGSERIAL PRIMARY KEY,
    customer_id BIGINT      NOT NULL REFERENCES customer (id) ON DELETE CASCADE,
    sku         VARCHAR(50) NOT NULL,
    channel     VARCHAR(20) NOT NULL,
    kind        VARCHAR(10) NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_customer_product_interest_kind CHECK (kind IN ('ASKED', 'ORDERED'))
);

CREATE INDEX ix_customer_product_interest_recent ON customer_product_interest (customer_id, created_at DESC);
