-- US-53 (T-53.3): shop xác nhận giao (v2.logistics.ship_order) hoặc huỷ (v2.order.cancel_order).
-- get_order_detail trả cancel_by, cancel_reason khi hub xin optional field cùng tên.
ALTER TABLE tbl_shopee_order
    ADD COLUMN cancel_by         VARCHAR(16),
    ADD COLUMN cancel_reason     VARCHAR(64),
    ADD COLUMN pickup_address_id BIGINT,
    ADD COLUMN pickup_time_id    VARCHAR(32);
