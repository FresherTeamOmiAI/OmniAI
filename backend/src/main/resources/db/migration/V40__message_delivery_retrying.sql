-- T-29.5: job StuckDeliveryJob tìm câu bot còn RETRYING sau restart (lượt thử lại trong bộ nhớ đã mất) để gửi lại.
-- Chỉ đánh chỉ mục các dòng RETRYING, thường rất ít.
CREATE INDEX ix_conversation_message_delivery_retrying ON conversation_message (created_at)
    WHERE delivery_status = 'RETRYING';
