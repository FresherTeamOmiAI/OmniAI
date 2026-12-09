-- US-38 (T-38.2): admin duyệt gợi ý liên kết và tách liên kết sai. decisions #82.
-- Admin KHÔNG gắn liên kết thay khách (C-01, NFR-07): "duyệt" chỉ đánh dấu shop đã kiểm, khách vẫn phải tự xác nhận
-- trên thẻ gợi ý (US-37); "bác" thì khách không thấy gợi ý đó nữa. Cột status vẫn chỉ là quyết định của khách.
ALTER TABLE link_suggestion
    ADD COLUMN review      VARCHAR(20),
    ADD COLUMN reviewed_by VARCHAR(100),
    ADD COLUMN reviewed_at TIMESTAMPTZ,
    ADD CONSTRAINT ck_link_suggestion_review CHECK (review IS NULL OR review IN ('APPROVED', 'REJECTED'));

-- Nhật ký thao tác admin trên danh tính: ai, lúc nào, trước / sau. Khách bị xoá thì giữ dòng, bỏ customer_id.
CREATE TABLE identity_audit (
    id                BIGSERIAL PRIMARY KEY,
    actor             VARCHAR(100) NOT NULL,
    action            VARCHAR(30)  NOT NULL,
    customer_id       BIGINT       REFERENCES customer (id) ON DELETE SET NULL,
    channel           VARCHAR(20)  NOT NULL,
    buyer_external_id VARCHAR(255) NOT NULL,
    suggestion_id     BIGINT,
    before_state      JSONB,
    after_state       JSONB,
    note              VARCHAR(500),
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_identity_audit_action CHECK (action IN ('APPROVE_SUGGESTION', 'REJECT_SUGGESTION', 'UNLINK'))
);
CREATE INDEX ix_identity_audit_customer ON identity_audit (customer_id, created_at DESC);
CREATE INDEX ix_identity_audit_created ON identity_audit (created_at DESC);
