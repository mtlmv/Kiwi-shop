package shop.kiwi.telegram;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(
    properties = {
      "kiwi.telegram.polling-enabled=false",
      "kiwi.s3.local-auto-setup=false",
      "kiwi.admin-id=0",
      "kiwi.telegram.bot-token=123:test-only",
      "kiwi.telegram.mini-app-url=https://kiwi-mhk.ru",
      "kiwi.telegram.webhook-secret=dummy-inbox-secret"
    })
@AutoConfigureMockMvc
@Transactional
@EnabledIfEnvironmentVariable(named = "KIWI_DB_TEST", matches = "true")
class TelegramInboxIntegrationTest {
  @org.springframework.test.context.bean.override.mockito.MockitoBean TelegramBotClient bot;
  @Autowired JdbcTemplate db;
  @Autowired TelegramWebhookController webhook;
  @Autowired BotDraftStore drafts;
  @Autowired ObjectMapper json;
  @Autowired MockMvc api;
  @Autowired CartReminderService cartReminders;

  ObjectNode update(long id, long admin, String text) {
    ObjectNode update = json.createObjectNode();
    update.put("update_id", id);
    var m = update.putObject("message");
    m.put("message_id", 1);
    m.putObject("chat").put("id", admin);
    m.putObject("from").put("id", admin);
    m.put("text", text);
    return update;
  }

  @Test
  void telegramStartAndLoginUseSameCart() throws Exception {
    long chat = 9876543210L;
    webhook.process(update(999123080, chat, "/start"));
    String user = json.createObjectNode().put("id", chat).put("first_name", "Имя + тест")
        .put("allows_write_to_pm", true).toString();
    long now = java.time.Instant.now().getEpochSecond();
    var utf = java.nio.charset.StandardCharsets.UTF_8;
    var mac = javax.crypto.Mac.getInstance("HmacSHA256");
    mac.init(new javax.crypto.spec.SecretKeySpec("WebAppData".getBytes(utf), "HmacSHA256"));
    byte[] key = mac.doFinal("123:test-only".getBytes(utf));
    mac.init(new javax.crypto.spec.SecretKeySpec(key, "HmacSHA256"));
    String check = "auth_date=" + now + "\nsignature=test\nuser=" + user;
    String init = "user=" + java.net.URLEncoder.encode(user, utf) + "&auth_date=" + now
        + "&signature=test&hash=" + java.util.HexFormat.of().formatHex(mac.doFinal(check.getBytes(utf)));
    String response = api.perform(post("/api/v1/auth/telegram").contentType("application/json")
        .content(json.createObjectNode().put("initData", init).toString()))
        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(utf);
    var session = json.readTree(response);
    assertTrue(java.time.Instant.parse(session.path("expiresAt").asText()).isAfter(java.time.Instant.now()));
    assertEquals(db.queryForObject("SELECT id FROM users WHERE telegram_id=?", Long.class, chat),
        session.path("userId").asLong());
    api.perform(get("/api/v1/cart").header("Authorization", "Bearer " + session.path("token").asText()))
        .andExpect(status().isOk());
  }

  @Test
  void duplicateUpdateCreatesOneProductAndCommitsDoneState() {
    long admin = 999123001, id = 999123001;
    db.update("INSERT INTO staff(telegram_id,role,active) VALUES (?,'OWNER',true)", admin);
    long category = db.queryForObject("SELECT id FROM categories WHERE slug='bags'", Long.class);
    ObjectNode draft = drafts.empty();
    draft.put("categoryId", category);
    draft.put("name", "Inbox fixture");
    draft.put("sku", "inbox-fixture-" + id);
    draft.put("color", "Черный");
    draft.put("price", 10000);
    draft.putObject("attributes").put("material", "1");
    drafts.set(admin, "NEW_STOCK", draft);
    var update = update(id, admin, "2");
    // TransactionTemplate joins this rollback-only fixture transaction. A production delivery uses
    // committed short transactions.
    webhook.process(update);
    webhook.process(update);
    assertEquals(
        1,
        db.queryForObject(
            "SELECT count(*) FROM product_variants WHERE sku=?",
            Integer.class,
            "inbox-fixture-" + id));
    assertEquals(
        "DONE",
        db.queryForObject(
            "SELECT state FROM telegram_updates WHERE update_id=?", String.class, id));
    assertNull(
        db.queryForObject(
            "SELECT payload FROM telegram_updates WHERE update_id=?", String.class, id));
    assertEquals(
        1,
        db.queryForObject(
            "SELECT attempts FROM telegram_updates WHERE update_id=?", Integer.class, id));
  }

