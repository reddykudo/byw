CREATE TABLE contributor_categories (
    id uuid NOT NULL,
    code varchar(50) NOT NULL CHECK (code ~ '^[A-Z][A-Z0-9]*(_[A-Z0-9]+)*$'),
    name varchar(50) NOT NULL CHECK (name = btrim(name) AND name <> ''),
    is_active boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    deleted_at timestamptz,
    CONSTRAINT pk_contributor_categories PRIMARY KEY (id),
    CONSTRAINT uq_contributor_categories_code UNIQUE (code)
);
GRANT SELECT ON contributor_categories TO contributor_runtime;

CREATE UNIQUE INDEX uq_category_name ON contributor_categories (lower(name));

CREATE TABLE contributors (
    id uuid NOT NULL,
    full_name varchar(150) NOT NULL CHECK (btrim(full_name) <> ''),
    username varchar(20) NOT NULL CHECK (username ~ '^[a-z0-9]{7,20}$'),
    email_encrypted bytea NOT NULL,
    email_lookup_hash bytea NOT NULL CHECK (octet_length(email_lookup_hash) = 32),
    primary_phone_encrypted bytea NOT NULL,
    primary_phone_lookup_hash bytea NOT NULL CHECK (octet_length(primary_phone_lookup_hash) = 32),
    secondary_phone_encrypted bytea,
    category_id uuid NOT NULL,
    status varchar(20) NOT NULL DEFAULT 'INACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE', 'BLOCKED')),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    deleted_at timestamptz,
    CONSTRAINT pk_contributors PRIMARY KEY (id),
    CONSTRAINT uq_contributors_username UNIQUE (username),
    CONSTRAINT uq_contributors_email_lookup_hash UNIQUE (email_lookup_hash),
    CONSTRAINT uq_contributors_primary_phone_lookup_hash UNIQUE (primary_phone_lookup_hash),
    CONSTRAINT fk_contributors_contributor_categories FOREIGN KEY (category_id)
        REFERENCES contributor_categories(id) ON UPDATE RESTRICT ON DELETE RESTRICT
);
CREATE INDEX idx_contributors_category ON contributors (category_id);
GRANT SELECT, UPDATE (secondary_phone_encrypted, updated_at, version) ON contributors TO contributor_runtime;

CREATE TABLE contributor_profiles (
    id uuid NOT NULL,
    contributor_id uuid NOT NULL,
    profile_picture_key varchar(500) NOT NULL CHECK (btrim(profile_picture_key) <> ''),
    biography varchar(100),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    deleted_at timestamptz,
    CONSTRAINT pk_contributor_profiles PRIMARY KEY (id),
    CONSTRAINT uq_contributor_profiles_contributor_id UNIQUE (contributor_id),
    CONSTRAINT fk_contributor_profiles_contributors FOREIGN KEY (contributor_id)
        REFERENCES contributors(id) ON UPDATE RESTRICT ON DELETE RESTRICT
);
GRANT SELECT, UPDATE (profile_picture_key, biography, updated_at, version) ON contributor_profiles TO contributor_runtime;

CREATE TABLE contributor_credentials (
    id uuid NOT NULL,
    contributor_id uuid NOT NULL,
    password_hash varchar(255) NOT NULL CHECK (btrim(password_hash) <> ''),
    password_changed_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    must_change_password boolean NOT NULL DEFAULT false,
    failed_login_attempts integer NOT NULL DEFAULT 0 CHECK (failed_login_attempts >= 0),
    locked_until timestamptz,
    last_login_at timestamptz,
    last_failed_login_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    deleted_at timestamptz,
    CONSTRAINT pk_contributor_credentials PRIMARY KEY (id),
    CONSTRAINT uq_contributor_credentials_contributor_id UNIQUE (contributor_id),
    CONSTRAINT fk_contributor_credentials_contributors FOREIGN KEY (contributor_id)
        REFERENCES contributors(id) ON UPDATE RESTRICT ON DELETE RESTRICT
);
GRANT SELECT, UPDATE (password_hash, password_changed_at, must_change_password, failed_login_attempts, locked_until, last_login_at, last_failed_login_at, updated_at, version) ON contributor_credentials TO contributor_runtime;

CREATE TABLE contributor_social_links (
    id uuid NOT NULL,
    contributor_id uuid NOT NULL,
    platform varchar(30) NOT NULL CHECK (platform IN ('YOUTUBE', 'INSTAGRAM', 'FACEBOOK', 'LINKEDIN', 'X', 'GITHUB', 'WEBSITE')),
    url varchar(2048) NOT NULL CHECK (url = btrim(url) AND url ~ '^https://[^[:space:]]+$'),
    display_name varchar(50) CHECK (btrim(display_name) <> ''),
    is_active boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    deleted_at timestamptz,
    CONSTRAINT pk_contributor_social_links PRIMARY KEY (id),
    CONSTRAINT fk_contributor_social_links_contributors FOREIGN KEY (contributor_id)
        REFERENCES contributors(id) ON UPDATE RESTRICT ON DELETE RESTRICT
);
CREATE INDEX idx_contributor_social_links_owner ON contributor_social_links (contributor_id);
GRANT SELECT, INSERT, UPDATE ON contributor_social_links TO contributor_runtime;
