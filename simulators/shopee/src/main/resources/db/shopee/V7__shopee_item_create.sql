-- T-49.2 (LucVT): hub tạo sản phẩm trên simulator bằng v2.media_space.upload_image + v2.product.add_item / update_item /
-- unlist_item. Field theo Open Platform v2 (bản đề xuất, chưa đối chiếu schema thật, decisions #73).

-- item_id do simulator cấp khi add_item. Bắt đầu xa mã hub tự liên kết tay (thường 6 chữ số) để không đụng nhau.
CREATE SEQUENCE tbl_shopee_item_id_seq START WITH 880000001;

ALTER TABLE tbl_shopee_item
    ADD COLUMN description   TEXT NOT NULL DEFAULT '',
    ADD COLUMN category_id   BIGINT,
    ADD COLUMN brand_name    VARCHAR(255) NOT NULL DEFAULT '',
    ADD COLUMN weight        NUMERIC(10, 3),
    -- image.image_id_list, giữ thứ tự (ảnh bìa trước), nối bằng dấu phẩy.
    ADD COLUMN image_id_list TEXT NOT NULL DEFAULT '';

-- Ảnh upload qua upload_image. Lưu luôn bytes để trang /ui và image_url_list mở được ảnh.
CREATE TABLE tbl_shopee_image (
    image_id     VARCHAR(64) PRIMARY KEY,
    shop_id      BIGINT NOT NULL,
    content_type VARCHAR(64) NOT NULL,
    data         BYTEA NOT NULL,
    create_time  BIGINT NOT NULL
);
