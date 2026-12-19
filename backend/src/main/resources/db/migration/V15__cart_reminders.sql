ALTER TABLE users ADD COLUMN cart_reminders_enabled BOOLEAN NOT NULL DEFAULT TRUE;

ALTER TABLE carts ADD COLUMN updated_at TIMESTAMPTZ NOT NULL DEFAULT now();
ALTER TABLE carts ADD COLUMN reminder_sent_at TIMESTAMPTZ;

CREATE INDEX carts_reminder_due_idx ON carts(updated_at)
  WHERE reminder_sent_at IS NULL;
