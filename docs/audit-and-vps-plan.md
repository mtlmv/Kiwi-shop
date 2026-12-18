# Kiwi Shop — технический аудит, уязвимости и план оптимизации под VPS

Дата среза: 18 декабря 2026 года · коммит `a9b6a02` (`main`).  
Целевая конфигурация сервера: **2 vCPU, 4–6 ГБ ОЗУ, 40–50 ГБ SSD + внешнее S3-хранилище**.

---

## 1. Уязвимости, риски безопасности и отказоустойчивости (OOM / DoS)

### Критические (исправить до выкладки на сервер)

1. **Создание нового `S3Client` на каждый запрос фото (утечка сокетов и CPU/RAM DoS)**
   - **Где:** `backend/src/main/java/shop/kiwi/telegram/S3Storage.java` (`client()` вызывается внутри каждого `get()` и `put()`), а `backend/src/main/java/shop/kiwi/catalog/MediaController.java` вычитывает весь файл в `byte[]` в память JVM.
   - **Риск:** AWS SDK v2 внутри `S3Client.build()` поднимает полноценный HTTP-пул. Если 15 человек откроют каталог по 20 фото (300 запросов), 2 ядра процессора захлебнутся на создании/закрытии 300 клиентов, а heap JVM забьётся массивами `byte[]`.
   - **Решение:** Сделать `S3Client` единым Spring `@Bean` (singleton), а раздачу картинок вынести из JVM (см. раздел 4.2).

2. **Транзакция БД поверх внешних HTTP-вызовов в Webhook бота**
   - **Где:** `backend/src/main/java/shop/kiwi/telegram/TelegramWebhookController.java` (`@Transactional` на `receive` и `process`).
   - **Риск:** Внутри открытой транзакции PostgreSQL идут синхронные запросы к `api.telegram.org`, скачивание фото до 20 МБ, ресайз 3 JPEG на CPU и выгрузка в S3. При задержке сети все 10 соединений пула HikariCP зависнут — магазин перестанет отвечать всем покупателям. При ошибке отправки ответа транзакция откатит `INSERT INTO telegram_updates`, и Telegram устроит шторм повторных вебхуков.
   - **Решение:** Фиксировать `update_id` короткой отдельной транзакцией, а сетевые вызовы и обработку фото вынести за пределы `@Transactional`.

3. **Защита от Image Bomb и OOM при загрузке фото**
   - **Где:** `backend/src/main/java/shop/kiwi/telegram/AdminPhotoService.java` и `backend/src/main/java/shop/kiwi/telegram/TelegramBotClient.java`.
   - **Риск:** Файл сначала целиком скачивается в `byte[]`, и только потом проверяется лимит 20 МБ. Декодирование `ImageIO.read()` сжатого JPEG с огромным разрешением (например, 12000×12000 px) аллоцирует ~570 МБ RAM на один `BufferedImage` (+ ресайзы) и уронит контейнер по `OutOfMemoryError`. Кроме того, у `RestClient.create()` в `TelegramBotClient` не заданы `connectTimeout` / `readTimeout` — зависший сокет навечно заблокирует поток.
   - **Решение:** Проверять `file_size` в ответе `getFile` до скачивания, проверять `ImageReader.getWidth(0) * getHeight(0) <= 25_000_000` (до 25 Мп) перед `ImageIO.read`, задать таймауты 5с/15с в `RestClient`.

4. **Спам сессиями и забивание диска 40–50 ГБ**
   - **Где:** `backend/src/main/java/shop/kiwi/auth/AuthController.java`, таблицы `auth_sessions` и `telegram_updates` (`V1__store_schema.sql`, `V3__auth_sessions_and_image_sizes.sql`).
   - **Риск:** На `POST /api/v1/auth/telegram` нет rate-limit. Один и тот же валидный `initData` живёт 1 час — им можно сгенерировать миллионы строк в `auth_sessions` и забить диск. Фоновой очистки протухших сессий и старых `telegram_updates` нет.
   - **Решение:** Ограничить rate-limit в Nginx (например, `5r/m` на IP для `/api/v1/auth/telegram`), удалять старые сессии пользователя (оставляя последние 3–5) и добавить `@Scheduled` очистку `expires_at < now()` и `telegram_updates` старше 7 дней.

