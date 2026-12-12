-- Payments and credit notes

ALTER TABLE invoice ADD CONSTRAINT invoice_org_id_key UNIQUE (organization_id, id);

-- Running totals kept on the invoice, updated in the same transaction as each payment or
-- credit note, while the invoice row is locked.
ALTER TABLE invoice
    ADD COLUMN amount_paid     numeric(19, 4) NOT NULL DEFAULT 0 CHECK (amount_paid >= 0),
    ADD COLUMN amount_credited numeric(19, 4) NOT NULL DEFAULT 0 CHECK (amount_credited >= 0),
    -- Nothing may settle more than the invoice is worth.
    ADD CONSTRAINT invoice_not_oversettled
        CHECK (amount_paid + amount_credited + coalesce(written_off_amount, 0) <= total);

CREATE TABLE payment (
    id               uuid PRIMARY KEY,
    organization_id  uuid NOT NULL REFERENCES organization (id),
    customer_id      uuid NOT NULL,
    status           text NOT NULL CHECK (status IN ('RECORDED', 'REVERSED')),
    currency         text NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    amount           numeric(19, 4) NOT NULL CHECK (amount > 0),
    -- Money received but not yet applied to an invoice: the customer's credit.
    unallocated      numeric(19, 4) NOT NULL CHECK (unallocated >= 0 AND unallocated <= amount),
    received_on      date NOT NULL,
    method           text NOT NULL CHECK (method IN ('BANK_TRANSFER', 'UPI', 'CARD', 'CASH', 'CHEQUE', 'OTHER')),
    reference        text CHECK (length(reference) <= 100),
    notes            text CHECK (length(notes) <= 1000),
    -- Sent by the browser with each new payment, so a double click or a retry records it once.
    idempotency_key  text NOT NULL CHECK (length(idempotency_key) BETWEEN 8 AND 100),
    reversed_at      timestamptz,
    reversed_by      uuid REFERENCES app_user (id),
    reversal_reason  text CHECK (length(reversal_reason) <= 500),
    created_by       uuid NOT NULL REFERENCES app_user (id),
    created_at       timestamptz NOT NULL,
    version          bigint NOT NULL DEFAULT 0,
    FOREIGN KEY (organization_id, customer_id) REFERENCES customer (organization_id, id),
    UNIQUE (organization_id, idempotency_key),
    UNIQUE (organization_id, id),
    CHECK (status <> 'REVERSED' OR (reversed_at IS NOT NULL AND reversal_reason IS NOT NULL))
);
CREATE INDEX payment_org_customer_idx ON payment (organization_id, customer_id, received_on DESC);
CREATE INDEX payment_org_received_idx ON payment (organization_id, received_on DESC);

CREATE TABLE payment_allocation (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL,
    payment_id      uuid NOT NULL,
    invoice_id      uuid NOT NULL,
    amount          numeric(19, 4) NOT NULL CHECK (amount > 0),
    created_by      uuid NOT NULL REFERENCES app_user (id),
    created_at      timestamptz NOT NULL,
    FOREIGN KEY (organization_id, payment_id) REFERENCES payment (organization_id, id),
    FOREIGN KEY (organization_id, invoice_id) REFERENCES invoice (organization_id, id)
);
CREATE INDEX payment_allocation_payment_idx ON payment_allocation (payment_id);
CREATE INDEX payment_allocation_invoice_idx ON payment_allocation (invoice_id);

CREATE TABLE credit_note_number_sequence (
    organization_id uuid PRIMARY KEY REFERENCES organization (id),
    next_value      bigint NOT NULL CHECK (next_value > 0)
);

CREATE TABLE credit_note (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL,
    invoice_id      uuid NOT NULL,
    number          text NOT NULL,
    currency        text NOT NULL,
    amount          numeric(19, 4) NOT NULL CHECK (amount > 0),
    reason          text NOT NULL CHECK (length(reason) BETWEEN 1 AND 500),
    issued_by       uuid NOT NULL REFERENCES app_user (id),
    issued_at       timestamptz NOT NULL,
    FOREIGN KEY (organization_id, invoice_id) REFERENCES invoice (organization_id, id),
    UNIQUE (organization_id, number)
);
CREATE INDEX credit_note_invoice_idx ON credit_note (invoice_id);

-- Allocations and credit notes are permanent: a mistake is undone by reversing the payment.
CREATE FUNCTION refuse_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION '% rows cannot be changed or deleted', TG_TABLE_NAME;
END
$$;
CREATE TRIGGER payment_allocation_permanent BEFORE UPDATE OR DELETE ON payment_allocation
    FOR EACH ROW EXECUTE FUNCTION refuse_change();
CREATE TRIGGER credit_note_permanent BEFORE UPDATE OR DELETE ON credit_note
    FOR EACH ROW EXECUTE FUNCTION refuse_change();

-- Issued invoices may now also change their running totals, but only while still live.
CREATE OR REPLACE FUNCTION invoice_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    allowed text[] := ARRAY['status', 'voided_at', 'voided_by', 'void_reason', 'written_off_at', 'written_off_by',
                            'written_off_amount', 'write_off_reason', 'amount_paid', 'amount_credited',
                            'updated_at', 'version'];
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
