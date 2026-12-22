ALTER TABLE users ADD COLUMN avatar_url VARCHAR(2048);

-- Session metadata. A session is a refresh token family; its one active row (unused, unrevoked) carries the current values.
ALTER TABLE refresh_tokens ADD COLUMN user_agent VARCHAR(512);
-- when the family started (the login), copied onto every rotated token
ALTER TABLE refresh_tokens ADD COLUMN session_created_at TIMESTAMPTZ NOT NULL DEFAULT now();
-- when this token was issued, so the active row's value is the session's last refresh ("last used")
ALTER TABLE refresh_tokens ADD COLUMN created_at TIMESTAMPTZ NOT NULL DEFAULT now();

CREATE INDEX refresh_tokens_user_idx ON refresh_tokens (user_id);
