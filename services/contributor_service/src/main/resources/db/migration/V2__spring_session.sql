CREATE TABLE spring_session (
    primary_id char(36) CONSTRAINT pk_spring_session PRIMARY KEY,
    session_id char(36) NOT NULL CONSTRAINT uq_spring_session UNIQUE,
    creation_time bigint NOT NULL,
    last_access_time bigint NOT NULL,
    max_inactive_interval integer NOT NULL,
    expiry_time bigint NOT NULL,
    principal_name varchar(100)
);
CREATE INDEX idx_session_expiry ON spring_session (expiry_time);
CREATE INDEX idx_session_principal ON spring_session (principal_name);

CREATE TABLE spring_session_attributes (
    session_primary_id char(36) NOT NULL,
    attribute_name varchar(200) NOT NULL,
    attribute_bytes bytea NOT NULL,
    CONSTRAINT pk_session_attributes PRIMARY KEY (session_primary_id, attribute_name),
    CONSTRAINT fk_session_attributes FOREIGN KEY (session_primary_id)
        REFERENCES spring_session(primary_id) ON DELETE CASCADE
);
GRANT SELECT, INSERT, UPDATE, DELETE ON spring_session, spring_session_attributes TO contributor_runtime;
