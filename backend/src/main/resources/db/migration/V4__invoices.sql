-- Invoices

ALTER TABLE organization
    ADD COLUMN invoice_prefix text NOT NULL DEFAULT 'INV-' CHECK (invoice_prefix ~ '^[A-Za-z0-9/-]{0,10}$');

-- Lets invoices point at a customer of the same organisation only.
ALTER TABLE customer ADD CONSTRAINT customer_org_id_key UNIQUE (organization_id, id);

-- One counter per organisation. Issuing locks the row until its transaction ends, so numbers
-- are never shared, and a failed issue rolls the counter back, so none are skipped.
CREATE TABLE invoice_number_sequence (
    organization_id uuid PRIMARY KEY REFERENCES organization (id),
    next_value      bigint NOT NULL CHECK (next_value > 0)
);

CREATE TABLE invoice (
    id                 uuid PRIMARY KEY,
    organization_id    uuid NOT NULL REFERENCES organization (id),
    customer_id        uuid NOT NULL,
    status             text NOT NULL CHECK (status IN ('DRAFT', 'ISSUED', 'VOID', 'WRITTEN_OFF')),
    number             text,
    currency           text NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    issue_date         date NOT NULL,
    due_date           date NOT NULL CHECK (due_date >= issue_date),
    reference          text CHECK (length(reference) <= 60),
    notes              text CHECK (length(notes) <= 2000),
    subtotal           numeric(19, 4) NOT NULL,
    discount_total     numeric(19, 4) NOT NULL,
    tax_total          numeric(19, 4) NOT NULL,
    total              numeric(19, 4) NOT NULL CHECK (total >= 0),
    -- Copies of the seller's and buyer's details as they were when issued (JSON).
    seller_snapshot    text,
    buyer_snapshot     text,
    issued_at          timestamptz,
    issued_by          uuid REFERENCES app_user (id),
    voided_at          timestamptz,
    voided_by          uuid REFERENCES app_user (id),
    void_reason        text CHECK (length(void_reason) <= 500),
    written_off_at     timestamptz,
    written_off_by     uuid REFERENCES app_user (id),
    written_off_amount numeric(19, 4),
    write_off_reason   text CHECK (length(write_off_reason) <= 500),
    created_by         uuid NOT NULL REFERENCES app_user (id),
    created_at         timestamptz NOT NULL,
    updated_at         timestamptz NOT NULL,
    version            bigint NOT NULL DEFAULT 0,
    FOREIGN KEY (organization_id, customer_id) REFERENCES customer (organization_id, id),
    UNIQUE (organization_id, number),
    CHECK ((status = 'DRAFT') = (number IS NULL)),
    CHECK (status = 'DRAFT' OR (issued_at IS NOT NULL AND seller_snapshot IS NOT NULL AND buyer_snapshot IS NOT NULL)),
    CHECK (status <> 'VOID' OR (voided_at IS NOT NULL AND void_reason IS NOT NULL)),
    CHECK (status <> 'WRITTEN_OFF' OR (written_off_at IS NOT NULL AND write_off_reason IS NOT NULL))
);
CREATE INDEX invoice_org_status_idx ON invoice (organization_id, status, due_date);
CREATE INDEX invoice_org_customer_idx ON invoice (organization_id, customer_id);

CREATE TABLE invoice_line (
    invoice_id       uuid NOT NULL REFERENCES invoice (id) ON DELETE CASCADE,
    position         int NOT NULL CHECK (position BETWEEN 0 AND 199),
    description      text NOT NULL CHECK (length(description) BETWEEN 1 AND 500),
    quantity         numeric(12, 4) NOT NULL CHECK (quantity > 0),
    unit_price       numeric(19, 4) NOT NULL CHECK (unit_price >= 0),
    discount_percent numeric(7, 4) NOT NULL DEFAULT 0 CHECK (discount_percent BETWEEN 0 AND 100),
    tax_code_id      uuid REFERENCES tax_code (id),
    tax_code_name    text,
    gross            numeric(19, 4) NOT NULL,
    discount         numeric(19, 4) NOT NULL,
    net              numeric(19, 4) NOT NULL,
    tax              numeric(19, 4) NOT NULL,
    total            numeric(19, 4) NOT NULL,
    PRIMARY KEY (invoice_id, position)
);

-- Each line's tax, one row per tax part (for example CGST and SGST), with the rate used.
CREATE TABLE invoice_line_tax (
    invoice_id uuid NOT NULL REFERENCES invoice (id) ON DELETE CASCADE,
    position   int NOT NULL CHECK (position >= 0),
    line_index int NOT NULL CHECK (line_index >= 0),
    name       text NOT NULL,
    rate       numeric(7, 4) NOT NULL,
    amount     numeric(19, 4) NOT NULL,
    PRIMARY KEY (invoice_id, position)
);

-- Issued invoices are permanent records. After issue only the status (to void or written off)
-- and its bookkeeping columns may change, and nothing may be deleted. This holds even for
-- direct SQL, not just for the application.
CREATE FUNCTION invoice_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    allowed text[] := ARRAY['status', 'voided_at', 'voided_by', 'void_reason', 'written_off_at', 'written_off_by',
                            'written_off_amount', 'write_off_reason', 'updated_at', 'version'];
BEGIN
    IF TG_OP = 'DELETE' THEN
        IF OLD.status <> 'DRAFT' THEN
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
    END IF;
    RETURN NEW;
END
$$;

CREATE TRIGGER invoice_guard BEFORE UPDATE OR DELETE ON invoice
    FOR EACH ROW EXECUTE FUNCTION invoice_guard();

CREATE FUNCTION invoice_child_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    parent_status text;
BEGIN
    SELECT status INTO parent_status FROM invoice
    WHERE id = CASE WHEN TG_OP = 'DELETE' THEN OLD.invoice_id ELSE NEW.invoice_id END;
    IF parent_status IS NOT NULL AND parent_status <> 'DRAFT' THEN
        RAISE EXCEPTION 'lines of issued invoices cannot be changed';
    END IF;
    RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END
$$;

CREATE TRIGGER invoice_line_guard BEFORE INSERT OR UPDATE OR DELETE ON invoice_line
    FOR EACH ROW EXECUTE FUNCTION invoice_child_guard();
CREATE TRIGGER invoice_line_tax_guard BEFORE INSERT OR UPDATE OR DELETE ON invoice_line_tax
    FOR EACH ROW EXECUTE FUNCTION invoice_child_guard();
