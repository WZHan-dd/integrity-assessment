ALTER TABLE questionnaire
    ADD COLUMN deleted_at TIMESTAMP(6) NULL,
    ADD INDEX ix_questionnaire_active (tenant_id, deleted_at, created_at, id);