5. **Скомпрометированный токен бота и версии зависимостей**
   - Токен бота ранее передавался в переписке — **обязательно перевыпустить через `@BotFather` (`/revoke`)**.
   - Обновить `spring-boot-starter-parent` в `backend/pom.xml` с `3.5.0` до актуального патч-релиза ветки `3.5.x`.

### Средние / архитектурные риски

- **Лишняя блокировка `FOR UPDATE` в корзине:** `backend/src/main/java/shop/kiwi/cart/CartController.java` блокирует строку товара `SELECT ... FOR UPDATE OF v` при обычном добавлении в корзину. Так как корзина склад не резервирует, эксклюзивный лок не нужен — он лишь создаёт очередь при одновременном клике покупателей на популярный товар.
- **Роли персонала и память бота:** В `backend/src/main/java/shop/kiwi/telegram/AdminCatalogService.java` `isAdmin()` проверяет только `active = true`, не различая `OWNER` и `SELLER`. В `backend/src/main/java/shop/kiwi/telegram/AdminBotService.java` стек навигации `history` хранится в `ConcurrentHashMap` без лимита размера и теряется при рестарте.
- **Локальный скрипт запуска:** `backend/run-local.sh` выполняет `source deploy/.env` (исполнение произвольного bash-кода при неэкранированных спецсимволах в пароле) и запускает `mvn spring-boot:run` — на сервере так запускать нельзя, только собранный `.jar`.

---

## 2. Что нужно доработать (функционал до запуска продаж)

1. **Оформление заявки (главный блокер продаж)**
   - Таблицы `orders`, `order_items`, `order_events`, `notification_outbox` в БД готовы, но пакеты `orders` и `notifications` пустые.
   - Реализовать `POST /api/v1/orders` (с `Idempotency-Key`, блокировкой вариантов в порядке `id ASC`, вызовом `InventoryService.reserve`, записью в `notification_outbox` и очисткой корзины), экран «Мои заявки» в корзине и рабочий сценарий кнопки «Заказать» в `frontend/src/pages/ProductView.tsx`.

2. **Жизненный цикл резерва и обработка заявок в боте**
   - Добавить в `backend/src/main/java/shop/kiwi/inventory/InventoryService.java` операции `release` (отмена / просрочка 30 мин) и `complete` (списание `on_hand` и `reserved`).
   - Добавить `@Scheduled`-воркер освобождения просроченных заявок (`NEW` с `expires_at < now()`) и воркер отправки очереди `notification_outbox`.
   - В `AdminBotService.java` превратить текстовый список `orders` в карточки с кнопками «Подтвердить», «Продлить +30 мин», «Завершить продажу», «Отменить» и ссылкой/пересылкой контакта покупателя.

3. **Выбор варианта (цвета) в интерфейсе**
   - Сейчас фронтенд везде берёт только `p.variants[0]` (`ProductCard.tsx`, `ProductView.tsx`, `StorePage.tsx`). Если первый цвет продан (остаток 0) или имеет другую цену, карточка покажет «Нет в наличии» или неверную цену, хотя второй цвет активен.
   - Добавить переключатель цветов в карточку и согласовать цвет варианта с фильтром `attr.color`.

4. **Серверное Избранное и корректная синхронизация корзины**
   - Реализовать `GET/PUT/DELETE /api/v1/favorites/{productId}` (таблица `favorites` уже есть).
   - В `frontend/src/features/cart/useCart.ts` при появлении Telegram-сессии сливать гостевую корзину с серверной (или очищать `localStorage` при смене `userId`), чтобы товары одного аккаунта не утекали в другой на одном устройстве.

5. **Атрибуты «Аксессуаров» и удаление файлов из S3**
   - В миграции `V5__category_attributes.sql` пусто для категории `Аксессуары` — добавить справочник (тип изделия, материал, цвет).
   - В `AdminCatalogService.removePhoto()` при удалении фото из БД удалять также 3 файла (`large`, `card`, `thumb`) из S3, чтобы не копить мусор.

---

## 3. Где проект нуждается в адаптации

