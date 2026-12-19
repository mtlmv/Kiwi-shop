ALTER TABLE product_variants ADD COLUMN material TEXT NOT NULL DEFAULT '';
ALTER TABLE product_variants ADD COLUMN style TEXT NOT NULL DEFAULT '';
ALTER TABLE product_variants DROP CONSTRAINT product_variants_product_id_color_key;
ALTER TABLE product_variants ADD CONSTRAINT product_variants_combination_key
  UNIQUE (product_id, color, material, style);
ALTER TABLE order_items ADD COLUMN material TEXT NOT NULL DEFAULT '';
ALTER TABLE order_items ADD COLUMN style TEXT NOT NULL DEFAULT '';
