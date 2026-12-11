ALTER TABLE activity_message_batch
    ADD COLUMN transport VARCHAR(16) CHARACTER SET ascii NOT NULL DEFAULT 'MOCK',
    ADD COLUMN subject VARCHAR(250) NOT NULL DEFAULT '';

ALTER TABLE activity_message_task
    ADD COLUMN attempt_id CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD COLUMN provider_ref VARCHAR(96) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD INDEX ix_message_attempt (attempt_id, address),
    ADD INDEX ix_message_provider (provider_ref, address);

CREATE TABLE message_dispatch_gate (
    channel VARCHAR(8) CHARACTER SET ascii PRIMARY KEY,
    next_dispatch_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
);
INSERT INTO message_dispatch_gate (channel) VALUES ('SMS'), ('EMAIL'), ('SMS_RPT');
