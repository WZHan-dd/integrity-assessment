ALTER TABLE activity_recipient
    ADD COLUMN company VARCHAR(120) NOT NULL DEFAULT '',

    ADD COLUMN verified BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN completed BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE activity_verification_challenge
    ADD COLUMN recipient_phone VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD COLUMN ballot_session CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD COLUMN ballot_session_expires TIMESTAMP NULL,
    ADD UNIQUE KEY uq_ballot_session (ballot_session);

CREATE TABLE anonymous_ballot (
    tenant_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    activity_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    publication_no INT NOT NULL,
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    answers JSON NOT NULL,
    submitted_day DATE NOT NULL,
    PRIMARY KEY (tenant_id, activity_id, publication_no, id),
    FOREIGN KEY (tenant_id, activity_id, publication_no)
        REFERENCES activity_publication (tenant_id, activity_id, publication_no)
);
