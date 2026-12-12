-- Email delivery, reminders and customer links

-- Delivery tracking for the outbox. CAPTURED messages are kept locally and never sent.
ALTER TABLE email_message
    ADD COLUMN invoice_id          uuid REFERENCES invoice (id),
    ADD COLUMN attempts            int NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    ADD COLUMN next_attempt_at     timestamptz,
    ADD COLUMN last_error          text,
    ADD COLUMN sent_at             timestamptz,
    ADD COLUMN provider_message_id text;
CREATE INDEX email_message_due_idx ON email_message (next_attempt_at) WHERE status = 'PENDING';
CREATE INDEX email_message_invoice_idx ON email_message (invoice_id);

-- When reminders go out, in days relative to the due date (-3 = three days before).
CREATE TABLE reminder_rule (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    offset_days     int NOT NULL CHECK (offset_days BETWEEN -30 AND 90),
    enabled         boolean NOT NULL DEFAULT true,
    created_at      timestamptz NOT NULL,
    UNIQUE (organization_id, offset_days)
);

-- Off: due reminders wait in the work queue for someone to send or skip. On: they go at once.
ALTER TABLE organization ADD COLUMN reminders_auto_send boolean NOT NULL DEFAULT false;

CREATE TABLE reminder (
    id               uuid PRIMARY KEY,
    organization_id  uuid NOT NULL,
    invoice_id       uuid NOT NULL,
    offset_days      int NOT NULL,
    scheduled_for    date NOT NULL,
    status           text NOT NULL CHECK (status IN ('PENDING', 'SENT', 'SKIPPED', 'CANCELLED')),
    email_message_id uuid REFERENCES email_message (id),
    decided_by       uuid REFERENCES app_user (id),
    decided_at       timestamptz,
    note             text CHECK (length(note) <= 200),
    created_at       timestamptz NOT NULL,
    FOREIGN KEY (organization_id, invoice_id) REFERENCES invoice (organization_id, id),
    -- Running the daily job twice can never create the same reminder twice.
    UNIQUE (invoice_id, offset_days, scheduled_for)
);
CREATE INDEX reminder_org_status_idx ON reminder (organization_id, status);

-- Links that let a customer see one invoice without signing in. Only a hash of the token is kept.
CREATE TABLE portal_link (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL,
    invoice_id      uuid NOT NULL,
    token_hash      bytea NOT NULL UNIQUE,
    expires_at      timestamptz NOT NULL,
    revoked_at      timestamptz,
    created_by      uuid REFERENCES app_user (id),
    created_at      timestamptz NOT NULL,
    last_viewed_at  timestamptz,
    view_count      int NOT NULL DEFAULT 0,
    FOREIGN KEY (organization_id, invoice_id) REFERENCES invoice (organization_id, id)
);
CREATE INDEX portal_link_invoice_idx ON portal_link (invoice_id);
