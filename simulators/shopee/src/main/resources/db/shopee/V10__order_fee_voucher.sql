-- T-59.4: phí ship, voucher của shop và ngày giao dự kiến cho đơn phát từ bàn điều khiển (hub đặt đơn thay khách
-- khi khách nhắn "tạo đơn" trong chat). Sàn thật tự tính các giá trị này; simulator nhận từ bên gọi.
-- total_amount = tiền hàng - voucher_from_seller + estimated_shipping_fee.

ALTER TABLE tbl_shopee_order
    ADD COLUMN estimated_shipping_fee BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN voucher_code VARCHAR(64) NOT NULL DEFAULT '',
    ADD COLUMN voucher_from_seller BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN estimated_delivery_date BIGINT NOT NULL DEFAULT 0;
