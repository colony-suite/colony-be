-- Uploaded profile photos; users.avatar_url points at GET /api/account/avatar/{user_id}.
CREATE TABLE avatars (
    user_id      UUID PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    content_type VARCHAR(20) NOT NULL,
    data         BYTEA       NOT NULL,
    updated_at   TIMESTAMPTZ NOT NULL
);
