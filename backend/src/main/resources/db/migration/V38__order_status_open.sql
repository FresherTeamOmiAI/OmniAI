-- T-57.5 (US-57): bỏ CHECK trạng thái đơn trong DB. Sàn thêm trạng thái mới (vd. TikTok thêm 1 bước giao hàng) thì
-- INSERT / UPDATE dính CHECK, cả đơn bị mất. Danh sách trạng thái đã biết chuyển vào code
-- (com.omniai.order.MarketplaceOrderStatuses): trạng thái lạ vẫn lưu nguyên văn và ghi 1 cảnh báo để bổ sung sau.
ALTER TABLE customer_order DROP CONSTRAINT ck_customer_order_status;

-- Trạng thái lạ có thể dài hơn 20 ký tự (dài nhất hiện có: PARTIALLY_SHIPPING, 18). Code cắt ở 40.
ALTER TABLE customer_order ALTER COLUMN status TYPE VARCHAR(40);
