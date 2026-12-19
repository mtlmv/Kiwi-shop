package shop.kiwi.telegram;

import static shop.kiwi.telegram.TelegramBotClient.button;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import shop.kiwi.catalog.AttributeService;

@Service
public class AttributeBotService {
  private final AttributeService attributes;
  private final BotDraftStore drafts;
  private final JdbcTemplate db;
  private final TelegramBotClient bot;
  private final ObjectMapper json;

  public AttributeBotService(
      AttributeService attributes,
      BotDraftStore drafts,
      JdbcTemplate db,
      TelegramBotClient bot,
      ObjectMapper json) {
    this.attributes = attributes;
    this.drafts = drafts;
    this.db = db;
    this.bot = bot;
    this.json = json;
  }

  public void changeCategory(long product, long target) {
    long old =
        db.queryForObject("SELECT category_id FROM products WHERE id=?", Long.class, product);
    try {
      Map<String, String> values =
          json.readValue(
              db.queryForObject(
                  "SELECT attributes::text FROM products WHERE id=?", String.class, product),
              new com.fasterxml.jackson.core.type.TypeReference<Map<String, String>>() {});
      Map<String, String> labels = attributes.labels(old, values), next = new LinkedHashMap<>();
      for (var d : attributes.definitions(target))
        for (var o : d.options())
          if (o.name().equals(labels.get(d.name()))) next.put(d.id(), o.id());
      db.update(
          "UPDATE products SET category_id=?,attributes=?::jsonb,updated_at=now() WHERE id=?",
          target,
          json.writeValueAsString(next),
          product);
    } catch (Exception ex) {
      throw new IllegalStateException("Category change failed");
    }
  }

  public String labels(long product) {
    Long category =
        db.queryForObject("SELECT category_id FROM products WHERE id=?", Long.class, product);
    try {
      return attributes
          .labels(
              category,
              json.readValue(
                  db.queryForObject(
                      "SELECT attributes::text FROM products WHERE id=?", String.class, product),
                  new com.fasterxml.jackson.core.type.TypeReference<Map<String, String>>() {}))
          .toString();
    } catch (Exception ex) {
      throw new IllegalStateException("Invalid attributes");
    }
  }

  public void start(long admin, long chat, long category, Long product) {
    ObjectNode data = drafts.empty();
    data.put("category", category);
    if (product != null) {
      data.put("product", product);
      String raw =
          db.queryForObject(
              "SELECT attributes::text FROM products WHERE id=?", String.class, product);
      try {
        data.set("values", json.readTree(raw));
      } catch (Exception ex) {
        throw new IllegalStateException();
      }
    } else data.set("values", drafts.empty());
    drafts.set(admin, "ATTRIBUTES", data);
    screen(admin, chat);
  }

