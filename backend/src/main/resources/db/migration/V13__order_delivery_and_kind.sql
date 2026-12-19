ALTER TABLE orders DROP CONSTRAINT guest_order_contact;
ALTER TABLE orders ADD CONSTRAINT order_contact_pair CHECK (
  (guest_name IS NULL AND guest_phone IS NULL)
  OR (guest_name IS NOT NULL AND guest_phone IS NOT NULL)
);
ALTER TABLE orders ADD COLUMN kind TEXT NOT NULL DEFAULT 'CART'
  CHECK (kind IN ('CART','QUICK'));
ALTER TABLE orders ADD COLUMN delivery TEXT
  CHECK (delivery IN ('CITY','OZON','WB'));
ALTER TABLE orders ADD COLUMN delivery_details TEXT;
