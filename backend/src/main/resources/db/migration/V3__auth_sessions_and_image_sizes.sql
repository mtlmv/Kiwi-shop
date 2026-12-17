CREATE TABLE auth_sessions (
  token_hash BYTEA PRIMARY KEY,
  user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  expires_at TIMESTAMPTZ NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX auth_sessions_expiry_idx ON auth_sessions(expires_at);
ALTER TABLE product_images ADD COLUMN thumbnail_key TEXT;
ALTER TABLE product_images ADD COLUMN card_key TEXT;
ALTER TABLE product_images ADD COLUMN width INTEGER CHECK (width IS NULL OR width > 0);
ALTER TABLE product_images ADD COLUMN height INTEGER CHECK (height IS NULL OR height > 0);
