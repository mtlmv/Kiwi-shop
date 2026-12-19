UPDATE attribute_definitions
SET filterable = false
WHERE category_id = (SELECT id FROM categories WHERE slug = 'watches')
  AND id NOT IN ('color', 'case_material', 'strap_material', 'clasp');

UPDATE attribute_definitions
SET name = 'Вид аксессуара'
WHERE category_id = (SELECT id FROM categories WHERE slug = 'accessories')
  AND id = 'item_type';
