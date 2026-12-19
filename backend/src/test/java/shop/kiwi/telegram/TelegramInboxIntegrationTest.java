package shop.kiwi.telegram;

import static org.junit.jupiter.api.Assertions.*;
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
