ALTER TABLE product_images ADD COLUMN focus_y SMALLINT NOT NULL DEFAULT 50 CHECK(focus_y BETWEEN 0 AND 100);
UPDATE product_images SET focus_y=90 WHERE storage_key LIKE '%2734e07e-051a-43bf-9049-896da65b6113%';
UPDATE product_images SET focus_y=73 WHERE storage_key LIKE '%5f579bbc-4a0d-4266-94f3-2ea52ac78dd2%';
CREATE TABLE media_cleanup (
 storage_key TEXT PRIMARY KEY,
 attempts INTEGER NOT NULL DEFAULT 0,
 next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 locked_until TIMESTAMPTZ,
 last_error TEXT
);
CREATE INDEX media_cleanup_due_idx ON media_cleanup(next_attempt_at);