- **Кадрирование фото без правок кода:** В `frontend/src/entities/product/image-framing.ts` зашиты UUID двух локальных фото сумки Hermes (`50% 90%` и `50% 73%`). Для продакшена добавить колонку `focus_y SMALLINT DEFAULT 50` в `product_images` и 3 кнопки в боте под загруженным фото («Фокус: Верх / Центр / Низ»), чтобы продавец сам выравнивал товар в квадрате.
- **Системная кнопка «Назад» в Telegram (`BackButton`):** Сейчас `Telegram.WebApp.BackButton` подключён только в полноэкранной галерее (`Gallery.tsx`). Если открыт `ProductSheet`, фильтр или сортировка, нажатие системного «Назад» на Android закроет весь Mini App. Привязать `BackButton` к стеку модальных окон (`FullGallery -> QuickSheet -> ProductSheet -> Filter/Sort`).
- **Рефакторинг CSS и SVG:** В `frontend/src/shared/styles/base.css` и `frontend/src/features/gallery/gallery.css` одни и те же селекторы (`.bottom-nav`, `.gallery-frame`, `.favorite`) переопределяются по 4–5 раз подряд. Свести их в чистые правила, а `dangerouslySetInnerHTML` для демо-иконок заменить обычным React-компонентом.
- **Продакшен-окружение:** В `deploy/compose.yml` описаны только локальные `postgres` и `rustfs`. Нужны multi-stage `Dockerfile` для бэкенда, сборка статики фронтенда, обратный прокси (Nginx или Caddy с авто-HTTPS), переключение бота с `polling` на `webhook` и скрипт бэкапа `pg_dump` в S3.

---

## 4. Оптимизация скорости работы и прогрузки на VPS (2 vCPU, 4–6 ГБ ОЗУ, 40–50 ГБ SSD + S3)

### 4.1. Убрать N+1 в SQL (501 запрос -> 2 запроса)

- **Проблема:** В `CatalogController.java` `list()` получает список `id`, и для каждого товара вызывает `catalog.findById()` (`CatalogRepository.java`), который делает 5 отдельных SQL-запросов (`products`, `product_variants`, `card_key`, все `product_images`, плюс `attribute_definitions` в `AttributeService.java`). **Страница из 100 товаров генерирует 501 SQL-запрос.** `CategoryController.java` делает ещё ~13 запросов при каждом открытии.
- **Решение:**
  1. Грузить страницу каталога **одним запросом** (или 2 батч-запросами `WHERE product_id = ANY(?)`), причём для списка каталога не тянуть весь массив `images` галереи — только обложку `card_key`.
  2. Закэшировать `AttributeService.definitions()` и ответ `/api/v1/categories` в памяти JVM (`Caffeine` / `@Cacheable`) и сбрасывать кэш только при правке товара в боте.
  3. В `CatalogController` не добавлять `p.name ILIKE '%%'`, когда строка поиска пустая, и добавить в миграцию V6 индексы:
     ```sql
     CREATE EXTENSION IF NOT EXISTS pg_trgm;
     CREATE INDEX products_name_trgm_idx ON products USING GIN (name gin_trgm_ops) WHERE status = 'PUBLISHED';
     CREATE INDEX products_attrs_gin_idx ON products USING GIN (attributes jsonb_path_ops) WHERE status = 'PUBLISHED';
     ```

### 4.2. Раздача фото напрямую из S3 / Nginx + переход на WebP

- **Проблема:** Картинки идут по цепочке `Браузер -> Spring Boot -> SQL count(*) -> S3 -> byte[] в JVM -> Браузер` в формате JPEG.
- **Решение:**
  1. **Выключить Spring Boot из раздачи картинок.** Ключи фото содержат случайный `UUID v4` (`products/12/<uuid>-card.webp`). Настроить `S3_PUBLIC_BASE_URL` напрямую на публичный HTTPS-домен S3 или проксировать путь `/media/` через **Nginx с `proxy_cache` на 5–8 ГБ локального SSD** — горячие фото будут отдаваться с локального NVMe за 1–2 мс без нагрузки на JVM и без исходящего трафика S3.
  2. **Конвертировать в WebP вместо JPEG** (например, через `com.sksamuel.scrimage:scrimage-webp` в `AdminPhotoService`): карточка `480×480` уменьшится с ~50 КБ до **~15–20 КБ** (загрузка первого экрана в мобильной сети ускорится в 2.5–3 раза).
  3. Использовать уже сохраняемый `96px` (`thumbnail_key`) как мгновенный размытый плейсхолдер (LQIP) до догрузки `card`/`large`.

