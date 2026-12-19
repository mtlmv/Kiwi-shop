package shop.kiwi.orders;

import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class OrderService {
  private final shop.kiwi.inventory.InventoryService inventory;
  private final JdbcTemplate db;
  @org.springframework.beans.factory.annotation.Value("${kiwi.s3.public-base-url:}")
  private String imageBase;

  @org.springframework.beans.factory.annotation.Value("${kiwi.reservation-minutes:30}")
  private int reservationMinutes = 30;

  public OrderService(JdbcTemplate db, shop.kiwi.inventory.InventoryService inventory) {
    this.db = db;
    this.inventory = inventory;
  }

  @Transactional
  public Map<String, Object> create(long user, UUID key) {
    db.queryForObject("SELECT id FROM users WHERE id=? FOR UPDATE", Long.class, user);
    var existing =
        db.queryForList("SELECT * FROM orders WHERE user_id=? AND idempotency_key=?", user, key);
    if (!existing.isEmpty()) return existing.getFirst();
    db.update("INSERT INTO carts(user_id) VALUES (?) ON CONFLICT DO NOTHING", user);
    db.queryForObject("SELECT user_id FROM carts WHERE user_id=? FOR UPDATE", Long.class, user);
    if (!db.queryForList("SELECT id FROM orders WHERE user_id=? AND status='NEW'", user).isEmpty())
      throw new ResponseStatusException(HttpStatus.CONFLICT, "An active request already exists");
    var items =
        db.queryForList(
            "SELECT v.*,p.name,p.status,c.quantity FROM cart_items c JOIN product_variants v ON"
                + " v.id=c.variant_id JOIN products p ON p.id=v.product_id WHERE c.user_id=? ORDER"
                + " BY v.id FOR UPDATE OF v",
            user);
    if (items.isEmpty() || items.size() > 100)
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Invalid cart");
    long total = 0;
    for (var item : items) {
      int qty = ((Number) item.get("quantity")).intValue();
      if (!Boolean.TRUE.equals(item.get("active"))
          || !"PUBLISHED".equals(item.get("status"))
          || ((Number) item.get("on_hand")).intValue() - ((Number) item.get("reserved")).intValue()
              < qty) throw new ResponseStatusException(HttpStatus.CONFLICT, "Insufficient stock");
      total =
          Math.addExact(total, Math.multiplyExact(((Number) item.get("price")).longValue(), qty));
    }
    UUID id = UUID.randomUUID();
    db.update(
        "INSERT INTO orders(id,user_id,total,idempotency_key,expires_at) VALUES"
            + " (?,?,?,?,now()+make_interval(mins => ?))",
        id,
        user,
        total,
        key,
        Math.max(1, Math.min(1440, reservationMinutes)));
    for (var item : items) {
      long variant = ((Number) item.get("id")).longValue();
      int qty = ((Number) item.get("quantity")).intValue();
      inventory.reserve(variant, qty);
      db.update(
          "INSERT INTO order_items(order_id,variant_id,name,sku,color,material,style,unit_price,quantity) VALUES"
              + " (?,?,?,?,?,?,?,?,?)",
          id,
          variant,
          item.get("name"),
          item.get("sku"),
          item.get("color"),
          item.get("material"),
          item.get("style"),
          item.get("price"),
          qty);
      db.update(
          "INSERT INTO stock_movements(variant_id,order_id,on_hand_delta,reserved_delta,reason)"
              + " VALUES (?,?,0,?,'ORDER_RESERVE')",
          variant,
          id,
          qty);
    }
    db.update("INSERT INTO order_events(order_id,to_status) VALUES (?,'NEW')", id);
    db.update(
        "INSERT INTO notification_outbox(order_id,event_type,recipient,payload) SELECT"
            + " ?,'NEW_ORDER',telegram_id,jsonb_build_object('text',?::text) FROM staff WHERE"
            + " active",
        id,
        "Новый заказ K-" + db.queryForObject("SELECT number FROM orders WHERE id=?", Long.class, id));
    queueOrderPhotos(id);
    db.update("DELETE FROM cart_items WHERE user_id=?", user);
    return db.queryForMap("SELECT * FROM orders WHERE id=?", id);
  }

  @Transactional
  public Map<String, Object> createGuest(OrderController.GuestOrder request, UUID key, Long user) {
    if (request == null || request.name() == null || request.phone() == null
        || request.items() == null || request.items().isEmpty() || request.items().size() > 100)
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    String name = request.name().trim();
    String phone = request.phone().replaceAll("[\\s()\\-]", "");
    String kind = request.kind();
    String delivery = request.delivery();
    String details = request.deliveryDetails() == null ? "" : request.deliveryDetails().trim();
    if (name.length() < 2 || name.length() > 100 || name.chars().anyMatch(Character::isISOControl)
        || !phone.matches("\\+?[0-9]{10,15}")
        || kind == null || !Set.of("CART", "QUICK").contains(kind)
        || delivery == null || !Set.of("CITY", "OZON", "WB").contains(delivery)
        || details.length() < 3 || details.length() > 300
        || details.chars().anyMatch(Character::isISOControl))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    var existing = db.queryForList(
        "SELECT id,number,total FROM orders WHERE user_id IS NOT DISTINCT FROM ?"
            + " AND idempotency_key=?", user, key);
    if (!existing.isEmpty()) return existing.getFirst();
    if (user != null) {
      db.queryForObject("SELECT id FROM users WHERE id=? FOR UPDATE", Long.class, user);
      if (!db.queryForList("SELECT id FROM orders WHERE user_id=? AND status='NEW'", user).isEmpty())
        throw new ResponseStatusException(HttpStatus.CONFLICT, "An active request already exists");
    }
    Map<Long, Integer> quantities = new TreeMap<>();
    for (var item : request.items()) {
      if (item == null || item.variantId() <= 0 || item.quantity() < 1 || item.quantity() > 99
          || quantities.putIfAbsent(item.variantId(), item.quantity()) != null)
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    }
    String marks = String.join(",", Collections.nCopies(quantities.size(), "?"));
    var items = db.queryForList(
        "SELECT v.*,p.name,p.status FROM product_variants v JOIN products p ON p.id=v.product_id"
            + " WHERE v.id IN (" + marks + ") ORDER BY v.id FOR UPDATE OF v",
        quantities.keySet().toArray());
    if (items.size() != quantities.size()) throw new ResponseStatusException(HttpStatus.CONFLICT);
    long total = 0;
    for (var item : items) {
      int quantity = quantities.get(((Number) item.get("id")).longValue());
      if (!Boolean.TRUE.equals(item.get("active")) || !"PUBLISHED".equals(item.get("status"))
          || ((Number) item.get("on_hand")).intValue()
              - ((Number) item.get("reserved")).intValue() < quantity)
        throw new ResponseStatusException(HttpStatus.CONFLICT, "Insufficient stock");
      total = Math.addExact(total,
          Math.multiplyExact(((Number) item.get("price")).longValue(), quantity));
    }
    UUID id = UUID.randomUUID();
    db.update("INSERT INTO orders(id,user_id,guest_name,guest_phone,kind,delivery,"
            + "delivery_details,total,idempotency_key,expires_at)"
            + " VALUES (?,?,?,?,?,?,?,?,?,now()+make_interval(mins => ?))",
        id, user, name, phone, kind, delivery, details, total, key,
        Math.max(1, Math.min(1440, reservationMinutes)));
    for (var item : items) {
      long variant = ((Number) item.get("id")).longValue();
      int quantity = quantities.get(variant);
      inventory.reserve(variant, quantity);
      db.update("INSERT INTO order_items(order_id,variant_id,name,sku,color,material,style,unit_price,quantity)"
              + " VALUES (?,?,?,?,?,?,?,?,?)",
          id, variant, item.get("name"), item.get("sku"), item.get("color"),
          item.get("material"), item.get("style"),
          item.get("price"), quantity);
      db.update("INSERT INTO stock_movements(variant_id,order_id,on_hand_delta,reserved_delta,reason)"
              + " VALUES (?,?,0,?,'ORDER_RESERVE')", variant, id, quantity);
    }
    db.update("INSERT INTO order_events(order_id,to_status) VALUES (?,'NEW')", id);
    long number = db.queryForObject("SELECT number FROM orders WHERE id=?", Long.class, id);
    String deliveryLabel = switch (delivery) {
      case "CITY" -> "По городу";
      case "OZON" -> "OZON";
      default -> "WB";
    };
    db.update("INSERT INTO notification_outbox(order_id,event_type,recipient,payload) SELECT"
            + " ?,'NEW_ORDER',telegram_id,jsonb_build_object('text',?::text) FROM staff WHERE active",
        id, (kind.equals("QUICK") ? "СРОЧНЫЙ ЗАКАЗ" : "Новый заказ") + " K-" + number
            + "\nПокупатель: " + name + "\nТелефон: " + phone
            + "\nДоставка: " + deliveryLabel + "\nАдрес / пункт: " + details);
    queueOrderPhotos(id);
    if (user != null && kind.equals("CART")) db.update("DELETE FROM cart_items WHERE user_id=?", user);
    return db.queryForMap("SELECT id,number,total FROM orders WHERE id=?", id);
  }

  public Map<String, Object> guestStatus(UUID key) {
    var rows = db.queryForList("SELECT number,status,total,kind,delivery FROM orders WHERE user_id IS NULL"
        + " AND idempotency_key=?", key);
    if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    attachItems(rows);
    return rows.getFirst();
  }

  private void queueOrderPhotos(UUID id) {
    db.update(
        "INSERT INTO notification_outbox(order_id,event_type,recipient,payload) "
            + "SELECT ?, 'ORDER_PHOTO', s.telegram_id, "
            + "jsonb_build_object('photo', i.telegram_file_id, 'caption', "
            + "left('Заявка K-' || o.number || ' · ' || oi.name || ' · ' || oi.color "
            + "|| CASE WHEN oi.material='' THEN '' ELSE ' · ' || oi.material END"
            + "|| CASE WHEN oi.style='' THEN '' ELSE ' · ' || oi.style END"
            + "|| ' · ' || oi.quantity || ' шт.', 1024)) "
            + "FROM order_items oi JOIN orders o ON o.id=oi.order_id "
            + "JOIN product_variants v ON v.id=oi.variant_id "
            + "JOIN LATERAL (SELECT telegram_file_id FROM product_images "
            + "WHERE product_id=v.product_id AND telegram_file_id IS NOT NULL "
            + "AND (variant_id IS NULL OR variant_id=v.id) "
            + "ORDER BY (variant_id=v.id) DESC, position, id LIMIT 1) i ON true "
            + "CROSS JOIN staff s WHERE oi.order_id=? AND s.active",
        id, id);
  }

  @Transactional
  public void transition(UUID id, String action, long actor) {
    if (!Boolean.TRUE.equals(
        db.query(
            "SELECT active FROM staff WHERE telegram_id=?",
            r -> r.next() && r.getBoolean(1),
            actor))) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    var order = db.queryForMap("SELECT * FROM orders WHERE id=? FOR UPDATE", id);
    String old = (String) order.get("status");
    if (old.equals("NEW")
        && ((java.sql.Timestamp) order.get("expires_at"))
            .toInstant()
            .isBefore(java.time.Instant.now()))
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Request has expired");
    if (action.equals("extend") && old.equals("NEW")) {
      db.update(
          "UPDATE orders SET expires_at=greatest(expires_at,now())+make_interval(mins => ?) WHERE"
              + " id=?",
          Math.max(1, Math.min(1440, reservationMinutes)),
          id);
      return;
    }
    String next =
        switch (action) {
          case "confirm" -> "CONFIRMED";
          case "complete" -> "COMPLETED";
          case "cancel" -> "CANCELLED";
          default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        };
    if (old.equals(next)) return;
    if ((next.equals("CONFIRMED") && !old.equals("NEW"))
        || (!next.equals("CONFIRMED") && !Set.of("NEW", "CONFIRMED").contains(old)))
      throw new ResponseStatusException(HttpStatus.CONFLICT);
    if (!next.equals("CONFIRMED")) finish(id, next, actor, old);
    else {
      db.update("UPDATE orders SET status=? WHERE id=?", next, id);
      db.update(
          "INSERT INTO order_events(order_id,from_status,to_status,actor_telegram_id) VALUES"
              + " (?,?,?,?)",
          id,
          old,
          next,
          actor);
    }
  }

  private void finish(UUID id, String next, Long actor, String old) {
    var rows =
        db.queryForList(
            "SELECT v.id,i.quantity FROM order_items i JOIN product_variants v ON v.id=i.variant_id"
                + " WHERE i.order_id=? ORDER BY v.id FOR UPDATE OF v",
            id);
    for (var row : rows) {
      long variant = ((Number) row.get("id")).longValue();
      int qty = ((Number) row.get("quantity")).intValue(),
          sold = next.equals("COMPLETED") ? qty : 0;
      if (sold > 0) inventory.complete(variant, qty);
      else inventory.release(variant, qty);
      db.update(
          "INSERT INTO"
              + " stock_movements(variant_id,order_id,on_hand_delta,reserved_delta,reason,actor_telegram_id)"
              + " VALUES (?,?,?,?,?,?)",
          variant,
          id,
          -sold,
          -qty,
          next,
          actor);
    }
    db.update("UPDATE orders SET status=? WHERE id=?", next, id);
    db.update(
        "INSERT INTO order_events(order_id,from_status,to_status,actor_telegram_id) VALUES"
            + " (?,?,?,?)",
        id,
        old,
        next,
        actor);
  }

  @Transactional
  public void expire() {
    var ids =
        db.query(
            "SELECT id FROM orders WHERE status='NEW' AND expires_at<now() ORDER BY id LIMIT 50 FOR"
                + " UPDATE SKIP LOCKED",
            (r, n) -> r.getObject(1, UUID.class));
    for (UUID id : ids) finish(id, "EXPIRED", null, "NEW");
  }

  public List<Map<String, Object>> list(long user) {
    var rows = db.queryForList(
        "SELECT id,number,status,total,kind,delivery FROM orders WHERE user_id=? ORDER BY"
            + " created_at DESC LIMIT 100",
        user);
    attachItems(rows);
    return rows;
  }

  public record ItemCard(long variantId, String name, String color, String material,
      String style, long unitPrice, int quantity, String imageUrl) {}

  private void attachItems(List<Map<String, Object>> orders) {
    if (orders.isEmpty()) return;
    Map<Long, List<ItemCard>> cards = new HashMap<>();
    for (var order : orders) {
      var items = new ArrayList<ItemCard>();
      cards.put(((Number) order.get("number")).longValue(), items);
      order.put("items", items);
    }
    // Keep the purchased variant and price even when the catalog changes.
    String sql = """
        SELECT o.number, oi.*, photo.image_key
        FROM orders o JOIN order_items oi ON oi.order_id=o.id
        JOIN product_variants v ON v.id=oi.variant_id
        JOIN products p ON p.id=v.product_id
        LEFT JOIN LATERAL (
          SELECT coalesce(i.card_key,i.storage_key) AS image_key
          FROM product_images i
          WHERE p.status='PUBLISHED' AND i.product_id=p.id
            AND (i.variant_id=v.id OR i.variant_id IS NULL)
          ORDER BY i.variant_id NULLS LAST, i.position, i.id LIMIT 1
        ) photo ON true
        WHERE o.number IN (%s) ORDER BY o.number,oi.variant_id
        """.formatted(String.join(",", Collections.nCopies(cards.size(), "?")));
    String base = imageBase.replaceAll("/+$", "");
    db.query(sql, (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
      String key = rs.getString("image_key");
      cards.get(rs.getLong("number")).add(new ItemCard(
          rs.getLong("variant_id"), rs.getString("name"), rs.getString("color"),
          rs.getString("material"), rs.getString("style"), rs.getLong("unit_price"),
          rs.getInt("quantity"), key == null || base.isBlank() ? null : base + "/" + key));
    }, cards.keySet().toArray());
  }
}
