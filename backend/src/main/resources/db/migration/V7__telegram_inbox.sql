ALTER TABLE telegram_updates ADD COLUMN payload JSONB;
ALTER TABLE telegram_updates ADD COLUMN state TEXT NOT NULL DEFAULT 'DONE' CHECK(state IN ('PENDING','PROCESSING','DONE','FAILED'));
ALTER TABLE telegram_updates ADD COLUMN attempts INTEGER NOT NULL DEFAULT 0;
ALTER TABLE telegram_updates ADD COLUMN retry_at TIMESTAMPTZ NOT NULL DEFAULT now();
ALTER TABLE telegram_updates ADD COLUMN lease_until TIMESTAMPTZ;
CREATE INDEX telegram_updates_retry_idx ON telegram_updates(retry_at) WHERE state IN ('PENDING','PROCESSING');
