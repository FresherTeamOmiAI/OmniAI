-- US-37 (T-37.3): người nhận của đơn sàn, để dựng hồ sơ danh tính của người mua sàn khi so với khách web.
-- Chỉ giữ đủ để so: tên, SĐT đã che (lộ tối đa 3 số cuối như sàn), tỉnh, quận. Không lưu số nhà, đường (tối thiểu
-- hoá dữ liệu, Luật BVDLCN 91/2025). Đơn web không có người nhận (để NULL). Xoá tài khoản thì xoá cùng buyer_external_id
-- (privacy.PersonalDataService). V32 để cho nhánh S7 của TuTM (conversation_handoff).
ALTER TABLE customer_order
    ADD COLUMN recipient_name     VARCHAR(100),
    ADD COLUMN recipient_phone    VARCHAR(32),
    ADD COLUMN recipient_province VARCHAR(100),
    ADD COLUMN recipient_district VARCHAR(100),
    ADD CONSTRAINT ck_customer_order_recipient_phone_masked
        CHECK (recipient_phone IS NULL OR length(regexp_replace(recipient_phone, '\D', '', 'g')) <= 3);

-- Hồ sơ của 1 người mua sàn đọc mọi đơn của người đó; index một phần V22 (channel_code, buyer_external_id) đã đủ.
