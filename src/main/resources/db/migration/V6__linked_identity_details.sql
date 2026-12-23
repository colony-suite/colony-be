ALTER TABLE linked_identities
    ADD COLUMN linked_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    ADD COLUMN email     VARCHAR(254),
    ADD COLUMN username  VARCHAR(100);
