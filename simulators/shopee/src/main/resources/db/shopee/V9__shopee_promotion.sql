-- T-52.2 (LucVT): khuyến mãi của shop. Voucher theo v2.voucher.*, giảm giá sản phẩm theo v2.discount.* (Open Platform
-- v2, bản đề xuất, chưa đối chiếu schema, decisions #75). Trạng thái (upcoming / ongoing / expired) tính theo giờ,
-- ended = shop kết thúc sớm (end_voucher / end_discount).

CREATE TABLE tbl_shopee_voucher (
    voucher_id       BIGINT GENERATED ALWAYS AS IDENTITY (START WITH 70000001) PRIMARY KEY,
    shop_id          BIGINT NOT NULL,
    voucher_name     VARCHAR(100) NOT NULL,
    voucher_code     VARCHAR(20) NOT NULL,
    voucher_type     INTEGER NOT NULL,
    reward_type      INTEGER NOT NULL,
    discount_amount  BIGINT NOT NULL,
    min_basket_price BIGINT NOT NULL DEFAULT 0,
    usage_quantity   INTEGER NOT NULL,
    start_time       BIGINT NOT NULL,
    end_time         BIGINT NOT NULL,
    ended            BOOLEAN NOT NULL DEFAULT false,
    deleted          BOOLEAN NOT NULL DEFAULT false,
    create_time      BIGINT NOT NULL,
    update_time      BIGINT NOT NULL
);

CREATE TABLE tbl_shopee_discount (
    discount_id   BIGINT GENERATED ALWAYS AS IDENTITY (START WITH 60000001) PRIMARY KEY,
    shop_id       BIGINT NOT NULL,
    discount_name VARCHAR(100) NOT NULL,
    start_time    BIGINT NOT NULL,
    end_time      BIGINT NOT NULL,
    ended         BOOLEAN NOT NULL DEFAULT false,
    deleted       BOOLEAN NOT NULL DEFAULT false,
    create_time   BIGINT NOT NULL,
    update_time   BIGINT NOT NULL
);

-- item_list[] của add_discount_item: sản phẩm không biến thể (model 0), giá khuyến mãi + giới hạn mua.
CREATE TABLE tbl_shopee_discount_item (
    discount_id          BIGINT NOT NULL REFERENCES tbl_shopee_discount (discount_id),
    item_id              BIGINT NOT NULL,
    item_promotion_price BIGINT NOT NULL,
    purchase_limit       INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (discount_id, item_id)
);
