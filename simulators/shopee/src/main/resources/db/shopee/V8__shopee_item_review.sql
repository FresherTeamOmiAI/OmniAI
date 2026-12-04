-- T-54.1 (LucVT): simulator tự duyệt item sau add_item / update_item theo luật kênh, phát push code 16.
-- listed_status: shop muốn bán (NORMAL) hay ẩn (UNLIST); duyệt đạt thì item_status = listed_status.
-- review_version tăng mỗi lần gửi duyệt, kết luận của lần cũ bị bỏ. item_status_details: JSON lý do vi phạm.
ALTER TABLE tbl_shopee_item
    ADD COLUMN listed_status       VARCHAR(32) NOT NULL DEFAULT 'NORMAL',
    ADD COLUMN review_version      INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN item_status_details TEXT NOT NULL DEFAULT '[]';

-- Push code 16 đã phát (log cho /ui và test).
CREATE TABLE tbl_shopee_violation_push (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    item_id       BIGINT NOT NULL,
    item_status   VARCHAR(32) NOT NULL,
    raw_body      TEXT NOT NULL,
    "authorization" VARCHAR(128) NOT NULL,
    create_time   BIGINT NOT NULL
);
