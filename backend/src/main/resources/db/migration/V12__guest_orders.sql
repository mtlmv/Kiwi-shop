ALTER TABLE orders ALTER COLUMN user_id DROP NOT NULL;
ALTER TABLE orders ADD COLUMN guest_name TEXT;
ALTER TABLE orders ADD COLUMN guest_phone TEXT;
ALTER TABLE orders ADD CONSTRAINT guest_order_contact CHECK (
  (user_id IS NOT NULL AND guest_name IS NULL AND guest_phone IS NULL)
  OR (user_id IS NULL AND (
    (guest_name IS NOT NULL AND guest_phone IS NOT NULL)
    OR (guest_name IS NULL AND guest_phone IS NULL)
  ))
);
CREATE UNIQUE INDEX guest_order_idempotency ON orders(idempotency_key) WHERE user_id IS NULL;
