package shop.kiwi.catalog;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.security.MessageDigest;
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
      "kiwi.admin-id=0"
    })
@AutoConfigureMockMvc
@Transactional
@EnabledIfEnvironmentVariable(named = "KIWI_DB_TEST", matches = "true")
class StoreIntegrationTest {
  @org.springframework.test.context.bean.override.mockito.MockitoBean
  shop.kiwi.telegram.TelegramBotClient bot;

  @Autowired shop.kiwi.telegram.AttributeBotService attributeBot;
  @Autowired shop.kiwi.telegram.BotDraftStore drafts;
  @Autowired AttributeService attributeService;
  @Autowired JdbcTemplate db;
  @Autowired MockMvc api;

  @Test
  void customAccessoryTypeFiltersAllProductsOfThatType() throws Exception {
    long category = db.queryForObject("SELECT id FROM categories WHERE slug='accessories'", Long.class);
    String type = attributeService.accessoryType(category, "Кошелёк тест");
    assertEquals(type, attributeService.accessoryType(category, "кошелёк тест"));
    for (int i = 0; i < 2; i++) {
      long product = db.queryForObject(
          "INSERT INTO products(category_id,name,status,attributes) VALUES (?,?,'PUBLISHED',jsonb_build_object('item_type',?::text)) RETURNING id",
          Long.class, category, "__wallet_" + i, type);
      db.update("INSERT INTO product_variants(product_id,sku,color,price,on_hand) VALUES (?,?,?,10000,1)",
          product, "wallet-" + product, "Черный");
    }
    String filtered = api.perform(get("/api/v1/products").param("category", "Аксессуары")
            .param("attr.item_type", type)).andExpect(status().isOk())
        .andReturn().getResponse().getContentAsString();
    assertTrue(filtered.contains("__wallet_0"));
    assertTrue(filtered.contains("__wallet_1"));
    String all = api.perform(get("/api/v1/products").param("category", "Все"))
        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    assertTrue(all.contains("__wallet_0"));
    assertTrue(all.contains("__wallet_1"));
  }

  long product(String name, String color, String material) {
    long category = db.queryForObject("SELECT id FROM categories WHERE slug='bags'", Long.class);
    long id =
        db.queryForObject(
            "INSERT INTO products(category_id,name,status,attributes) VALUES"
                + " (?,?,'PUBLISHED',jsonb_build_object('color',?::text,'material',?::text))"
                + " RETURNING id",
            Long.class,
            category,
            name,
            color,
            material);
    db.update(
        "INSERT INTO product_variants(product_id,sku,color,price,on_hand) VALUES (?,?,?,10000,10)",
        id,
        "test-" + id,
        color);
    return id;
  }

  @Test
  void materialOfAdditionalVariantIsAvailableInFilters() throws Exception {
    long product = product("__variant_material", "1", "1");
    long category = db.queryForObject("SELECT category_id FROM products WHERE id=?",
        Long.class, product);
    attributeService.ensureOption(category, "material", "Замша тест");
    String option = attributeService.definitions(category).stream()
        .filter(definition -> definition.id().equals("material"))
        .flatMap(definition -> definition.options().stream())
        .filter(value -> value.name().equals("Замша тест"))
        .findFirst().orElseThrow().id();
    db.update("INSERT INTO product_variants(product_id,sku,color,material,style,price,on_hand)"
        + " VALUES (?,?,?,?,'Вечерний',12000,2)", product,
        "variant-material-" + product, "Черный", "Замша тест");
    String result = api.perform(get("/api/v1/products")
            .param("query", "__variant_material").param("attr.material", option))
        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    assertTrue(result.contains("__variant_material"));
    String categories = api.perform(get("/api/v1/categories"))
        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    assertTrue(categories.contains("Замша тест"));
  }

