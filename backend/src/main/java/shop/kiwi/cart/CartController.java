package shop.kiwi.cart;

import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/cart")
public class CartController {
  private final JdbcTemplate db;

  @org.springframework.beans.factory.annotation.Autowired
  private shop.kiwi.catalog.CatalogRepository catalog;

  public CartController(JdbcTemplate db) {
    this.db = db;
  }

  public record Mutation(int quantity) {}

  private long user(Authentication auth) {
    return ((Number) auth.getPrincipal()).longValue();
  }

  private void lock(long user) {
    db.update("INSERT INTO carts(user_id) VALUES (?) ON CONFLICT DO NOTHING", user);
    db.queryForObject("SELECT user_id FROM carts WHERE user_id=? FOR UPDATE", Long.class, user);
  }

  private Map<Long, Integer> items(long user) {
    db.update(
        "DELETE FROM cart_items c USING product_variants v,products p WHERE c.user_id=? AND"
            + " c.variant_id=v.id AND p.id=v.product_id AND (NOT v.active OR"
            + " p.status<>'PUBLISHED')",
        user);
    Map<Long, Integer> result = new LinkedHashMap<>();
    db.query(
        "SELECT variant_id,quantity FROM cart_items WHERE user_id=?",
        (org.springframework.jdbc.core.RowCallbackHandler)
            rs -> result.put(rs.getLong(1), rs.getInt(2)),
        user);
    return result;
  }

  @GetMapping("/products")
  public java.util.List<shop.kiwi.catalog.ProductDto> products(Authentication auth) {
    return catalog.findBatch(
        db.query(
            "SELECT DISTINCT v.product_id FROM cart_items c JOIN product_variants v ON"
                + " v.id=c.variant_id WHERE c.user_id=? ORDER BY v.product_id LIMIT 100",
            (r, n) -> r.getLong(1),
            user(auth)),
        false);
  }

  @GetMapping
  public Map<Long, Integer> get(Authentication auth) {
    return items(user(auth));
  }

  @PostMapping("/items/{variant}")
  @Transactional
  public Map<Long, Integer> ensure(@PathVariable long variant, Authentication auth) {
    long user = user(auth);
    lock(user);
    Integer existing =
        db.query(
            "SELECT quantity FROM cart_items WHERE user_id=? AND variant_id=?",
            rs -> {
              return rs.next() ? rs.getInt(1) : null;
            },
            user,
            variant);
    if (existing != null) return items(user);
    limitPositions(user);
    available(variant, 1);
    db.update(
        "INSERT INTO cart_items(user_id,variant_id,quantity) VALUES (?,?,1) ON CONFLICT DO NOTHING",
        user,
        variant);
    db.update("UPDATE carts SET updated_at=now(),reminder_sent_at=NULL WHERE user_id=?", user);
    return items(user);
  }

  @PutMapping("/items/{variant}")
  @Transactional
  public Map<Long, Integer> update(
      @PathVariable long variant, @RequestBody Mutation request, Authentication auth) {
    long user = user(auth);
    lock(user);
    int quantity = request.quantity();
    if (quantity < 0 || quantity > 999) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    if (quantity == 0)
      db.update("DELETE FROM cart_items WHERE user_id=? AND variant_id=?", user, variant);
    else {
      if (db.queryForObject(
              "SELECT count(*) FROM cart_items WHERE user_id=? AND variant_id=?",
              Integer.class,
              user,
              variant)
          == 0) limitPositions(user);
      available(variant, quantity);
      db.update(
          "INSERT INTO cart_items(user_id,variant_id,quantity) VALUES (?,?,?) ON"
              + " CONFLICT(user_id,variant_id) DO UPDATE SET quantity=EXCLUDED.quantity",
          user,
          variant,
          quantity);
    }
    db.update("UPDATE carts SET updated_at=now(),reminder_sent_at=NULL WHERE user_id=?", user);
    return items(user);
  }

  private void limitPositions(long user) {
    Integer count =
        db.queryForObject("SELECT count(*) FROM cart_items WHERE user_id=?", Integer.class, user);
    if (count != null && count >= 100)
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Корзина заполнена");
  }

  private void available(long variant, int quantity) {
    Integer available =
        db.query(
            "SELECT v.on_hand-v.reserved FROM product_variants v JOIN products p ON"
                + " p.id=v.product_id WHERE v.id=? AND v.active AND p.status='PUBLISHED'",
            rs -> {
              return rs.next() ? rs.getInt(1) : null;
            },
            variant);
    if (available == null || quantity > available)
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Недостаточно товара");
  }
}
