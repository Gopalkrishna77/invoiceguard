-- Company profile: printed on invoices and used as defaults

ALTER TABLE organization
    ADD COLUMN legal_name          text CHECK (length(legal_name) <= 200),
    ADD COLUMN email               text CHECK (length(email) <= 254),
    ADD COLUMN phone               text CHECK (length(phone) <= 40),
    ADD COLUMN website             text CHECK (length(website) <= 200),
    ADD COLUMN tax_number          text CHECK (length(tax_number) <= 50),
    ADD COLUMN address_line1       text CHECK (length(address_line1) <= 200),
    ADD COLUMN address_line2       text CHECK (length(address_line2) <= 200),
    ADD COLUMN city                text CHECK (length(city) <= 100),
    ADD COLUMN region              text CHECK (length(region) <= 100),
    ADD COLUMN postal_code         text CHECK (length(postal_code) <= 20),
    ADD COLUMN country_code        text CHECK (country_code ~ '^[A-Z]{2}$'),
    ADD COLUMN default_currency    text NOT NULL DEFAULT 'INR' CHECK (default_currency ~ '^[A-Z]{3}$'),
    ADD COLUMN time_zone           text NOT NULL DEFAULT 'Asia/Kolkata',
    ADD COLUMN payment_terms_days  int NOT NULL DEFAULT 30 CHECK (payment_terms_days BETWEEN 0 AND 365),
    ADD COLUMN updated_at          timestamptz;

-- Kept apart from organization so ordinary reads never load the image.
CREATE TABLE organization_logo (
    organization_id uuid PRIMARY KEY REFERENCES organization (id),
    content_type    text NOT NULL CHECK (content_type = 'image/png'),
    data            bytea NOT NULL CHECK (octet_length(data) <= 524288),
    updated_at      timestamptz NOT NULL
);

-- Lets other tables point at a member of the same organisation only.
ALTER TABLE membership ADD CONSTRAINT membership_org_id_key UNIQUE (organization_id, id);

-- Tax codes, each made of one or more components (for example CGST 9% + SGST 9%)

CREATE TABLE tax_code (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    name            text NOT NULL CHECK (length(name) BETWEEN 1 AND 60),
    description     text CHECK (length(description) <= 200),
    archived_at     timestamptz,
    created_at      timestamptz NOT NULL,
    updated_at      timestamptz NOT NULL,
    UNIQUE (organization_id, id)
);
CREATE UNIQUE INDEX tax_code_name_idx ON tax_code (organization_id, lower(name));

CREATE TABLE tax_component (
    tax_code_id uuid NOT NULL REFERENCES tax_code (id) ON DELETE CASCADE,
    position    int NOT NULL CHECK (position BETWEEN 0 AND 9),
    name        text NOT NULL CHECK (length(name) BETWEEN 1 AND 40),
    -- A percentage, for example 9.0000 for 9%.
    rate        numeric(7, 4) NOT NULL CHECK (rate >= 0 AND rate <= 100),
    PRIMARY KEY (tax_code_id, position)
);

-- Customers and their contacts

CREATE TABLE customer (
    id                  uuid PRIMARY KEY,
    organization_id     uuid NOT NULL REFERENCES organization (id),
    display_name        text NOT NULL CHECK (length(display_name) BETWEEN 1 AND 120),
    legal_name          text CHECK (length(legal_name) <= 200),
    email               text CHECK (length(email) <= 254),
    phone               text CHECK (length(phone) <= 40),
    tax_number          text CHECK (length(tax_number) <= 50),
    address_line1       text CHECK (length(address_line1) <= 200),
    address_line2       text CHECK (length(address_line2) <= 200),
    city                text CHECK (length(city) <= 100),
    region              text CHECK (length(region) <= 100),
    postal_code         text CHECK (length(postal_code) <= 20),
    country_code        text CHECK (country_code ~ '^[A-Z]{2}$'),
    currency            text NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    -- Empty means "use the organisation's default".
    payment_terms_days  int CHECK (payment_terms_days BETWEEN 0 AND 365),
    notes               text CHECK (length(notes) <= 2000),
    account_manager_id  uuid,
    archived_at         timestamptz,
    created_at          timestamptz NOT NULL,
    updated_at          timestamptz NOT NULL,
    UNIQUE (organization_id, id),
    -- The account manager must belong to the same organisation.
    FOREIGN KEY (organization_id, account_manager_id) REFERENCES membership (organization_id, id)
);
CREATE INDEX customer_org_name_idx ON customer (organization_id, lower(display_name));
CREATE INDEX customer_account_manager_idx ON customer (organization_id, account_manager_id);

-- At most one billing contact per customer is checked in the application: a unique index here
-- would reject the in-between state while contacts are reordered in one save.
CREATE TABLE customer_contact (
    customer_id uuid NOT NULL REFERENCES customer (id) ON DELETE CASCADE,
    position    int NOT NULL CHECK (position BETWEEN 0 AND 19),
    name        text NOT NULL CHECK (length(name) BETWEEN 1 AND 100),
    email       text CHECK (length(email) <= 254),
    phone       text CHECK (length(phone) <= 40),
    job_title   text CHECK (length(job_title) <= 100),
    -- The person invoices are sent to.
    is_billing  boolean NOT NULL DEFAULT false,
    PRIMARY KEY (customer_id, position)
);
