package shop.kiwi.telegram;

import static shop.kiwi.telegram.TelegramBotClient.button;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class AdminBotService {
  private static final List<String> COLORS =
      List.of("Черный", "Синий", "Коричневый", "Хаки", "Красный", "Серебристый", "Золотой");
  private final shop.kiwi.orders.OrderService orderService;
  private final TelegramBotClient bot;
  private final AdminCatalogService catalog;
  private final BotDraftStore drafts;
  private final JdbcTemplate db;
  private final AdminPhotoService photos;
  private final AttributeBotService attributeBot;
  private final shop.kiwi.catalog.AttributeService attributes;
  private final Map<Long, Deque<String>> history = new ConcurrentHashMap<>();
  private final Map<Long, String> current = new ConcurrentHashMap<>();
  // Savepoint around each admin action: a failed SQL statement (duplicate SKU, expired order, stock
  // below reserve)
  // otherwise aborts the whole PostgreSQL transaction of the update, the error reply cannot be
  // queued,
  // and the update is retried five times and dropped without any answer to the admin.
  private final org.springframework.transaction.support.TransactionTemplate savepoint;

  public AdminBotService(
      TelegramBotClient bot,
      AdminCatalogService catalog,
      BotDraftStore drafts,
      JdbcTemplate db,
      AdminPhotoService photos,
      AttributeBotService attributeBot,
      shop.kiwi.catalog.AttributeService attributes,
      shop.kiwi.orders.OrderService orderService,
      org.springframework.transaction.PlatformTransactionManager manager) {
    this.orderService = orderService;
    this.attributeBot = attributeBot;
    this.attributes = attributes;
    this.bot = bot;
    this.catalog = catalog;
    this.drafts = drafts;
    this.db = db;
    this.photos = photos;
    this.savepoint = new org.springframework.transaction.support.TransactionTemplate(manager);
    this.savepoint.setPropagationBehavior(
        org.springframework.transaction.TransactionDefinition.PROPAGATION_NESTED);
  }

  public void menu(long chat) {
    history.remove(chat);
    current.put(chat, "menu");
    bot.sendMessage(
        chat,
        "Kiwi · Управление магазином",
        List.of(
            List.of(button("➕ Добавить товар", "new"), button("📦 Товары", "list:0")),
            List.of(button("📋 Заявки", "orders"), button("📊 Остатки", "stock"))));
  }

  public void callback(long admin, long chat, String data) {
    if (data.equals("back")
        && drafts.get(admin) != null
        && drafts.get(admin).step().equals("ATTRIBUTES")) {
      try {
        savepoint.executeWithoutResult(tx -> attributeBot.callback(admin, chat, "ac:screen"));
      } catch (RuntimeException ex) {
        bot.sendMessage(
            chat,
            "Действие не выполнено. Проверьте данные и повторите.",
            List.of(List.of(button("Меню", "menu"))));
      }
      return;
    }
    if (data.equals("back")) {
      Deque<String> stack = history.computeIfAbsent(admin, k -> new ArrayDeque<>());
      data = stack.isEmpty() ? "menu" : stack.pop();
    } else if (!data.equals("menu")) {
      String previous = current.getOrDefault(admin, "menu");
      if (!previous.equals(data)) {
        Deque<String> stack = history.computeIfAbsent(admin, k -> new ArrayDeque<>());
        stack.push(previous);
        while (stack.size() > 30) stack.removeLast();
      }
    }
    final String action = data;
    try {
      savepoint.executeWithoutResult(tx -> handleCallback(admin, chat, action));
      current.put(admin, action);
    } catch (RuntimeException ex) {
      bot.sendMessage(
          chat,
          "Действие не выполнено. Проверьте данные и повторите.",
          List.of(List.of(button("Меню", "menu"))));
    }
  }

  private void handleCallback(long admin, long chat, String data) {
    if (data.startsWith("ac:")) {
      attributeBot.callback(admin, chat, data);
      return;
    }
    String[] parts = data.split(":");
    switch (parts[0]) {
      case "menu" -> {
        drafts.clear(admin);
        menu(chat);
      }
      case "new" -> {
        drafts.clear(admin);
        categoryButtons(chat, "newcat");
      }
      case "newcat" -> attributeBot.start(admin, chat, Long.parseLong(parts[1]), null);
      case "list" -> list(chat, Integer.parseInt(parts[1]));
      case "p" -> product(chat, Long.parseLong(parts[1]));
      case "full" -> full(chat, Long.parseLong(parts[1]));
      case "edit" -> edit(chat, Long.parseLong(parts[1]));
      case "field" -> {
        ObjectNode draft = drafts.empty();
        draft.put("productId", Long.parseLong(parts[1]));
        draft.put("field", parts[2]);
        if (parts[2].equals("description")) {
          menu(chat);
          return;
        }
        drafts.set(admin, "EDIT_TEXT", draft);
        prompt(chat, "Введите новое значение поля «" + fieldName(parts[2]) + "».");
      }
      case "category" -> categoryButtons(chat, "setcat:" + parts[1]);
      case "setcat" -> {
        bot.sendMessage(
            chat,
            "Смена категории удалит несовместимые характеристики. Продолжить?",
            List.of(
                List.of(
                    button("Подтвердить", "confirmcat:" + parts[1] + ":" + parts[2]),
                    button("Отмена", "p:" + parts[1]))));
      }
      case "confirmcat" -> {
        attributeBot.changeCategory(Long.parseLong(parts[1]), Long.parseLong(parts[2]));
        product(chat, Long.parseLong(parts[1]));
      }
      case "variant" -> variant(chat, Long.parseLong(parts[1]));
      case "vf" -> {
        ObjectNode draft = drafts.empty();
        draft.put("variantId", Long.parseLong(parts[1]));
        draft.put("field", parts[2]);
        if (parts[2].equals("description")) {
          menu(chat);
          return;
        }
        drafts.set(admin, "EDIT_VARIANT", draft);
        prompt(chat, "Введите новое значение. Для цены укажите рубли, для остатка — штуки.");
      }
      case "attrs" -> {
        long id = Long.parseLong(parts[1]);
        Long category =
            db.queryForObject("SELECT category_id FROM products WHERE id=?", Long.class, id);
        attributeBot.start(admin, chat, category, id);
      }
      case "addv" -> {
        ObjectNode draft = drafts.empty();
        draft.put("productId", Long.parseLong(parts[1]));
        drafts.set(admin, "ADD_VARIANT_COLOR", draft);
        colorButtons(chat);
      }
      case "color" -> {
        BotDraftStore.Draft draft = drafts.get(admin);
        if (draft == null
            || !(draft.step().equals("ADD_VARIANT_COLOR") || draft.step().equals("NEW_COLOR")))
          throw new IllegalArgumentException();
        if (parts[1].equals("custom")) {
          drafts.set(admin, draft.step().equals("NEW_COLOR") ? "NEW_COLOR_TEXT" : "ADD_VARIANT_COLOR_TEXT",
              draft.data());
          prompt(chat, "Введите название цвета.");
          return;
        }
        draft.data().put("color", COLORS.get(Integer.parseInt(parts[1])));
        boolean creating = draft.step().equals("NEW_COLOR");
        drafts.set(admin, creating ? "NEW_SKU" : "ADD_VARIANT_MATERIAL", draft.data());
        prompt(chat, creating ? "Введите артикул." : "Введите материал нового варианта (или - если нет).");
      }
      case "images" -> images(chat, Long.parseLong(parts[1]));
      case "addphoto" -> {
        ObjectNode draft = drafts.empty();
        draft.put("productId", Long.parseLong(parts[1]));
        drafts.set(admin, "ADD_PHOTO", draft);
        prompt(chat, "Отправьте фотографию как фото Telegram. Можно отправить несколько по одной.");
      }
      case "showphoto" -> {
        long imageId = Long.parseLong(parts[1]);
        AdminCatalogService.Product p = catalog.get(Long.parseLong(parts[2]));
        p.images().stream()
            .filter(i -> i.id() == imageId)
            .findFirst()
            .ifPresent(i -> bot.sendPhoto(chat, i.fileId(), p.name()));
      }
      case "focus" -> {
        catalog.setFocus(
            Long.parseLong(parts[1]), Long.parseLong(parts[2]), Integer.parseInt(parts[3]));
        images(chat, Long.parseLong(parts[2]));
      }
      case "delphoto" -> {
        catalog.removePhoto(Long.parseLong(parts[1]), Long.parseLong(parts[2]));
        images(chat, Long.parseLong(parts[2]));
      }
      case "publish" -> {
        long id = Long.parseLong(parts[1]);
        AdminCatalogService.Product p = catalog.get(id);
        if (p.images().isEmpty()) {
          bot.sendMessage(
              chat,
              "Добавьте хотя бы одно фото перед публикацией.",
              List.of(List.of(button("Фото", "images:" + id))));
          return;
        }
        catalog.setStatus(id, "PUBLISHED");
        product(chat, id);
      }
      case "archive" -> {
        long id = Long.parseLong(parts[1]);
        bot.sendMessage(
            chat,
            "Скрыть товар из каталога? История заявок сохранится.",
            List.of(
                List.of(button("Да, скрыть", "confirmarchive:" + id), button("Назад", "p:" + id))));
      }
      case "confirmarchive" -> {
        long id = Long.parseLong(parts[1]);
        catalog.setStatus(id, "ARCHIVED");
        product(chat, id);
      }
      case "orders" -> orders(chat);
      case "order" -> order(chat, java.util.UUID.fromString(parts[1]));
      case "oa" -> {
        var id = java.util.UUID.fromString(parts[2]);
        orderService.transition(id, parts[1], admin);
        order(chat, id);
      }
      case "stock" -> stock(chat);
      default -> menu(chat);
    }
  }

  public void message(long admin, long chat, JsonNode message) {
    BotDraftStore.Draft draft = drafts.get(admin);
    if (draft == null) return;
    if (draft.step().equals("NEW_DESCRIPTION")
        || draft.data().path("field").asText().equals("description")) {
      drafts.clear(admin);
      menu(chat);
      return;
    }
    if (draft.step().equals("ADD_PHOTO")) {
      JsonNode photosNode = message.path("photo");
      if (!photosNode.isArray() || photosNode.isEmpty()) {
        prompt(chat, "Отправьте именно фото, не текст или файл.");
        return;
      }
      String fileId = photosNode.get(photosNode.size() - 1).path("file_id").asText("");
      try {
        savepoint.executeWithoutResult(
            tx -> photos.addPhoto(draft.data().path("productId").asLong(), fileId));
      } catch (RuntimeException ex) {
        bot.sendMessage(
            chat,
            "Фото не сохранено в хранилище. Проверьте настройки S3.",
            List.of(List.of(button("Меню", "menu"))));
        return;
      }
      bot.sendMessage(
          chat,
          "Фото сохранено. Отправьте ещё одно или откройте товар.",
          List.of(
              List.of(
                  button("Товар", "p:" + draft.data().path("productId").asLong()),
                  button("Готово", "menu"))));
      return;
    }
    String text = message.path("text").asText("").trim();
    if (text.isBlank() || text.length() > 2000) {
      prompt(chat, "Введите текст до 2000 символов.");
      return;
    }
    try {
      if (draft.step().equals("ATTRIBUTES") && draft.data().path("awaitingItemType").asBoolean()) {
        savepoint.executeWithoutResult(tx -> attributeBot.accessoryTypeText(admin, chat, text));
        return;
      }
      savepoint.executeWithoutResult(tx -> handleText(admin, chat, draft, text));
    } catch (RuntimeException ex) {
      prompt(chat, "Значение не принято. Проверьте формат и повторите.");
    }
  }

  private void handleText(long admin, long chat, BotDraftStore.Draft draft, String text) {
    ObjectNode data = draft.data();
    switch (draft.step()) {
      case "NEW_NAME" -> {
        data.put("name", text);
        String selectedColor = data.path("attributes").path("color").asText("");
        var color = attributes.definitions(data.path("categoryId").asLong()).stream()
            .filter(definition -> definition.id().equals("color"))
            .flatMap(definition -> definition.options().stream())
            .filter(option -> option.id().equals(selectedColor))
            .map(shop.kiwi.catalog.AttributeService.Option::name)
            .findFirst();
        if (color.isPresent()) {
          data.put("color", color.get());
          drafts.set(admin, "NEW_SKU", data);
          prompt(chat, "Введите артикул.");
        } else {
          drafts.set(admin, "NEW_COLOR", data);
          colorButtons(chat);
        }
      }
      case "NEW_COLOR" -> {
        data.put("color", text);
        drafts.set(admin, "NEW_SKU", data);
        prompt(chat, "Введите артикул.");
      }
      case "NEW_SKU" -> {
        data.put("sku", text);
        drafts.set(admin, "NEW_PRICE", data);
        prompt(chat, "Введите цену в рублях, например 2490.");
      }
      case "NEW_PRICE" -> {
        data.put("price", price(text));
        drafts.set(admin, "NEW_STOCK", data);
        prompt(chat, "Введите количество на складе.");
      }
      case "NEW_STOCK" -> {
        int stock = stockValue(text);
        long id =
            catalog.create(
                data.path("categoryId").asLong(),
                data.path("name").asText(),
                "",
                data.path("sku").asText(),
                data.path("color").asText(),
                data.path("price").asLong(),
                stock);
        db.update(
            "UPDATE products SET attributes=?::jsonb WHERE id=?",
            data.path("attributes").toString(),
            id);
        db.update("UPDATE product_variants SET material=?,style=? WHERE product_id=?",
            attributeLabel(data, "material"), attributeLabel(data, "style"), id);
        drafts.clear(admin);
        bot.sendMessage(
            chat,
            "Черновик создан. Добавьте фото и опубликуйте товар.",
            List.of(List.of(button("Фото", "addphoto:" + id), button("Товар", "p:" + id))));
      }
      case "EDIT_TEXT" -> {
        long id = data.path("productId").asLong();
        catalog.updateText(id, data.path("field").asText(), text);
        drafts.clear(admin);
        product(chat, id);
      }
      case "EDIT_VARIANT" -> {
        long id = data.path("variantId").asLong();
        String field = data.path("field").asText();
        String value =
            field.equals("price")
                ? Long.toString(price(text))
                : field.equals("stock") ? Integer.toString(stockValue(text)) : text;
        catalog.updateVariant(id, field, value, admin);
        drafts.clear(admin);
        variant(chat, id);
      }
      case "ADD_VARIANT_SKU" -> {
        data.put("sku", text);
        drafts.set(admin, "ADD_VARIANT_PRICE", data);
        prompt(chat, "Введите цену в рублях.");
      }
      case "NEW_COLOR_TEXT" -> {
        if (text.length() > 100) throw new IllegalArgumentException();
        data.put("color", text);
        drafts.set(admin, "NEW_SKU", data);
        prompt(chat, "Введите артикул.");
      }
      case "ADD_VARIANT_COLOR_TEXT" -> {
        if (text.length() > 100) throw new IllegalArgumentException();
        data.put("color", text);
        drafts.set(admin, "ADD_VARIANT_MATERIAL", data);
        prompt(chat, "Введите материал нового варианта (или - если нет).");
      }
      case "ADD_VARIANT_MATERIAL" -> {
        if (text.length() > 100) throw new IllegalArgumentException();
        data.put("material", text.equals("-") ? "" : text);
        drafts.set(admin, "ADD_VARIANT_STYLE", data);
        prompt(chat, "Введите стиль нового варианта (или - если нет).");
      }
      case "ADD_VARIANT_STYLE" -> {
        if (text.length() > 100) throw new IllegalArgumentException();
        data.put("style", text.equals("-") ? "" : text);
        drafts.set(admin, "ADD_VARIANT_SKU", data);
        prompt(chat, "Введите артикул нового варианта.");
      }
      case "ADD_VARIANT_PRICE" -> {
        data.put("price", price(text));
        drafts.set(admin, "ADD_VARIANT_STOCK", data);
        prompt(chat, "Введите количество на складе.");
      }
      case "ADD_VARIANT_STOCK" -> {
        long category = db.queryForObject("SELECT category_id FROM products WHERE id=?",
            Long.class, data.path("productId").asLong());
        attributes.ensureOption(category, "color", data.path("color").asText());
        attributes.ensureOption(category, "material", data.path("material").asText(""));
        attributes.ensureOption(category, "style", data.path("style").asText(""));
        long id =
            catalog.addVariant(
                data.path("productId").asLong(),
                data.path("sku").asText(),
                data.path("color").asText(),
                data.path("material").asText(""),
                data.path("style").asText(""),
                data.path("price").asLong(),
                stockValue(text),
                admin);
        drafts.clear(admin);
        variant(chat, id);
      }
      default -> menu(chat);
    }
  }

  private long price(String raw) {
    String value = raw.replace(' ', ' ').replace(" ", "").replace(',', '.');
    java.math.BigDecimal amount = new java.math.BigDecimal(value);
    if (amount.signum() < 0 || amount.compareTo(new java.math.BigDecimal("100000000")) > 0)
      throw new IllegalArgumentException();
    return amount.movePointRight(2).longValueExact();
  }

  private int stockValue(String raw) {
    int n = Integer.parseInt(raw);
    if (n < 0 || n > 1000000) throw new IllegalArgumentException();
    return n;
  }

  private String attributeLabel(ObjectNode data, String field) {
    String selected = data.path("attributes").path(field).asText("");
    return attributes.definitions(data.path("categoryId").asLong()).stream()
        .filter(definition -> definition.id().equals(field))
        .flatMap(definition -> definition.options().stream())
        .filter(option -> option.id().equals(selected))
        .map(shop.kiwi.catalog.AttributeService.Option::name)
        .findFirst().orElse("");
  }

  private void prompt(long chat, String text) {
    bot.sendMessage(chat, text, List.of(List.of(button("Отмена · Меню", "menu"))));
  }

  private String fieldName(String field) {
    return switch (field) {
      case "name" -> "Название";
      case "description" -> "Описание";
      case "brand" -> "Бренд";
      default -> field;
    };
  }

  private void categoryButtons(long chat, String prefix) {
    List<List<TelegramBotClient.Button>> rows = new ArrayList<>();
    for (AdminCatalogService.Category c : catalog.categories())
      rows.add(List.of(button(c.name(), prefix + ":" + c.id())));
    rows.add(List.of(button("Назад", "menu")));
    bot.sendMessage(chat, "Выберите категорию.", rows);
  }

  private void colorButtons(long chat) {
    List<List<TelegramBotClient.Button>> rows = new ArrayList<>();
    for (int i = 0; i < COLORS.size(); i++) rows.add(List.of(button(COLORS.get(i), "color:" + i)));
    rows.add(List.of(button("Другой цвет", "color:custom")));
    bot.sendMessage(chat, "Выберите цвет.", rows);
  }

  private void list(long chat, int offset) {
    List<List<TelegramBotClient.Button>> rows = new ArrayList<>();
    for (AdminCatalogService.Product p : catalog.products(offset))
      rows.add(List.of(button(p.name() + " · " + p.status(), "p:" + p.id())));
    rows.add(List.of(button("Назад", "menu"), button("Далее", "list:" + (offset + 8))));
    bot.sendMessage(chat, "Товары", rows);
  }

  private void product(long chat, long id) {
    AdminCatalogService.Product p = catalog.get(id);
    if (p == null) {
      bot.sendMessage(chat, "Товар не найден.", List.of(List.of(button("Товары", "list:0"))));
      return;
    }
    bot.sendMessage(
        chat,
        p.name()
            + " · "
            + p.status()
            + "\n"
            + p.category()
            + "\nВариантов: "
            + p.variants().size()
            + ", фото: "
            + p.images().size(),
        List.of(
            List.of(button("Полное описание", "full:" + id), button("Редактировать", "edit:" + id)),
            List.of(button("Фото", "images:" + id), button("Атрибуты", "attrs:" + id)),
            List.of(
                button("Добавить вариант", "addv:" + id), button("Опубликовать", "publish:" + id)),
            List.of(button("Скрыть товар", "archive:" + id), button("Список", "list:0"))));
  }

  private void full(long chat, long id) {
    AdminCatalogService.Product p = catalog.get(id);
    if (p == null) return;
    StringBuilder text =
        new StringBuilder(
            p.name()
                + "\nКатегория: "
                + p.category()
                + "\nСтатус: "
                + p.status()
                + "\nБренд: "
                + (p.brand() == null ? "—" : p.brand())
                + "\nХарактеристики: "
                + attributeBot.labels(id)
                + "\n");
    for (AdminCatalogService.Variant v : p.variants())
      text.append("\n")
          .append(v.color())
          .append(v.material().isBlank() ? "" : " · " + v.material())
          .append(v.style().isBlank() ? "" : " · " + v.style())
          .append(" · ")
          .append(v.sku())
          .append(" · ")
          .append(v.price() / 100)
          .append(" ₽ · остаток ")
          .append(v.onHand())
          .append(" · резерв ")
          .append(v.reserved());
    bot.sendMessage(chat, text.toString(), List.of(List.of(button("Товар", "p:" + id))));
  }

  private void edit(long chat, long id) {
    AdminCatalogService.Product p = catalog.get(id);
    if (p == null) return;
    List<List<TelegramBotClient.Button>> rows = new ArrayList<>();
    rows.add(
        List.of(
            button("Название", "field:" + id + ":name"), button("Характеристики", "attrs:" + id)));
    rows.add(
        List.of(button("Бренд", "field:" + id + ":brand"), button("Категория", "category:" + id)));
    for (AdminCatalogService.Variant v : p.variants())
      rows.add(List.of(button(v.color()
          + (v.material().isBlank() ? "" : " · " + v.material())
          + (v.style().isBlank() ? "" : " · " + v.style())
          + " · цена / остаток", "variant:" + v.id())));
    rows.add(List.of(button("Фото", "images:" + id), button("Назад", "p:" + id)));
    bot.sendMessage(chat, "Что изменить?", rows);
  }

  private void variant(long chat, long id) {
    AdminCatalogService.Variant v =
        db.query(
            "SELECT id,sku,color,material,style,price,on_hand,reserved FROM product_variants WHERE id=?",
            rs ->
                rs.next()
                    ? new AdminCatalogService.Variant(
                        rs.getLong(1),
                        rs.getString(2),
                        rs.getString(3),
                        rs.getString(4),
                        rs.getString(5),
                        rs.getLong(6),
                        rs.getInt(7),
                        rs.getInt(8))
                    : null,
            id);
    if (v == null) return;
    Long productId =
        db.queryForObject("SELECT product_id FROM product_variants WHERE id=?", Long.class, id);
    bot.sendMessage(
        chat,
        v.color()
            + (v.material().isBlank() ? "" : " · " + v.material())
            + (v.style().isBlank() ? "" : " · " + v.style())
            + " · "
            + v.sku()
            + "\nЦена: "
            + v.price() / 100
            + " ₽\nНа складе: "
            + v.onHand()
            + "\nРезерв: "
            + v.reserved(),
        List.of(
            List.of(
                button("Цена", "vf:" + id + ":price"), button("Остаток", "vf:" + id + ":stock")),
            List.of(button("Артикул", "vf:" + id + ":sku"), button("Цвет", "vf:" + id + ":color")),
            List.of(button("Материал", "vf:" + id + ":material"),
                button("Стиль", "vf:" + id + ":style")),
            List.of(button("Назад", "p:" + productId))));
  }

  private void images(long chat, long id) {
    AdminCatalogService.Product p = catalog.get(id);
    if (p == null) return;
    List<List<TelegramBotClient.Button>> rows = new ArrayList<>();
    for (int n = 0; n < p.images().size(); n++) {
      AdminCatalogService.Image i = p.images().get(n);
      rows.add(
          List.of(
              button("Фото " + (n + 1), "showphoto:" + i.id() + ":" + id),
              button("Удалить фото " + (n + 1), "delphoto:" + i.id() + ":" + id)));
      rows.add(
          List.of(
              button("Фокус: Верх", "focus:" + i.id() + ":" + id + ":0"),
              button("Центр", "focus:" + i.id() + ":" + id + ":50"),
              button("Низ", "focus:" + i.id() + ":" + id + ":100")));
    }
    rows.add(List.of(button("Добавить / заменить", "addphoto:" + id), button("Товар", "p:" + id)));
    bot.sendMessage(
        chat, "Фотографии товара. Для замены добавьте новое фото, затем удалите старое.", rows);
  }

  private void orders(long chat) {
    List<List<TelegramBotClient.Button>> rows = new ArrayList<>();
    db.query(
        "SELECT id,number,status,total FROM orders ORDER BY created_at DESC LIMIT 20",
        (org.springframework.jdbc.core.RowCallbackHandler)
            rs ->
                rows.add(
                    List.of(
                        button(
                            "K-"
                                + rs.getLong("number")
                                + " · "
                                + rs.getString("status")
                                + " · "
                                + rs.getLong("total") / 100
                                + " ₽",
                            "order:" + rs.getObject("id")))));
    rows.add(List.of(button("Меню", "menu")));
    bot.sendMessage(chat, rows.size() == 1 ? "Заявок пока нет." : "Выберите заявку.", rows);
  }

  private void order(long chat, java.util.UUID id) {
    var row =
        db.queryForMap(
            "SELECT o.*,u.telegram_id,u.username,u.first_name FROM orders o LEFT JOIN users u ON"
                + " u.id=o.user_id WHERE o.id=?",
            id);
    StringBuilder text =
        new StringBuilder(
            ("QUICK".equals(row.get("kind")) ? "СРОЧНЫЙ ЗАКАЗ\n" : "Новый заказ\n")
                + "K-"
                + row.get("number")
                + " · "
                + row.get("status")
                + "\nПокупатель: "
                + (row.get("user_id") == null ? row.get("guest_name") : row.get("first_name")));
    if (row.get("user_id") == null) {
      text.append("\nТелефон: ").append(
          row.get("guest_phone") == null ? "контакт удалён" : row.get("guest_phone"));
    } else {
      text.append("\nTelegram ID: ").append(row.get("telegram_id"));
      String username = (String) row.get("username");
      if (username != null && username.matches("[A-Za-z0-9_]{5,32}"))
        text.append("\nКонтакт: https://t.me/").append(username);
      else text.append("\nПокупатель без username. Прямая связь по ID зависит от настроек Telegram.");
      if (row.get("guest_phone") != null)
        text.append("\nТелефон: ").append(row.get("guest_phone"));
    }
    for (var item :
        db.queryForList("SELECT * FROM order_items WHERE order_id=? ORDER BY variant_id", id))
      text.append("\n")
          .append(item.get("name"))
          .append(" · ")
          .append(item.get("color"))
          .append(((String) item.get("material")).isBlank() ? "" : " · " + item.get("material"))
          .append(((String) item.get("style")).isBlank() ? "" : " · " + item.get("style"))
          .append(" · ")
          .append(item.get("quantity"))
          .append(" шт.");
    text.append("\nИтого: ").append(((Number) row.get("total")).longValue() / 100)
        .append(" ₽");
    if (row.get("delivery") != null) {
      String delivery = switch ((String) row.get("delivery")) {
        case "CITY" -> "По городу";
        case "OZON" -> "OZON";
        default -> "WB";
      };
      text.append("\nДоставка: ").append(delivery);
      if (row.get("delivery_details") != null)
        text.append("\nАдрес / пункт: ").append(row.get("delivery_details"));
    }
    List<List<TelegramBotClient.Button>> rows = new ArrayList<>();
    String status = (String) row.get("status");
    if (status.equals("NEW")) {
      rows.add(
          List.of(
              button("Подтвердить", "oa:confirm:" + id),
              button("Продлить +30 мин", "oa:extend:" + id)));
    }
    if (status.equals("NEW") || status.equals("CONFIRMED"))
      rows.add(
          List.of(
              button("Завершить продажу", "oa:complete:" + id),
              button("Отменить", "oa:cancel:" + id)));
    rows.add(List.of(button("Заявки", "orders"), button("Главное меню", "menu")));
    bot.sendMessage(chat, text.toString(), rows);
  }

  private void stock(long chat) {
    List<String> rows =
        db.query(
            "SELECT p.name,v.color,v.on_hand,v.reserved FROM product_variants v JOIN products p ON"
                + " p.id=v.product_id ORDER BY p.id DESC LIMIT 30",
            (rs, n) ->
                rs.getString(1)
                    + " · "
                    + rs.getString(2)
                    + " · доступно "
                    + (rs.getInt(3) - rs.getInt(4))
                    + " / "
                    + rs.getInt(3));
    bot.sendMessage(
        chat,
        rows.isEmpty() ? "Товаров пока нет." : String.join("\n", rows),
        List.of(List.of(button("Меню", "menu"))));
  }
}
