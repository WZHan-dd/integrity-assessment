CREATE TABLE synthetic_eligibility (
  activity_slug CHAR(36) NOT NULL,
  digest CHAR(64) NOT NULL,
  expires_at DATETIME(6) NOT NULL,
  consumed BOOLEAN NOT NULL DEFAULT FALSE,
  PRIMARY KEY (activity_slug,digest)
);
CREATE TABLE synthetic_ballot (
  tenant_id VARCHAR(64) NOT NULL,
  activity_id CHAR(36) NOT NULL,
  publication_no INT NOT NULL,
  id CHAR(36) NOT NULL,
  answers JSON NOT NULL,
  submitted_day DATE NOT NULL,
  PRIMARY KEY (tenant_id,activity_id,publication_no,id)
);
