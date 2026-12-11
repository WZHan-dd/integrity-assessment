CREATE TABLE activity_verification_challenge (
    tenant_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    activity_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    phone_key CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    challenge_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    code_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    expires_at TIMESTAMP(6) NOT NULL,
    sent_at TIMESTAMP(6) NOT NULL,
    window_start TIMESTAMP(6) NOT NULL,
    send_count INT NOT NULL,
    failures INT NOT NULL DEFAULT 0,
    state VARCHAR(12) CHARACTER SET ascii NOT NULL,
    PRIMARY KEY (tenant_id, activity_id, phone_key),
    UNIQUE (challenge_id),
    CONSTRAINT fk_challenge_activity FOREIGN KEY (tenant_id, activity_id) REFERENCES assessment_activity (tenant_id, id)
);
