CREATE TABLE activity_group (
    tenant_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    activity_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    name VARCHAR(120) COLLATE utf8mb4_0900_bin NOT NULL,
    PRIMARY KEY (tenant_id,activity_id,name),
    FOREIGN KEY (tenant_id,activity_id) REFERENCES assessment_activity(tenant_id,id)
) DEFAULT CHARACTER SET utf8mb4;

INSERT INTO activity_group (tenant_id,activity_id,name)
SELECT DISTINCT tenant_id,activity_id,group_name COLLATE utf8mb4_0900_bin
FROM activity_recipient WHERE group_name<>'';
