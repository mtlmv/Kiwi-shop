package shop.kiwi.telegram;

import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AdminCatalogService {
  private final JdbcTemplate db;

  public AdminCatalogService(JdbcTemplate db) {
    this.db = db;
  }

  public boolean isAdmin(long telegramId) {
    return Boolean.TRUE.equals(
        db.query(
            "SELECT active FROM staff WHERE telegram_id=?",
            rs -> rs.next() && rs.getBoolean(1),
            telegramId));
  }

  public record Category(long id, String name) {}

  public record Product(
      long id,
      String name,
      String description,
      String brand,
      String category,
      String status,
      String attributes,
      List<Variant> variants,
      List<Image> images) {}

  public record Variant(long id, String sku, String color, String material, String style,
      long price, int onHand, int reserved) {}

  public record Image(long id, String fileId) {}

  public List<Category> categories() {
    return db.query(
        "SELECT id,name FROM categories ORDER BY position,id",
        (rs, n) -> new Category(rs.getLong(1), rs.getString(2)));
  }

  public List<Product> products(int offset) {
    return db.query(
        "SELECT id FROM products ORDER BY id DESC LIMIT 8 OFFSET ?",
        (rs, n) -> get(rs.getLong(1)),
        Math.max(0, offset));
  }

  public Product get(long id) {
    return db.query(
        "SELECT p.id,p.name,p.description,p.brand,c.name,p.status,p.attributes::text FROM products"
            + " p JOIN categories c ON c.id=p.category_id WHERE p.id=?",
        rs -> {
          if (!rs.next()) return null;
          List<Variant> variants =
              db.query(
                  "SELECT id,sku,color,material,style,price,on_hand,reserved FROM product_variants WHERE"
                      + " product_id=? ORDER BY id",
                  (v, n) ->
                      new Variant(
                          v.getLong(1),
                          v.getString(2),
                          v.getString(3),
                          v.getString(4),
                          v.getString(5),
                          v.getLong(6),
                          v.getInt(7),
                          v.getInt(8)),
                  id);
          List<Image> images =
              db.query(
                  "SELECT id,telegram_file_id FROM product_images WHERE product_id=? ORDER BY"
                      + " position,id",
                  (v, n) -> new Image(v.getLong(1), v.getString(2)),
                  id);
          return new Product(
              rs.getLong(1),
              rs.getString(2),
              rs.getString(3),
              rs.getString(4),
              rs.getString(5),
              rs.getString(6),
              rs.getString(7),
              variants,
              images);
        },
        id);
  }

  @Transactional
  public long create(
      long categoryId,
      String name,
      String description,
      String sku,
      String color,
      long price,
      int stock) {
    Long id =
        db.queryForObject(
            "INSERT INTO products(category_id,name,description,status) VALUES (?,?,?,'DRAFT')"
                + " RETURNING id",
            Long.class,
            categoryId,
            name,
            description);
    db.update(
        "INSERT INTO product_variants(product_id,sku,color,price,on_hand) VALUES (?,?,?,?,?)",
        id,
        sku,
        color,
        price,
        stock);
    if (stock > 0) movement(id, stock, 0, "INITIAL_STOCK", null);
    return id;
  }

  @Transactional
  public void updateText(long id, String field, String value) {
    String column =
        switch (field) {
          case "name" -> "name";
          case "brand" -> "brand";
          default -> throw new IllegalArgumentException("Unknown field");
        };
    db.update("UPDATE products SET " + column + "=?,updated_at=now() WHERE id=?", value, id);
  }

  @Transactional
  public void setStatus(long id, String status) {
    if (!List.of("DRAFT", "PUBLISHED", "ARCHIVED").contains(status))
      throw new IllegalArgumentException("Unknown status");
    db.update("UPDATE products SET status=?,updated_at=now() WHERE id=?", status, id);
  }

  @Transactional
  public void updateVariant(long variantId, String field, String value, long actor) {
    if (value == null || value.length() > 100 && !field.equals("price") && !field.equals("stock"))
      throw new IllegalArgumentException("Invalid variant value");
    switch (field) {
      case "price" -> {
        long price = Long.parseLong(value);
        if (price < 0) throw new IllegalArgumentException("Negative price");
        db.update(
            "UPDATE product_variants SET price=?,version=version+1 WHERE id=?", price, variantId);
      }
      case "stock" -> {
        int target = Integer.parseInt(value);
        Map<String, Object> row =
            db.queryForMap(
                "SELECT product_id,on_hand,reserved FROM product_variants WHERE id=? FOR UPDATE",
                variantId);
        int delta = target - ((Number) row.get("on_hand")).intValue();
        if (target < ((Number) row.get("reserved")).intValue())
          throw new IllegalArgumentException("Stock below reservations");
        db.update(
            "UPDATE product_variants SET on_hand=?,version=version+1 WHERE id=?",
            target,
            variantId);
        if (delta != 0)
          db.update(
              "INSERT INTO"
                  + " stock_movements(variant_id,on_hand_delta,reserved_delta,reason,actor_telegram_id)"
                  + " VALUES (?,?,0,?,?)",
              variantId,
              delta,
              "ADMIN_ADJUSTMENT",
              actor);
      }
      case "sku" ->
          db.update(
              "UPDATE product_variants SET sku=?,version=version+1 WHERE id=?", value, variantId);
      case "color" ->
          db.update(
              "UPDATE product_variants SET color=?,version=version+1 WHERE id=?", value, variantId);
      case "material", "style" ->
          db.update("UPDATE product_variants SET " + field + "=?,version=version+1 WHERE id=?",
              value.equals("-") ? "" : value, variantId);
      default -> throw new IllegalArgumentException("Unknown field");
    }
  }

  @Transactional
  public long addVariant(
      long productId, String sku, String color, String material, String style,
      long price, int stock, long actor) {
    Long id =
        db.queryForObject(
            "INSERT INTO product_variants(product_id,sku,color,material,style,price,on_hand)"
                + " VALUES (?,?,?,?,?,?,?)"
                + " RETURNING id",
            Long.class,
            productId,
            sku,
            color,
            material,
            style,
            price,
            stock);
    if (stock > 0)
      db.update(
          "INSERT INTO"
              + " stock_movements(variant_id,on_hand_delta,reserved_delta,reason,actor_telegram_id)"
              + " VALUES (?,?,0,?,?)",
          id,
          stock,
          "INITIAL_STOCK",
          actor);
    return id;
  }

  @Transactional
  public void addPhoto(
      long productId, String fileId, String storageKey, String cardKey, String thumbnailKey) {
    db.update(
        "INSERT INTO"
            + " product_images(product_id,storage_key,card_key,thumbnail_key,telegram_file_id,position)"
            + " VALUES (?,?,?,?,?,(SELECT COUNT(*) FROM product_images WHERE product_id=?))",
        productId,
        storageKey,
        cardKey,
        thumbnailKey,
        fileId,
        productId);
  }

  @Transactional
  public void removePhoto(long imageId, long productId) {
    var keys =
        db.queryForList(
            "SELECT storage_key,card_key,thumbnail_key FROM product_images WHERE id=? AND"
                + " product_id=? FOR UPDATE",
            imageId,
            productId);
    for (var row : keys)
      for (Object value : row.values())
        if (value instanceof String key && !key.isBlank())
          db.update(
              "INSERT INTO media_cleanup(storage_key) VALUES (?) ON CONFLICT DO NOTHING", key);
    db.update("DELETE FROM product_images WHERE id=? AND product_id=?", imageId, productId);
  }

  @Transactional
  public void setFocus(long image, long product, int focus) {
    if (focus < 0 || focus > 100) throw new IllegalArgumentException("Invalid focus");
    db.update(
        "UPDATE product_images SET focus_y=? WHERE id=? AND product_id=?", focus, image, product);
  }

  private void movement(long productId, int delta, int reserved, String reason, Long actor) {
    db.update(
        "INSERT INTO"
            + " stock_movements(variant_id,on_hand_delta,reserved_delta,reason,actor_telegram_id)"
            + " SELECT id,?, ?,?,? FROM product_variants WHERE product_id=? ORDER BY id LIMIT 1",
        delta,
        reserved,
        reason,
        actor,
        productId);
  }
}