  @Test
  void filtersCombineOrAndAndReflectEdits() throws Exception {
    long a = product("__filter_A", "1", "1"),
        b = product("__filter_B", "3", "1"),
        c = product("__filter_C", "1", "3");
    api.perform(get("/api/v1/categories")).andExpect(status().isOk());
    String result =
        api.perform(
                get("/api/v1/products")
                    .param("query", "__filter_")
                    .param("category", "Барсетки")
                    .param("attr.color", "1,3")
                    .param("attr.material", "1"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertTrue(result.contains("__filter_A"));
    assertTrue(result.contains("__filter_B"));
    assertFalse(result.contains("__filter_C"));
    assertFalse(result.contains("description"));
    db.update(
        "UPDATE products SET attributes=jsonb_set(attributes,'{material}','\"3\"') WHERE id=?", a);
    result =
        api.perform(
                get("/api/v1/products")
                    .param("query", "__filter_")
                    .param("attr.color", "1,3")
                    .param("attr.material", "1"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertFalse(result.contains("__filter_A"));
    assertTrue(result.contains("__filter_B"));
  }

  @Test
  void publicCatalogRejectsOversizedFiltersAndTreatsWildcardsLiterally() throws Exception {
    product("__security_literal", "1", "1");
    api.perform(get("/api/v1/products").param("query", "x".repeat(121)))
        .andExpect(status().isBadRequest());
    api.perform(get("/api/v1/products").param("offset", "100001"))
        .andExpect(status().isBadRequest());
    var request = get("/api/v1/products");
    for (int i = 0; i < 17; i++) request.param("attr.field" + i, "1");
    api.perform(request).andExpect(status().isBadRequest());
    String result =
        api.perform(get("/api/v1/products").param("query", "__security_literal"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertTrue(result.contains("__security_literal"));
    result =
        api.perform(get("/api/v1/products").param("query", "%security%"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertFalse(result.contains("__security_literal"));
  }

  @Test
  void botDraftCancelAndSaveUseSameDefinitions() {
    db.update(
        "INSERT INTO staff(telegram_id,role,active) VALUES (748405368,'OWNER',true) ON"
            + " CONFLICT(telegram_id) DO UPDATE SET active=true");
    long p = product("__attributes_test", "1", "1"),
        category = db.queryForObject("SELECT category_id FROM products WHERE id=?", Long.class, p);
    attributeBot.start(748405368, 748405368, category, p);
    attributeBot.callback(748405368, 748405368, "ac:set:material:3");
    attributeBot.callback(748405368, 748405368, "ac:cancel");
    assertEquals(
        "1",
        db.queryForObject(
            "SELECT attributes->>'material' FROM products WHERE id=?", String.class, p));
    attributeBot.start(748405368, 748405368, category, p);
    attributeBot.callback(748405368, 748405368, "ac:clear:material");
    attributeBot.callback(748405368, 748405368, "ac:save");
    assertNull(
        db.queryForObject(
            "SELECT attributes->>'material' FROM products WHERE id=?", String.class, p));
  }

  @Test
  void ensureDoesNotIncreaseExistingQuantityAndRejectsExcessStock() throws Exception {
    long p = product("__cart_test", "1", "1"),
        v = db.queryForObject("SELECT id FROM product_variants WHERE product_id=?", Long.class, p);
    long user =
        db.queryForObject(
            "INSERT INTO users(telegram_id,first_name) VALUES (999888777666,'test') RETURNING id",
            Long.class);
    String token = "ab".repeat(32);
    db.update(
        "INSERT INTO auth_sessions(token_hash,user_id,expires_at) VALUES (?,?,now()+interval '1"
            + " hour')",
        MessageDigest.getInstance("SHA-256").digest(HexFormat.of().parseHex(token)),
        user);
    for (int i = 0; i < 2; i++)
      api.perform(post("/api/v1/cart/items/" + v).header("Authorization", "Bearer " + token))
          .andExpect(status().isOk());
    assertEquals(
        1,
        db.queryForObject(
            "SELECT quantity FROM cart_items WHERE user_id=? AND variant_id=?",
            Integer.class,
            user,
            v));
    api.perform(
            put("/api/v1/cart/items/" + v)
                .header("Authorization", "Bearer " + token)
                .contentType("application/json")
                .content("{\"quantity\":3}"))
        .andExpect(status().isOk());
    api.perform(post("/api/v1/cart/items/" + v).header("Authorization", "Bearer " + token))
        .andExpect(status().isOk());
    assertEquals(
        3,
        db.queryForObject(
            "SELECT quantity FROM cart_items WHERE user_id=? AND variant_id=?",
            Integer.class,
            user,
            v));
    api.perform(
            put("/api/v1/cart/items/" + v)
                .header("Authorization", "Bearer " + token)
                .contentType("application/json")
                .content("{\"quantity\":11}"))
        .andExpect(status().isConflict());
    api.perform(
            put("/api/v1/cart/items/" + v)
                .header("Authorization", "Bearer " + token)
                .contentType("application/json")
                .content("{\"quantity\":0}"))
        .andExpect(status().isOk());
    assertEquals(
        0,
        db.queryForObject("SELECT count(*) FROM cart_items WHERE user_id=?", Integer.class, user));
  }
}
