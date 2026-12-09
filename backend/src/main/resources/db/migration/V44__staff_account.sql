-- T-58.6 (US-58, decisions #105): tài khoản nhân viên thay 1 tài khoản Basic dùng chung (ADMIN_USERNAME / ADMIN_PASSWORD).
-- ADMIN: mọi màn admin + quản lý nhân viên. AGENT: chỉ hội thoại + hàng chờ nhân viên (US-14, US-35).
-- Mật khẩu bcrypt. Bảng rỗng thì backend tạo ADMIN đầu tiên từ ADMIN_USERNAME / ADMIN_PASSWORD (StaffBootstrap).
-- Nhật ký (identity_admin_audit, conversation.assigned_to) ghi đúng tên đăng nhập của từng người.
CREATE TABLE staff_account (
    id            BIGSERIAL PRIMARY KEY,
    username      VARCHAR(50)  NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    role          VARCHAR(10)  NOT NULL,
    active        BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_staff_role CHECK (role IN ('ADMIN', 'AGENT')),
    CONSTRAINT ck_staff_username CHECK (username ~ '^[a-z0-9._-]{3,50}$')
);
CREATE UNIQUE INDEX ux_staff_username ON staff_account (username);
