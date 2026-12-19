package shop.kiwi.catalog;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/categories")
public class CategoryController {
  private final JdbcTemplate db;
  private final AttributeService attributes;

  public CategoryController(JdbcTemplate db, AttributeService attributes) {
    this.db = db;
    this.attributes = attributes;
  }

  public record Category(
      long id,
      String name,
      List<AttributeService.Definition> attributes,
      Map<String, List<String>> available) {}

  @GetMapping
  public List<Category> list() {
    Map<Long, Map<String, List<String>>> available = new HashMap<>();
    db.query(
        "SELECT DISTINCT category_id,e.key,e.value FROM products p CROSS JOIN LATERAL"
            + " jsonb_each_text(p.attributes) e WHERE status='PUBLISHED'",
        (org.springframework.jdbc.core.RowCallbackHandler)
            r ->
                available
                    .computeIfAbsent(r.getLong(1), k -> new LinkedHashMap<>())
                    .computeIfAbsent(r.getString(2), k -> new ArrayList<>())
                    .add(r.getString(3)));
    db.query(
        "SELECT DISTINCT p.category_id,d.id,o->>'id' FROM product_variants v"
            + " JOIN products p ON p.id=v.product_id JOIN attribute_definitions d"
            + " ON d.category_id=p.category_id AND d.id IN ('color','material','style')"
            + " CROSS JOIN LATERAL jsonb_array_elements(d.options) o"
            + " WHERE p.status='PUBLISHED' AND v.active AND ((d.id='color' AND"
            + " v.color=o->>'name') OR (d.id='material' AND v.material=o->>'name')"
            + " OR (d.id='style' AND v.style=o->>'name'))",
        (org.springframework.jdbc.core.RowCallbackHandler)
            r -> {
              var values = available.computeIfAbsent(r.getLong(1), k -> new LinkedHashMap<>())
                  .computeIfAbsent(r.getString(2), k -> new ArrayList<>());
              if (!values.contains(r.getString(3))) values.add(r.getString(3));
            });
    return db.query(
        "SELECT id,name FROM categories ORDER BY position",
        (rs, n) ->
            new Category(
                rs.getLong(1),
                rs.getString(2),
                attributes.definitions(rs.getLong(1)),
                available.getOrDefault(rs.getLong(1), Map.of())));
  }
}
