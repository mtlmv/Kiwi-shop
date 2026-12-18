CREATE INDEX IF NOT EXISTS telegram_updates_processed_idx ON telegram_updates(processed_at);
CREATE INDEX IF NOT EXISTS auth_sessions_expiry_idx ON auth_sessions(expires_at);
INSERT INTO attribute_definitions(category_id,id,name,position,options)
SELECT id,'item_type','Тип изделия',0,'[{"id":"1","name":"Кошелёк"},{"id":"2","name":"Ремень"},{"id":"3","name":"Другое"}]'::jsonb FROM categories WHERE slug='accessories';
INSERT INTO attribute_definitions(category_id,id,name,position,options)
SELECT id,'material','Материал',1,'[{"id":"1","name":"Кожа"},{"id":"2","name":"Экокожа"},{"id":"3","name":"Текстиль"},{"id":"4","name":"Металл"},{"id":"5","name":"Другое"}]'::jsonb FROM categories WHERE slug='accessories';
INSERT INTO attribute_definitions(category_id,id,name,position,options)
SELECT id,'color','Цвет',2,'[{"id":"1","name":"Черный"},{"id":"2","name":"Синий"},{"id":"3","name":"Коричневый"},{"id":"4","name":"Хаки"},{"id":"5","name":"Красный"},{"id":"6","name":"Серебристый"},{"id":"7","name":"Золотой"}]'::jsonb FROM categories WHERE slug='accessories';
