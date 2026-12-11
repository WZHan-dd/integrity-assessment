CREATE TABLE business_message_template (
    tenant_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    name VARCHAR(120) NOT NULL,
    channel VARCHAR(8) CHARACTER SET ascii NOT NULL,
    purpose VARCHAR(8) CHARACTER SET ascii NOT NULL,
    body TEXT NOT NULL,
    revision INT NOT NULL DEFAULT 1,
    PRIMARY KEY (tenant_id, id)
);
CREATE TABLE activity_message_request (
    tenant_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    activity_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    fingerprint CHAR(64) CHARACTER SET ascii NOT NULL,
    kind VARCHAR(8) CHARACTER SET ascii NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (tenant_id, activity_id, request_id),
    FOREIGN KEY (tenant_id, activity_id) REFERENCES assessment_activity (tenant_id, id)
);
CREATE TABLE activity_message_batch (
    tenant_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    activity_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    channel VARCHAR(8) CHARACTER SET ascii NOT NULL,
    content TEXT NOT NULL,
    PRIMARY KEY (tenant_id, activity_id, id),
    FOREIGN KEY (tenant_id, activity_id, request_id)
        REFERENCES activity_message_request (tenant_id, activity_id, request_id)
);
CREATE TABLE activity_message_task (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    activity_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    batch_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    address VARCHAR(254) NOT NULL,
    state VARCHAR(16) CHARACTER SET ascii NOT NULL,
    reason VARCHAR(160) NOT NULL DEFAULT '',
    mock_fail BOOLEAN NOT NULL DEFAULT FALSE,
    retry_of BIGINT NULL,
    due_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE (retry_of),
    INDEX ix_message_batch_tasks (tenant_id, activity_id, batch_id, id),
    INDEX ix_message_due (state, due_at, id),
    FOREIGN KEY (tenant_id, activity_id, batch_id)
        REFERENCES activity_message_batch (tenant_id, activity_id, id),
    FOREIGN KEY (retry_of) REFERENCES activity_message_task (id)
);