  public void callback(long admin, long chat, String callback) {
    String[] p = callback.split(":");
    var draft = drafts.get(admin);
    if (draft == null || !draft.step().equals("ATTRIBUTES")) {
      bot.sendMessage(
          chat,
          "Сначала откройте характеристики товара.",
          List.of(List.of(button("Главное меню", "menu"))));
      return;
    }
    ObjectNode data = draft.data();
    long category = data.path("category").asLong();
    var defs = attributes.definitions(category);
    switch (p[1]) {
      case "field" -> {
        var d = defs.stream().filter(v -> v.id().equals(p[2])).findFirst().orElseThrow();
        List<List<TelegramBotClient.Button>> rows = new ArrayList<>();
        for (var o : d.options())
          rows.add(List.of(button(o.name(), "ac:set:" + d.id() + ":" + o.id())));
        if (d.id().equals("item_type"))
          rows.add(List.of(button("Указать новый вид", "ac:custom:item_type")));
        rows.add(List.of(button("Очистить", "ac:clear:" + d.id()), button("Назад", "ac:screen")));
        bot.sendMessage(chat, d.name(), rows);
      }
      case "custom" -> {
        if (!p[2].equals("item_type") || defs.stream().noneMatch(d -> d.id().equals("item_type")))
          throw new IllegalArgumentException("Unknown accessory field");
        data.put("awaitingItemType", true);
        drafts.set(admin, "ATTRIBUTES", data);
        bot.sendMessage(chat, "Введите вид аксессуара, например Кошелёк.",
            List.of(List.of(button("Назад", "ac:screen"))));
      }
      case "set" -> {
        data.remove("awaitingItemType");
        ((ObjectNode) data.path("values")).put(p[2], p[3]);
        drafts.set(admin, "ATTRIBUTES", data);
        screen(admin, chat);
      }
      case "clear" -> {
        data.remove("awaitingItemType");
        ((ObjectNode) data.path("values")).remove(p[2]);
        drafts.set(admin, "ATTRIBUTES", data);
        screen(admin, chat);
      }
      case "save" -> {
        Map<String, String> values =
            json.convertValue(
                data.path("values"),
                new com.fasterxml.jackson.core.type.TypeReference<Map<String, String>>() {});
        if (!data.has("product") && defs.stream().anyMatch(d -> d.id().equals("item_type"))
            && !values.containsKey("item_type")) {
          bot.sendMessage(chat, "Сначала укажите вид аксессуара.",
              List.of(List.of(button("Выбрать вид", "ac:field:item_type"))));
          return;
        }
        attributes.validate(category, values);
        if (data.has("product")) {
          db.update(
              "UPDATE products SET attributes=?::jsonb,updated_at=now() WHERE id=?",
              data.path("values").toString(),
              data.path("product").asLong());
          drafts.clear(admin);
          bot.sendMessage(
              chat,
              "Характеристики сохранены.",
              List.of(List.of(button("Товар", "p:" + data.path("product").asLong()))));
        } else {
          data.put("categoryId", category);
          data.set("attributes", data.path("values"));
          drafts.set(admin, "NEW_NAME", data);
          bot.sendMessage(
              chat, "Введите название товара.", List.of(List.of(button("Главное меню", "menu"))));
        }
      }
      case "cancel" -> {
        drafts.clear(admin);
        bot.sendMessage(
            chat,
            "Изменения отменены.",
            List.of(
                List.of(
                    button(
                        "Назад",
                        data.has("product") ? "p:" + data.path("product").asLong() : "new"))));
      }
      default -> screen(admin, chat);
    }
  }

  public void accessoryTypeText(long admin, long chat, String text) {
    var draft = drafts.get(admin);
    if (draft == null || !draft.step().equals("ATTRIBUTES")
        || !draft.data().path("awaitingItemType").asBoolean()) return;
    ObjectNode data = draft.data();
    String id = attributes.accessoryType(data.path("category").asLong(), text);
    ((ObjectNode) data.path("values")).put("item_type", id);
    data.remove("awaitingItemType");
    drafts.set(admin, "ATTRIBUTES", data);
    screen(admin, chat);
  }

  private void screen(long admin, long chat) {
    var data = drafts.get(admin).data();
    List<List<TelegramBotClient.Button>> rows = new ArrayList<>();
    StringBuilder text =
        new StringBuilder("Характеристики · проверьте значения перед сохранением\n");
    for (var d : attributes.definitions(data.path("category").asLong())) {
      String value =
          d.options().stream()
              .filter(o -> o.id().equals(data.path("values").path(d.id()).asText()))
              .map(AttributeService.Option::name)
              .findFirst()
              .orElse("—");
      text.append(d.name()).append(": ").append(value).append('\n');
      rows.add(List.of(button(d.name() + ": " + value, "ac:field:" + d.id())));
    }
    rows.add(List.of(button("Сохранить", "ac:save"), button("Отмена", "ac:cancel")));
    bot.sendMessage(chat, text.toString(), rows);
  }
}
