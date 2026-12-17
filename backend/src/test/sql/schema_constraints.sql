-- Run against an isolated migrated PostgreSQL database. All fixtures roll back.
BEGIN;
INSERT INTO users(telegram_id,first_name) VALUES(999999,'Schema test');
INSERT INTO products(category_id,name) SELECT id,'Schema test' FROM categories WHERE slug='bags';
INSERT INTO product_variants(product_id,sku,color,price,on_hand) SELECT id,'SCHEMA-TEST','Черный',100,1 FROM products WHERE name='Schema test';
DO $$
BEGIN
 BEGIN
  UPDATE product_variants SET reserved=2 WHERE sku='SCHEMA-TEST';
  RAISE EXCEPTION 'Overselling constraint missing';
 EXCEPTION WHEN check_violation THEN NULL;
 END;
 BEGIN
  UPDATE product_variants SET price=-1 WHERE sku='SCHEMA-TEST';
  RAISE EXCEPTION 'Price constraint missing';
 EXCEPTION WHEN check_violation THEN NULL;
 END;
END $$;
UPDATE product_variants SET reserved=1 WHERE sku='SCHEMA-TEST';
DO $$
DECLARE affected INTEGER;
BEGIN
 UPDATE product_variants SET reserved=reserved+1 WHERE sku='SCHEMA-TEST' AND on_hand-reserved>=1;
 GET DIAGNOSTICS affected = ROW_COUNT;
 IF affected <> 0 THEN RAISE EXCEPTION 'Unavailable unit was reserved'; END IF;
END $$;
ROLLBACK;
