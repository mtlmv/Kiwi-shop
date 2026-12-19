package shop.kiwi.orders;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.security.MessageDigest;
import java.util.*;
import java.util.HexFormat;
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
      "kiwi.s3.public-base-url=https://example.org/media/",
      "spring.task.scheduling.enabled=false"
    })
@AutoConfigureMockMvc
@Transactional
@EnabledIfEnvironmentVariable(named = "KIWI_DB_TEST", matches = "true")
class OrderIntegrationTest {
  @org.springframework.test.context.bean.override.mockito.MockitoBean
  shop.kiwi.telegram.TelegramBotClient bot;

  @Autowired JdbcTemplate db;
  @Autowired OrderService orders;
  @Autowired MockMvc api;

  long user(long telegram) {
    return db.queryForObject(
        "INSERT INTO users(telegram_id,first_name) VALUES (?,'Fixture') RETURNING id",
        Long.class,
        telegram);
  }

  long variant() {
    long c = db.queryForObject("SELECT id FROM categories WHERE slug='bags'", Long.class);
    long p =
        db.queryForObject(
            "INSERT INTO products(category_id,name,status) VALUES (?,'Order fixture','PUBLISHED')"
                + " RETURNING id",
            Long.class,
            c);
    return db.queryForObject(
        "INSERT INTO product_variants(product_id,sku,color,price,on_hand) VALUES"
            + " (?,?,'Black',15000,3) RETURNING id",
        Long.class,
        p,
        "fixture-" + UUID.randomUUID());
  }

  void cart(long user, long variant, int qty) {
    db.update("INSERT INTO carts(user_id) VALUES (?) ON CONFLICT DO NOTHING", user);
    db.update(
        "INSERT INTO cart_items(user_id,variant_id,quantity) VALUES (?,?,?)", user, variant, qty);
  }

  String token(long user, String bytes) throws Exception {
    String token = bytes.repeat(32);
    db.update(
        "INSERT INTO auth_sessions(token_hash,user_id,expires_at) VALUES (?,?,now()+interval '1"
            + " hour')",
        MessageDigest.getInstance("SHA-256").digest(HexFormat.of().parseHex(token)),
        user);
    return token;
  }

  void admin() {
    db.update(
        "INSERT INTO staff(telegram_id,role) VALUES (999111222,'OWNER') ON CONFLICT DO NOTHING");
  }

