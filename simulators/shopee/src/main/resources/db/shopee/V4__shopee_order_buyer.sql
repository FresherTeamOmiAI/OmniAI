-- US-26 (T-26.1): người mua và người nhận của đơn, để hub đối chiếu mã đơn + 3 số cuối SĐT khi khách liên kết tài khoản.
-- get_order_detail trả buyer_user_id, buyer_username (optional field "buyer_user_id,buyer_username") và
-- recipient_address (optional field "recipient_address"). SĐT trả ra đã che, chỉ lộ 3 số cuối.
ALTER TABLE tbl_shopee_order
    ADD COLUMN buyer_user_id   BIGINT,
    ADD COLUMN buyer_username  VARCHAR(100),
    ADD COLUMN recipient_name  VARCHAR(100),
    ADD COLUMN recipient_phone VARCHAR(20);
