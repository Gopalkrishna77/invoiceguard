-- Organisations, people and their roles

CREATE TABLE organization (
    id         uuid PRIMARY KEY,
    name       text NOT NULL CHECK (length(name) BETWEEN 1 AND 120),
    created_at timestamptz NOT NULL
);

CREATE TABLE app_user (
    id                  uuid PRIMARY KEY,
    -- Stored lower-case so uniqueness ignores case.
    email               text NOT NULL UNIQUE CHECK (email = lower(email) AND length(email) BETWEEN 3 AND 254),
    full_name           text NOT NULL CHECK (length(full_name) BETWEEN 1 AND 100),
    password_hash       text NOT NULL,
    password_changed_at timestamptz NOT NULL,
    created_at          timestamptz NOT NULL
);

CREATE TABLE membership (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    user_id         uuid NOT NULL REFERENCES app_user (id),
    role            text NOT NULL CHECK (role IN ('OWNER', 'FINANCE_ADMIN', 'AR_SPECIALIST', 'SALES_MANAGER', 'ACCOUNTANT')),
    status          text NOT NULL CHECK (status IN ('ACTIVE', 'DEACTIVATED')),
    created_at      timestamptz NOT NULL,
    updated_at      timestamptz NOT NULL,
    UNIQUE (organization_id, user_id)
);
CREATE INDEX membership_user_idx ON membership (user_id);

CREATE TABLE invitation (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    email           text NOT NULL CHECK (email = lower(email)),
    role            text NOT NULL CHECK (role IN ('OWNER', 'FINANCE_ADMIN', 'AR_SPECIALIST', 'SALES_MANAGER', 'ACCOUNTANT')),
    -- Only a SHA-256 hash of the link's token is kept, so a database leak cannot be used to join.
    token_hash      bytea NOT NULL UNIQUE,
    invited_by      uuid NOT NULL REFERENCES app_user (id),
    expires_at      timestamptz NOT NULL,
    accepted_at     timestamptz,
    revoked_at      timestamptz,
    created_at      timestamptz NOT NULL,
    CHECK (accepted_at IS NULL OR revoked_at IS NULL)
);
-- At most one open invitation per address and organisation.
CREATE UNIQUE INDEX invitation_open_email_idx ON invitation (organization_id, email)
    WHERE accepted_at IS NULL AND revoked_at IS NULL;

CREATE TABLE password_reset_token (
    id         uuid PRIMARY KEY,
    user_id    uuid NOT NULL REFERENCES app_user (id),
    token_hash bytea NOT NULL UNIQUE,
    expires_at timestamptz NOT NULL,
    used_at    timestamptz,
    created_at timestamptz NOT NULL
);
CREATE INDEX password_reset_token_user_idx ON password_reset_token (user_id);

-- Emails waiting to be sent. Until a provider is connected (milestone 6) they are only captured.

CREATE TABLE email_message (
    id              uuid PRIMARY KEY,
    organization_id uuid REFERENCES organization (id),
    kind            text NOT NULL,
    to_address      text NOT NULL,
    subject         text NOT NULL,
    body_text       text NOT NULL,
    status          text NOT NULL CHECK (status IN ('CAPTURED', 'PENDING', 'SENT', 'FAILED')),
    created_at      timestamptz NOT NULL
);
CREATE INDEX email_message_created_idx ON email_message (created_at DESC);

-- Append-only history of sensitive actions

CREATE TABLE audit_event (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    actor_user_id   uuid REFERENCES app_user (id),
    action          text NOT NULL,
    target_type     text,
    target_id       uuid,
    details         jsonb NOT NULL DEFAULT '{}',
    occurred_at     timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX audit_event_org_idx ON audit_event (organization_id, id DESC);

CREATE FUNCTION audit_event_is_append_only() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'audit events cannot be changed or deleted';
END
$$;

CREATE TRIGGER audit_event_append_only
    BEFORE UPDATE OR DELETE ON audit_event
    FOR EACH ROW EXECUTE FUNCTION audit_event_is_append_only();

-- Sign-in sessions (schema from Spring Session JDBC 4.1, PostgreSQL version)

CREATE TABLE spring_session (
    primary_id            char(36) NOT NULL PRIMARY KEY,
    session_id            char(36) NOT NULL,
    creation_time         bigint NOT NULL,
    last_access_time      bigint NOT NULL,
    max_inactive_interval int NOT NULL,
    expiry_time           bigint NOT NULL,
    principal_name        varchar(100)
);
CREATE UNIQUE INDEX spring_session_ix1 ON spring_session (session_id);
CREATE INDEX spring_session_ix2 ON spring_session (expiry_time);
CREATE INDEX spring_session_ix3 ON spring_session (principal_name);

CREATE TABLE spring_session_attributes (
    session_primary_id char(36) NOT NULL REFERENCES spring_session (primary_id) ON DELETE CASCADE,
    attribute_name     varchar(200) NOT NULL,
    attribute_bytes    bytea NOT NULL,
    PRIMARY KEY (session_primary_id, attribute_name)
);
