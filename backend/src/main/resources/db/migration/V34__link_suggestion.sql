-- US-37 (T-37.4): gợi ý liên kết xác suất cho khách đã đăng nhập web. 1 dòng / (khách, người mua sàn được gợi ý).
-- Hub chỉ ghi gợi ý ở đây, KHÔNG gắn channel_identity khi chưa có xác nhận của khách (UC-11: không bao giờ tự gộp).
-- Dòng là id ổn định cho API xác nhận / từ chối (web không thấy buyer_external_id) và là log quyết định của khách:
-- REJECTED thì không gợi ý lại. Xoá tài khoản thì xoá theo (CASCADE). decisions #71.
CREATE TABLE link_suggestion (
    id                BIGSERIAL PRIMARY KEY,
    customer_id       BIGINT       NOT NULL REFERENCES customer (id) ON DELETE CASCADE,
    channel           VARCHAR(20)  NOT NULL,
    buyer_external_id VARCHAR(255) NOT NULL,
    score             NUMERIC(4, 3) NOT NULL,
    reasons           TEXT,
    status            VARCHAR(20)  NOT NULL DEFAULT 'PENDING',
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    decided_at        TIMESTAMPTZ,
    CONSTRAINT uq_link_suggestion UNIQUE (customer_id, channel, buyer_external_id),
    CONSTRAINT ck_link_suggestion_channel CHECK (channel IN ('SHOPEE', 'TIKTOK')),
    CONSTRAINT ck_link_suggestion_status CHECK (status IN ('PENDING', 'CONFIRMED', 'REJECTED')),
    CONSTRAINT ck_link_suggestion_score CHECK (score >= 0 AND score <= 1)
);
