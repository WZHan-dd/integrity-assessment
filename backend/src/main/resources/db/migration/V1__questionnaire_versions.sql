CREATE TABLE questionnaire (
    tenant_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    current_version INT NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (tenant_id, id),
    CHECK (current_version > 0)
);

CREATE TABLE questionnaire_version (
    tenant_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    questionnaire_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    version_no INT NOT NULL,
    definition JSON NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (tenant_id, questionnaire_id, version_no),
    CONSTRAINT fk_questionnaire_version
        FOREIGN KEY (tenant_id, questionnaire_id) REFERENCES questionnaire (tenant_id, id),
    CHECK (version_no > 0)
);