### 4.3. Убрать двойную выгрузку всего магазина во фронтенде

- **Проблема:** При старте `App.tsx` вызывает `getProducts()` (`catalog.ts`), который в цикле выкачивает **все страницы магазина до конца**, держа пользователя на экране загрузки `kiwi.`. Сразу после рендера `StorePage.tsx` запускает `useEffect` и **второй раз** скачивает весь каталог. При вводе слова в поиск запускается новый цикл на **каждую нажатую букву** без задержки.
- **Решение:**
  1. Убрать блокирующий `loading-screen`: сразу рендерить шапку, баннер и 4–6 skeleton-плиток, запрашивая **только первую страницу `limit=20`**, а следующие подгружать через `IntersectionObserver` при прокрутке вниз.
  2. Добавить `debounce` **250–300 мс** на поле поиска и слайдер цены.
  3. Первым 4 карточкам в сетке задавать `loading="eager" fetchPriority="high"`, остальным оставить `loading="lazy"`.
  4. **Локальные шрифты `.woff2`:** В `frontend/index.html` убрать внешние запросы к `fonts.googleapis.com` / `fonts.gstatic.com` и положить 2 кириллических variable-файла `Montserrat.woff2` и `Manrope.woff2` (~40 КБ суммарно) в `frontend/public/fonts/` с `<link rel="preload">`.
  5. Включить в Nginx сжатие **Brotli / Gzip** и `Cache-Control: public, max-age=31536000, immutable` для `assets/*` из `frontend/dist`.

### 4.4. Облегчение Spring Boot под 2 ядра

1. **Удалить Hibernate (`spring-boot-starter-data-jpa`):** Весь проект написан на `JdbcTemplate`, JPA-сущностей нет. Замена `spring-boot-starter-data-jpa` на `spring-boot-starter-jdbc` в `backend/pom.xml` сэкономит **~120–150 МБ ОЗУ** и ускорит старт приложения вдвое.
2. **Включить Virtual Threads Java 21** в `backend/src/main/resources/application.yml`:
   ```yaml
   spring:
     threads:
       virtual:
         enabled: true
     datasource:
       hikari:
         maximum-pool-size: 10
         minimum-idle: 2
   ```

### 4.5. Распределение ресурсов VPS (2 vCPU / 4–6 ГБ ОЗУ / 40–50 ГБ SSD + внешнее S3)

При использовании внешнего S3-хранилища локальный контейнер `rustfs` на боевом сервере **не запускается** — фотографии не занимают 40–50 ГБ диска, а на S3 дополнительно настраивается ежедневный cron-бэкап `pg_dump | gzip`.

| Компонент | Лимит ОЗУ (VPS 4 ГБ / 6 ГБ) | Настройки и роль |
|---|---|---|
| **Linux + Swap** | ~500 МБ (+ 2 ГБ swap-файл) | `vm.swappiness=10`, ротация Docker-логов (`max-size: 20m`, `max-file: 3`) |
| **Nginx / Caddy** | 128–200 МБ | TLS (HTTP/2 + HTTP/3), отдача `frontend/dist`, rate-limit, `proxy_cache` для фото S3 на 5–8 ГБ диска |
| **Backend (JRE 21)** | Контейнер `1.2G` / `1.6G` | `eclipse-temurin:21-jre-alpine`, запуск `.jar` с `-Xms512m -Xmx900m -XX:+UseG1GC -XX:MaxGCPauseMillis=100` |
| **PostgreSQL 17** | Контейнер `1.5G` / `2.5G` | `shared_buffers=512MB` (или `1GB` на 6 ГБ), `effective_cache_size=1536MB` (`3GB`), `work_mem=8MB`, `random_page_cost=1.1`, порт `127.0.0.1:5432` |
| **Диск (40–50 ГБ)** | ~15–18 ГБ занято, >25 ГБ свободно | ~4 ГБ ОС, ~3 ГБ Docker-образы и логи, ~1–3 ГБ БД PostgreSQL, ~5–8 ГБ дисковый кэш картинок Nginx |