  @Test
  void guestCheckoutReservesStockOnceAndNotifiesStaff() throws Exception {
    admin();
    long v = variant();
    long product = db.queryForObject("SELECT product_id FROM product_variants WHERE id=?",
        Long.class, v);
    db.update("INSERT INTO product_images(product_id,storage_key,telegram_file_id) VALUES (?,?,?)",
        product, "products/" + product + "/guest-large.jpg", "guest-photo-fixture");
    UUID key = UUID.randomUUID();
    String body = "{\"name\":\"Покупатель\",\"phone\":\"+7 999 123-45-67\","
        + "\"kind\":\"QUICK\",\"delivery\":\"OZON\",\"deliveryDetails\":\"ПВЗ 123\","
        + "\"items\":[{\"variantId\":" + v + ",\"quantity\":1}]}";
    String first = api.perform(post("/api/v1/orders/guest")
            .header("Idempotency-Key", key.toString())
            .contentType("application/json").content(body))
        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    String second = api.perform(post("/api/v1/orders/guest")
            .header("Idempotency-Key", key.toString())
            .contentType("application/json").content(body))
        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    assertEquals(first, second);
    assertEquals(1, stock(v, "reserved"));
    assertEquals("+79991234567", db.queryForObject(
        "SELECT guest_phone FROM orders WHERE idempotency_key=?", String.class, key));
    assertEquals("QUICK", db.queryForObject(
        "SELECT kind FROM orders WHERE idempotency_key=?", String.class, key));
    assertEquals("OZON", db.queryForObject(
        "SELECT delivery FROM orders WHERE idempotency_key=?", String.class, key));
    assertEquals(1, db.queryForObject(
        "SELECT count(*) FROM notification_outbox WHERE event_type='NEW_ORDER'"
            + " AND order_id=(SELECT id FROM orders WHERE idempotency_key=?)", Integer.class, key));
    assertEquals("guest-photo-fixture", db.queryForObject(
        "SELECT payload->>'photo' FROM notification_outbox WHERE event_type='ORDER_PHOTO'"
            + " AND order_id=(SELECT id FROM orders WHERE idempotency_key=?)", String.class, key));
    assertTrue(db.queryForObject("SELECT payload->>'text' FROM notification_outbox"
        + " WHERE event_type='NEW_ORDER' AND order_id=(SELECT id FROM orders WHERE"
        + " idempotency_key=?)", String.class, key).startsWith("СРОЧНЫЙ ЗАКАЗ"));
    db.update("UPDATE product_variants SET price=25000 WHERE id=?", v);
    api.perform(get("/api/v1/orders/guest/" + key)).andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].unitPrice").value(15000))
        .andExpect(jsonPath("$.items[0].imageUrl").value(
            "https://example.org/media/products/" + product + "/guest-large.jpg"))
        .andExpect(content().string(org.hamcrest.Matchers.containsString("\"kind\":\"QUICK\"")));
  }

  @Test
  void guestCheckoutRejectsInvalidContactWithoutReservingStock() throws Exception {
    long v = variant();
    api.perform(post("/api/v1/orders/guest")
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .contentType("application/json")
            .content("{\"name\":\"A\",\"phone\":\"12\",\"kind\":\"CART\","
                + "\"delivery\":\"CITY\",\"deliveryDetails\":\"Москва\",\"items\":[{\"variantId\":"
                + v + ",\"quantity\":1}]}"))
        .andExpect(status().isBadRequest());
    assertEquals(0, stock(v, "reserved"));
  }

  @Test
  void authenticatedQuickOrderAppearsInCustomersOrders() throws Exception {
    long user = user(999000006), v = variant();
    String bearer = token(user, "a1");
    UUID key = UUID.randomUUID();
    api.perform(post("/api/v1/orders/guest")
            .header("Authorization", "Bearer " + bearer)
            .header("Idempotency-Key", key.toString())
            .contentType("application/json")
            .content("{\"name\":\"Клиент\",\"phone\":\"+79991234567\",\"kind\":\"QUICK\","
                + "\"delivery\":\"WB\",\"deliveryDetails\":\"ПВЗ 45\",\"items\":[{\"variantId\":"
                + v + ",\"quantity\":1}]}"))
        .andExpect(status().isOk());
    assertEquals(user, db.queryForObject("SELECT user_id FROM orders WHERE idempotency_key=?",
        Long.class, key));
    api.perform(get("/api/v1/orders").header("Authorization", "Bearer " + bearer))
        .andExpect(jsonPath("$[0].items[0].name").value("Order fixture"))
        .andExpect(jsonPath("$[0].items[0].quantity").value(1))
        .andExpect(status().isOk())
        .andExpect(content().string(org.hamcrest.Matchers.containsString("\"kind\"")));
  }

  @Test
  void orderQueuesProductPhotoForStaff() {
    admin();
    long u = user(999000005), v = variant();
    long p = db.queryForObject("SELECT product_id FROM product_variants WHERE id=?", Long.class, v);
    db.update("INSERT INTO product_images(product_id,storage_key,telegram_file_id) VALUES (?,?,?)",
        p, "products/" + p + "/fixture-large.jpg", "telegram-photo-fixture");
    cart(u, v, 1);
    UUID id = (UUID) orders.create(u, UUID.randomUUID()).get("id");
    assertEquals(1, db.queryForObject(
        "SELECT count(*) FROM notification_outbox WHERE order_id=? AND event_type='NEW_ORDER'",
        Integer.class, id));
    assertEquals("telegram-photo-fixture", db.queryForObject(
        "SELECT payload->>'photo' FROM notification_outbox WHERE order_id=? AND event_type='ORDER_PHOTO'",
        String.class, id));
  }

  int stock(long v, String column) {
    return db.queryForObject(
        "SELECT " + column + " FROM product_variants WHERE id=?", Integer.class, v);
  }

  @Test
  void idempotencyAndCompletionMoveInventoryExactlyOnce() {
    admin();
    long u = user(999000001), v = variant();
    cart(u, v, 2);
    UUID key = UUID.randomUUID();
    var order = orders.create(u, key);
    UUID id = (UUID) order.get("id");
    assertEquals(id, orders.create(u, key).get("id"));
    assertEquals(2, stock(v, "reserved"));
    assertEquals(3, stock(v, "on_hand"));
    assertEquals(
        0, db.queryForObject("SELECT count(*) FROM cart_items WHERE user_id=?", Integer.class, u));
    orders.transition(id, "confirm", 999111222);
    orders.transition(id, "complete", 999111222);
    orders.transition(id, "complete", 999111222);
    assertEquals(0, stock(v, "reserved"));
    assertEquals(1, stock(v, "on_hand"));
    assertEquals(
        1, db.queryForObject("SELECT count(*) FROM orders WHERE user_id=?", Integer.class, u));
  }

  @Test
  void soldOutVariantStaysUnavailableAfterExpiryWorkerRuns() throws Exception {
    admin();
    long buyer = user(999000991), item = variant();
    cart(buyer, item, 3);
    UUID id = (UUID) orders.create(buyer, UUID.randomUUID()).get("id");
    orders.transition(id, "complete", 999111222);
    db.update("UPDATE orders SET expires_at=now()-interval '2 days' WHERE id=?", id);
    orders.expire();
    api.perform(get("/api/v1/products/variants").param("ids", Long.toString(item)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].variants[0].available").value(0));
    cart(buyer, item, 1);
    assertThrows(org.springframework.web.server.ResponseStatusException.class,
        () -> orders.create(buyer, UUID.randomUUID()));
  }

  @Test
  void cancelAndExpiryReleaseWithoutSelling() {
    admin();
    long u = user(999000002), v = variant();
    cart(u, v, 1);
    UUID id = (UUID) orders.create(u, UUID.randomUUID()).get("id");
    orders.transition(id, "cancel", 999111222);
    assertEquals(0, stock(v, "reserved"));
    assertEquals(3, stock(v, "on_hand"));
    cart(u, v, 2);
    UUID expired = (UUID) orders.create(u, UUID.randomUUID()).get("id");
    db.update("UPDATE orders SET expires_at=now()-interval '1 minute' WHERE id=?", expired);
    orders.expire();
    orders.expire();
    assertEquals(
        "EXPIRED",
        db.queryForObject("SELECT status FROM orders WHERE id=?", String.class, expired));
    assertEquals(0, stock(v, "reserved"));
    assertEquals(3, stock(v, "on_hand"));
  }

  @Test
  void apiScopesOrdersAndFavoritesToAuthenticatedUser() throws Exception {
    long a = user(999000003),
        b = user(999000004),
        v = variant(),
        p = db.queryForObject("SELECT product_id FROM product_variants WHERE id=?", Long.class, v);
    cart(a, v, 1);
    var id = orders.create(a, UUID.randomUUID()).get("id");
    String ta = token(a, "aa"), tb = token(b, "bb");
    String result =
        api.perform(get("/api/v1/orders").header("Authorization", "Bearer " + tb))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertFalse(result.contains(id.toString()));
    api.perform(put("/api/v1/favorites/" + p).header("Authorization", "Bearer " + ta))
        .andExpect(status().isOk());
    api.perform(delete("/api/v1/favorites/" + p).header("Authorization", "Bearer " + tb))
        .andExpect(status().isOk());
    assertEquals(
        1, db.queryForObject("SELECT count(*) FROM favorites WHERE user_id=?", Integer.class, a));
    api.perform(get("/api/v1/favorites").header("Authorization", "Bearer " + tb))
        .andExpect(content().json("[]"));
    api.perform(post("/api/v1/orders").header("Idempotency-Key", UUID.randomUUID().toString()))
        .andExpect(status().isUnauthorized());
  }
}
