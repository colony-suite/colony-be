-- Change-email tokens: only the SHA-256 hash is stored. used_at set = consumed or replaced by a newer request.
CREATE TABLE email_change_tokens (
    id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id    UUID         NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    new_email  VARCHAR(254) NOT NULL,
    token_hash VARCHAR(64)  NOT NULL UNIQUE,
    expires_at TIMESTAMPTZ  NOT NULL,
    used_at    TIMESTAMPTZ,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX email_change_tokens_user_idx ON email_change_tokens (user_id);
