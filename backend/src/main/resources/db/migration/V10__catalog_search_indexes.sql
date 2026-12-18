CREATE EXTENSION IF NOT EXISTS pg_trgm;
CREATE INDEX products_name_trgm_idx ON products USING GIN (name gin_trgm_ops) WHERE status = 'PUBLISHED';
CREATE INDEX products_attrs_gin_idx ON products USING GIN (attributes jsonb_path_ops) WHERE status = 'PUBLISHED';
