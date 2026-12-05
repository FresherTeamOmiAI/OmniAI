-- US-42 (T-42.1): độ trễ và token của từng câu bot trả lời, để admin xem p50/p95 theo kênh và chi phí / hội thoại.
-- Chỉ câu bot do AI Brain trả lời có số đo (câu cố định: mã OMNI, xin gặp người; câu nhân viên: NULL). decisions #83.
ALTER TABLE conversation_message
    ADD COLUMN latency_ms    INTEGER,
    ADD COLUMN llm_provider  VARCHAR(30),
    ADD COLUMN llm_model     VARCHAR(100),
    ADD COLUMN input_tokens  INTEGER,
    ADD COLUMN output_tokens INTEGER,
    ADD CONSTRAINT ck_message_latency CHECK (latency_ms IS NULL OR latency_ms >= 0);

CREATE INDEX ix_message_metrics ON conversation_message (created_at) WHERE latency_ms IS NOT NULL;
