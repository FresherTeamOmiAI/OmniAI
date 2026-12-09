-- T-35.1, T-35.2 (US-35): chuyển nhân viên (handoff) và admin trả lời thay bot. Owner: TuTM.
-- handoff_status: NONE = bot trả lời; WAITING = chờ nhân viên (bot ngừng trả lời); ASSIGNED = nhân viên đã nhận.
ALTER TABLE conversation
    ADD COLUMN handoff_status VARCHAR(10)  NOT NULL DEFAULT 'NONE',
    -- Lý do lần chuyển gần nhất: BRAIN_ERROR, CUSTOMER_REQUEST, DELIVERY_FAILED, ADMIN
    ADD COLUMN handoff_reason VARCHAR(20),
    ADD COLUMN handoff_at     TIMESTAMPTZ,
    -- Tên đăng nhập admin đã nhận hội thoại
    ADD COLUMN assigned_to    VARCHAR(100),
    ADD COLUMN assigned_at    TIMESTAMPTZ,
    -- Metadata của tin khách gần nhất (JSON, vd. shopId, tiktokConversationId) để admin gửi lại đúng hội thoại trên sàn
    ADD COLUMN channel_meta   TEXT,
    ADD CONSTRAINT ck_conversation_handoff_status CHECK (handoff_status IN ('NONE', 'WAITING', 'ASSIGNED'));

-- Hàng chờ: chỉ các hội thoại đang chuyển nhân viên, cũ trước.
CREATE INDEX ix_conversation_handoff_queue ON conversation (handoff_at) WHERE handoff_status <> 'NONE';

-- Ai viết câu OUT: BOT (AI Brain / câu cố định của hub) hay AGENT (admin trả lời thay bot).
ALTER TABLE conversation_message
    ADD COLUMN author     VARCHAR(10)  NOT NULL DEFAULT 'BOT',
    ADD COLUMN agent_name VARCHAR(100),
    ADD CONSTRAINT ck_conversation_message_author CHECK (author IN ('BOT', 'AGENT'));