  @Test
  void selectedCharacteristicColorIsNotAskedAgainAfterName() {
    long admin = 999123005;
    db.update("INSERT INTO staff(telegram_id,role,active) VALUES (?,'OWNER',true)", admin);
    long category = db.queryForObject("SELECT id FROM categories WHERE slug='bags'", Long.class);
    ObjectNode draft = drafts.empty();
    draft.put("categoryId", category);
    draft.putObject("attributes").put("color", "1");
    drafts.set(admin, "NEW_NAME", draft);
    webhook.process(update(999123005, admin, "Сумка"));
    assertEquals("NEW_SKU", drafts.get(admin).step());
    assertEquals("Черный", drafts.get(admin).data().path("color").asText());
  }

  @Test
  void newVariantKeepsItsOwnMaterialStylePriceAndStock() {
    long admin = 999123006;
    db.update("INSERT INTO staff(telegram_id,role,active) VALUES (?,'OWNER',true)", admin);
    long category = db.queryForObject("SELECT id FROM categories WHERE slug='bags'", Long.class);
    long product = db.queryForObject("INSERT INTO products(category_id,name,status)"
        + " VALUES (?,'Variant fixture','PUBLISHED') RETURNING id", Long.class, category);
    ObjectNode draft = drafts.empty();
    draft.put("productId", product);
    draft.put("sku", "variant-" + admin);
    draft.put("color", "Зелёный тест");
    draft.put("material", "Замша тест");
    draft.put("style", "Вечерний тест");
    draft.put("price", 12500);
    drafts.set(admin, "ADD_VARIANT_STOCK", draft);
    webhook.process(update(admin, admin, "3"));
    var row = db.queryForMap("SELECT color,material,style,price,on_hand FROM product_variants"
        + " WHERE sku=?", "variant-" + admin);
    assertEquals("Зелёный тест", row.get("color"));
    assertEquals("Замша тест", row.get("material"));
    assertEquals("Вечерний тест", row.get("style"));
    assertEquals(12500L, ((Number) row.get("price")).longValue());
    assertEquals(3, ((Number) row.get("on_hand")).intValue());
  }

  @Test
  void invalidWebhookSecretRejectsBeforeInboxInsert() throws Exception {
    api.perform(
            post("/api/v1/telegram/webhook")
                .header("X-Telegram-Bot-Api-Secret-Token", "wrong")
                .contentType("application/json")
                .content(update(999123002, 999123002, "/start").toString()))
        .andExpect(status().isForbidden());
    assertEquals(
        0,
        db.queryForObject(
            "SELECT count(*) FROM telegram_updates WHERE update_id=999123002", Integer.class));
  }

  @Test
  void startEnablesCustomerMessagesAndShowsStoreMenu() {
    long customer = 999123007;
    webhook.process(update(customer, customer, "/start"));
    assertTrue(db.queryForObject("SELECT bot_write_allowed FROM users WHERE telegram_id=?",
        Boolean.class, customer));
    verify(bot).setMiniAppMenu(customer, "https://kiwi-mhk.ru");
    verify(bot).sendCustomerWelcome(customer, "https://kiwi-mhk.ru", "", true);
  }

