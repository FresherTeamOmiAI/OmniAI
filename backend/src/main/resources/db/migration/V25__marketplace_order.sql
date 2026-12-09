-- T-51.3 (US-51): đơn từ Shopee, TikTok Shop về hub. Owner: TuTM.
-- Đơn sàn lưu trạng thái gốc của sàn (không quy đổi), kèm mốc cập nhật phía sàn để bỏ qua webhook đến trễ / sai thứ tự.

-- 1. Trạng thái: DEMO cho đơn web; còn lại là trạng thái gốc của TikTok Shop (docv2 Orders) và Shopee (v2.order).
ALTER TABLE customer_order DROP CONSTRAINT ck_customer_order_status;
ALTER TABLE customer_order ADD CONSTRAINT ck_customer_order_status CHECK (status IN (
    'DEMO',
    -- TikTok Shop
    'UNPAID', 'ON_HOLD', 'AWAITING_SHIPMENT', 'PARTIALLY_SHIPPING', 'AWAITING_COLLECTION', 'IN_TRANSIT', 'DELIVERED',
    'COMPLETED', 'CANCELLED',
    -- Shopee (UNPAID, COMPLETED, CANCELLED dùng chung tên)
    'READY_TO_SHIP', 'PROCESSED', 'RETRY_SHIP', 'SHIPPED', 'TO_CONFIRM_RECEIVE', 'IN_CANCEL', 'TO_RETURN',
    'INVOICE_PENDING'));

-- 2. Đơn sàn phải có mã đơn của sàn (chống trùng dựa vào uq_customer_order_external).
ALTER TABLE customer_order ADD CONSTRAINT ck_customer_order_external
    CHECK (channel_code = 'WEB' OR external_order_id IS NOT NULL);

-- 3. Mốc cập nhật phía sàn (update_time của sàn) và lần hub ghi cuối.
ALTER TABLE customer_order ADD COLUMN channel_updated_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE customer_order ADD COLUMN updated_at TIMESTAMP WITH TIME ZONE;

-- 4. Dòng đơn sàn có thể mang SKU hub không có (sản phẩm tạo tay trên sàn): product_id để trống.
--    Giới hạn 10 món mỗi dòng chỉ áp cho đơn web, kiểm ở OrderService; đơn sàn lấy đúng số sàn gửi.
ALTER TABLE customer_order_item ALTER COLUMN product_id DROP NOT NULL;
ALTER TABLE customer_order_item DROP CONSTRAINT ck_customer_order_item_quantity;
ALTER TABLE customer_order_item ADD CONSTRAINT ck_customer_order_item_quantity CHECK (quantity >= 1);
