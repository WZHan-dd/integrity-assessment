CREATE TABLE assessment_activity (
    tenant_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    slug CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    name VARCHAR(200) NOT NULL,
    state VARCHAR(16) CHARACTER SET ascii NOT NULL DEFAULT 'DRAFT',
    revision INT NOT NULL DEFAULT 1,
    survey_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    survey_version INT NULL,
    configuration JSON NOT NULL,
    publication_no INT NOT NULL DEFAULT 0,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (tenant_id, id),
    UNIQUE (slug),
    FOREIGN KEY (tenant_id, survey_id, survey_version)
        REFERENCES questionnaire_version (tenant_id, questionnaire_id, version_no),
    CHECK (state IN ('DRAFT','PUBLISHED','ENDED','ARCHIVED','DELETED'))
);
CREATE TABLE activity_recipient (
    tenant_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    activity_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    phone VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    name VARCHAR(120) NOT NULL,
    email VARCHAR(254) NOT NULL,
    group_name VARCHAR(120) NOT NULL,
    PRIMARY KEY (tenant_id, activity_id, phone),
    FOREIGN KEY (tenant_id, activity_id) REFERENCES assessment_activity (tenant_id, id)
);
CREATE TABLE activity_publication (
    tenant_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    activity_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    publication_no INT NOT NULL,
    questionnaire_snapshot JSON NOT NULL,
    initial_roster JSON NOT NULL,
    published_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (tenant_id, activity_id, publication_no),
    FOREIGN KEY (tenant_id, activity_id) REFERENCES assessment_activity (tenant_id, id)
);
CREATE TABLE activity_operation (
    operation_id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    activity_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    actor VARCHAR(160) NOT NULL,
    action VARCHAR(40) CHARACTER SET ascii NOT NULL,
    summary VARCHAR(250) NOT NULL,
    occurred_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    INDEX ix_activity_operation (tenant_id, activity_id, operation_id),
    FOREIGN KEY (tenant_id, activity_id) REFERENCES assessment_activity (tenant_id, id)
);
