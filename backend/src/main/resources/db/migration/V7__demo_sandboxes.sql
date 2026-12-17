-- Demo sandboxes: each visitor to the public demo gets an organisation of their own, filled with
-- sample data, which is deleted after 24 hours.

ALTER TABLE organization
    ADD COLUMN is_demo         boolean NOT NULL DEFAULT false,
    ADD COLUMN demo_expires_at timestamptz,
    ADD CONSTRAINT organization_demo_expiry CHECK (NOT is_demo OR demo_expires_at IS NOT NULL);
CREATE INDEX organization_demo_expiry_idx ON organization (demo_expires_at) WHERE is_demo;

ALTER TABLE app_user ADD COLUMN is_demo boolean NOT NULL DEFAULT false;

-- Issued invoices, allocations, credit notes and the audit log refuse deletion. The one
-- exception: the clean-up job may delete the rows of an expired demo organisation, which it
-- names for the length of its own transaction with SET LOCAL app.purge_organization. Edits
-- remain impossible, and only that one organisation's rows are affected.
CREATE FUNCTION purging(org uuid) RETURNS boolean LANGUAGE sql STABLE AS $$
    SELECT coalesce(current_setting('app.purge_organization', true), '') = org::text
$$;

CREATE OR REPLACE FUNCTION invoice_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    allowed text[] := ARRAY['status', 'voided_at', 'voided_by', 'void_reason', 'written_off_at', 'written_off_by',
                            'written_off_amount', 'write_off_reason', 'amount_paid', 'amount_credited',
                            'updated_at', 'version'];
BEGIN
    IF TG_OP = 'DELETE' THEN
        IF OLD.status <> 'DRAFT' AND NOT purging(OLD.organization_id) THEN
            RAISE EXCEPTION 'issued invoices cannot be deleted';
        END IF;
        RETURN OLD;
    END IF;
    IF OLD.status <> 'DRAFT' THEN
        IF (to_jsonb(NEW) - allowed) IS DISTINCT FROM (to_jsonb(OLD) - allowed) THEN
            RAISE EXCEPTION 'issued invoices cannot be edited';
        END IF;
        IF NEW.status <> OLD.status AND NOT (OLD.status = 'ISSUED' AND NEW.status IN ('VOID', 'WRITTEN_OFF')) THEN
            RAISE EXCEPTION 'invoice status cannot change from % to %', OLD.status, NEW.status;
        END IF;
        IF (NEW.amount_paid, NEW.amount_credited) IS DISTINCT FROM (OLD.amount_paid, OLD.amount_credited)
           AND OLD.status <> 'ISSUED' THEN
            RAISE EXCEPTION 'payments and credits apply only to issued invoices';
        END IF;
    ELSIF NEW.amount_paid <> 0 OR NEW.amount_credited <> 0 THEN
        RAISE EXCEPTION 'drafts cannot be paid or credited';
    END IF;
    RETURN NEW;
END
$$;

CREATE OR REPLACE FUNCTION invoice_child_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    parent_status text;
    parent_org    uuid;
BEGIN
    SELECT status, organization_id INTO parent_status, parent_org FROM invoice
    WHERE id = CASE WHEN TG_OP = 'DELETE' THEN OLD.invoice_id ELSE NEW.invoice_id END;
    IF parent_status IS NOT NULL AND parent_status <> 'DRAFT'
       AND NOT (TG_OP = 'DELETE' AND purging(parent_org)) THEN
        RAISE EXCEPTION 'lines of issued invoices cannot be changed';
    END IF;
    RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END
$$;

CREATE OR REPLACE FUNCTION refuse_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' AND purging(OLD.organization_id) THEN
        RETURN OLD;
    END IF;
    RAISE EXCEPTION '% rows cannot be changed or deleted', TG_TABLE_NAME;
END
$$;

CREATE OR REPLACE FUNCTION audit_event_is_append_only() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' AND purging(OLD.organization_id) THEN
        RETURN OLD;
    END IF;
    RAISE EXCEPTION 'audit events cannot be changed or deleted';
END
$$;