  @Test
  void adminStartAlsoShowsShopAndQueuesRealMenuAndPhotoPayloads() throws Exception {
    long chat = 999123077;
    db.update("INSERT INTO staff(telegram_id,role,active) VALUES (?,'OWNER',true)", chat);
    webhook.process(update(chat, chat, "/start campaign"));
    verify(bot).setMiniAppMenu(chat, "https://kiwi-mhk.ru");
    verify(bot).sendCustomerWelcome(chat, "https://kiwi-mhk.ru", "", true);

    var client = new TelegramBotClient("", db, json);
    String url = "https://kiwi-mhk.ru";
    client.beginQueuedReplies();
    try {
      client.setMiniAppMenu(0, url);
      client.sendCustomerWelcome(chat, url, "", true);
      client.sendCartReminder(chat, "Тест", url, "photo");
    } finally {
      client.endQueuedReplies();
    }
    var rows = db.queryForList("SELECT body::text FROM telegram_outgoing ORDER BY id DESC LIMIT 3", String.class);
    var menu = json.readTree(rows.get(2));
    assertFalse(menu.has("chat_id"));
    assertEquals("Каталог магазина", menu.at("/menu_button/text").asText());
    assertEquals(url, menu.at("/menu_button/web_app/url").asText());
    assertEquals(url, json.readTree(rows.get(1)).at("/reply_markup/inline_keyboard/0/0/web_app/url").asText());
    var photo = json.readTree(rows.getFirst());
    assertEquals("photo", photo.path("photo").asText());
    assertEquals(url + "?cart=1", photo.at("/reply_markup/inline_keyboard/0/0/web_app/url").asText());
    assertEquals("cart_reminders_off", photo.at("/reply_markup/inline_keyboard/1/0/callback_data").asText());
  }

  @Test
  void cartReminderIsSentOnceAndCanBeDisabled() {
    long customer = 999123008;
    webhook.process(update(customer, customer, "/start"));
    long userId = db.queryForObject("SELECT id FROM users WHERE telegram_id=?", Long.class, customer);
    long category = db.queryForObject("SELECT id FROM categories WHERE slug='bags'", Long.class);
    long product = db.queryForObject("INSERT INTO products(category_id,name,status)"
        + " VALUES (?,'Reminder bag','PUBLISHED') RETURNING id", Long.class, category);
    long variant = db.queryForObject("INSERT INTO product_variants(product_id,sku,color,price,on_hand)"
        + " VALUES (?,'reminder-test-8','Черный',300000,2) RETURNING id", Long.class, product);
    db.update("INSERT INTO product_images(product_id,storage_key,telegram_file_id)"
        + " VALUES (?,'reminder-test-photo','telegram-photo-id')", product);
    db.update("INSERT INTO carts(user_id,updated_at) VALUES (?,now()-interval '19 minutes')", userId);
    db.update("INSERT INTO cart_items(user_id,variant_id,quantity) VALUES (?,?,1)", userId, variant);
    cartReminders.sendDueReminders();
    assertNull(db.queryForObject("SELECT reminder_sent_at FROM carts WHERE user_id=?",
        java.time.OffsetDateTime.class, userId));
    db.update("UPDATE carts SET updated_at=now()-interval '20 minutes' WHERE user_id=?", userId);
    cartReminders.sendDueReminders();
    cartReminders.sendDueReminders();
    var reminderText = org.mockito.ArgumentCaptor.forClass(String.class);
    verify(bot, times(1)).sendCartReminder(org.mockito.ArgumentMatchers.eq(customer),
        reminderText.capture(), org.mockito.ArgumentMatchers.eq("https://kiwi-mhk.ru"),
        org.mockito.ArgumentMatchers.eq("telegram-photo-id"));
    assertTrue(reminderText.getValue().contains("Reminder bag · Черный ×1"));
    assertNotNull(db.queryForObject("SELECT reminder_sent_at FROM carts WHERE user_id=?",
        java.time.OffsetDateTime.class, userId));

    var client = new TelegramBotClient("", db, json);
    client.beginQueuedReplies();
    try {
      client.sendCartReminder(customer, "Test", "https://kiwi-mhk.ru", null);
    } finally {
      client.endQueuedReplies();
    }
    long queued = db.queryForObject("SELECT max(id) FROM telegram_outgoing", Long.class);
    assertTrue(client.reminderStillValid(queued, customer));
    ObjectNode callback = json.createObjectNode();
    callback.put("update_id", 999123108);
    var query = callback.putObject("callback_query");
    query.put("id", "reminder-off-8");
    query.put("data", "cart_reminders_off");
    query.putObject("from").put("id", customer);
    query.putObject("message").putObject("chat").put("id", customer);
    webhook.process(callback);
    assertFalse(client.reminderStillValid(queued, customer));
    assertFalse(db.queryForObject("SELECT cart_reminders_enabled FROM users WHERE id=?",
        Boolean.class, userId));
    db.update("UPDATE carts SET updated_at=now()-interval '21 minutes',reminder_sent_at=NULL"
        + " WHERE user_id=?", userId);
    cartReminders.sendDueReminders();
    verify(bot, times(1)).sendCartReminder(org.mockito.ArgumentMatchers.eq(customer),
        org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.eq("https://kiwi-mhk.ru"),
        org.mockito.ArgumentMatchers.eq("telegram-photo-id"));
    webhook.process(update(999123109, customer, "/reminders_on"));
    assertTrue(db.queryForObject("SELECT cart_reminders_enabled FROM users WHERE id=?",
        Boolean.class, userId));
    cartReminders.sendDueReminders();
    verify(bot, times(2)).sendCartReminder(org.mockito.ArgumentMatchers.eq(customer),
        org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.eq("https://kiwi-mhk.ru"),
        org.mockito.ArgumentMatchers.eq("telegram-photo-id"));
  }

