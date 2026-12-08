-- T-58.8 (decisions #107): token OAuth của sàn lưu dạng mã hoá AES-256-GCM (TokenCipher, khoá CHANNEL_TOKEN_KEY).
-- Chuỗi mã hoá = "enc:v1:" + base64(IV 12 byte + bản mã + tag 16 byte), dài hơn token gốc khoảng 4/3 + 40 ký tự,
-- nên nới cột lên 1024. Dòng cũ dạng rõ vẫn đọc được và được mã hoá lại ở lần ghi kế tiếp (làm mới token, ủy quyền lại).
ALTER TABLE channel_credential ALTER COLUMN access_token TYPE VARCHAR(1024);
ALTER TABLE channel_credential ALTER COLUMN refresh_token TYPE VARCHAR(1024);
