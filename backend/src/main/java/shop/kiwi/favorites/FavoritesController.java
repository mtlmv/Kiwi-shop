package shop.kiwi.favorites;

import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/favorites")
public class FavoritesController {
  private final JdbcTemplate db;

  public FavoritesController(JdbcTemplate db) {
    this.db = db;
  }

  private long user(Authentication a) {
    return ((Number) a.getPrincipal()).longValue();
  }

  @GetMapping
  public List<Long> list(Authentication a) {
    return db.query(
        "SELECT product_id FROM favorites WHERE user_id=? ORDER BY product_id",
        (r, n) -> r.getLong(1),
        user(a));
  }

  @PutMapping("/{id}")
  public void add(Authentication a, @PathVariable long id) {
    int n =
        db.update(
            "INSERT INTO favorites(user_id,product_id) SELECT ?,id FROM products WHERE id=? AND"
                + " status='PUBLISHED' ON CONFLICT DO NOTHING",
            user(a),
            id);
    if (n == 0
        && db.queryForObject(
                "SELECT count(*) FROM products WHERE id=? AND status='PUBLISHED'",
                Integer.class,
                id)
            == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
  }

  @DeleteMapping("/{id}")
  public void remove(Authentication a, @PathVariable long id) {
    db.update("DELETE FROM favorites WHERE user_id=? AND product_id=?", user(a), id);
  }
}