  @Test
  void inactiveStaffCannotApplyForgedEditCallback() {
    long admin = 999123003;
    db.update("INSERT INTO staff(telegram_id,role,active) VALUES (?,'OWNER',false)", admin);
    ObjectNode update = json.createObjectNode();
    update.put("update_id", 999123003);
    var callback = update.putObject("callback_query");
    callback.put("id", "dummy-callback");
    callback.put("data", "field:1:name");
    callback.putObject("from").put("id", admin);
    var message = callback.putObject("message");
    message.put("message_id", 1);
    message.putObject("chat").put("id", admin);
    webhook.process(update);
    assertNull(drafts.get(admin));
    assertEquals(
        "DONE",
        db.queryForObject(
            "SELECT state FROM telegram_updates WHERE update_id=999123003", String.class));
  }

  @Test
  void failedAdminSqlActionRepliesAndCompletesUpdate() {
    long admin = 999123004, id = 999123004;
    String sku = "inbox-duplicate-" + id;
    db.update("INSERT INTO staff(telegram_id,role,active) VALUES (?,'OWNER',true)", admin);
    long category = db.queryForObject("SELECT id FROM categories WHERE slug='bags'", Long.class);
    long product =
        db.queryForObject(
            "INSERT INTO products(category_id,name) VALUES (?,'Existing') RETURNING id",
            Long.class,
            category);
    db.update(
        "INSERT INTO product_variants(product_id,sku,color,price,on_hand) VALUES"
            + " (?,?,'Черный',100,1)",
        product,
        sku);
    ObjectNode draft = drafts.empty();
    draft.put("categoryId", category);
    draft.put("name", "Duplicate");
    draft.put("sku", sku);
    draft.put("color", "Черный");
    draft.put("price", 10000);
    draft.putObject("attributes");
    drafts.set(admin, "NEW_STOCK", draft);
    // Duplicate SKU violates a unique constraint; without a savepoint PostgreSQL aborts the whole
    // update transaction.
    webhook.process(update(id, admin, "2"));
    assertEquals(
        1,
        db.queryForObject("SELECT count(*) FROM product_variants WHERE sku=?", Integer.class, sku));
    assertEquals(
        "DONE",
        db.queryForObject(
            "SELECT state FROM telegram_updates WHERE update_id=?", String.class, id));
    org.mockito.Mockito.verify(bot)
        .sendMessage(
            org.mockito.ArgumentMatchers.eq(admin),
            org.mockito.ArgumentMatchers.contains("Значение не принято"),
            org.mockito.ArgumentMatchers.anyList());
  }
}
