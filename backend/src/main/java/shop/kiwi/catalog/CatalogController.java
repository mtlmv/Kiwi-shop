package shop.kiwi.catalog;

import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/products")
public class CatalogController {
  private final CatalogRepository catalog;
  private final JdbcTemplate db;

  public CatalogController(CatalogRepository catalog, JdbcTemplate db) {
    this.catalog = catalog;
    this.db = db;
  }

  @GetMapping("/variants")
  @Transactional(readOnly = true)
  public List<ProductDto> byVariants(@RequestParam List<Long> ids) {
    if (ids.isEmpty() || ids.size() > 100 || ids.stream().anyMatch(id -> id == null || id <= 0))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    String marks = String.join(",", Collections.nCopies(ids.size(), "?"));
    var products = db.query(
        "SELECT DISTINCT product_id FROM product_variants WHERE id IN (" + marks + ")",
        (rs, row) -> rs.getLong(1), ids.toArray());
    return catalog.findBatch(products, false);
  }

  @GetMapping
  @Transactional(readOnly = true)
  public List<ProductDto> list(
      @RequestParam(defaultValue = "100") int limit,
      @RequestParam(defaultValue = "0") int offset,
      @RequestParam(defaultValue = "") String category,
      @RequestParam(defaultValue = "") String query,
      @RequestParam(defaultValue = "0") long min,
      @RequestParam(defaultValue = "9223372036854775807") long max,
      @RequestParam Map<String, String> params) {
    if (query.length() > 120
        || category.length() > 80
        || offset < 0
        || offset > 100_000
        || min < 0
        || max < min)
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid catalog filters");
    List<Map.Entry<String, String>> filters =
        params.entrySet().stream().filter(e -> e.getKey().startsWith("attr.")).toList();
    if (filters.size() > 16
        || filters.stream()
            .anyMatch(
                e ->
                    e.getKey().length() > 69
                        || !e.getKey().substring(5).matches("[a-z][a-z0-9_]{0,63}")
                        || e.getValue().length() > 256
                        || !e.getValue().matches("[a-zA-Z0-9_,]+")))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid catalog filters");
    String escapedQuery = query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    StringBuilder sql =
        new StringBuilder(
            "SELECT p.id FROM products p JOIN categories c ON c.id=p.category_id WHERE"
                + " p.status='PUBLISHED' AND EXISTS(SELECT 1 FROM product_variants v WHERE"
                + " v.product_id=p.id AND v.active AND v.price BETWEEN ? AND ?)");
    List<Object> args = new ArrayList<>(List.of(min, max));
    if (!query.isBlank()) {
      sql.append(" AND p.name ILIKE ? ESCAPE '\\'");
      args.add("%" + escapedQuery + "%");
    }
    if (!category.isBlank() && !category.equals("Все")) {
      sql.append(" AND c.name=?");
      args.add(category);
    }
    for (var e : filters) {
      String field = e.getKey().substring(5);
      if (Set.of("color", "material", "style").contains(field)) {
        sql.append(" AND (p.attributes->>? = ANY(string_to_array(?,',')) OR EXISTS (SELECT 1"
            + " FROM product_variants v JOIN attribute_definitions d ON d.category_id=p.category_id"
            + " AND d.id=? CROSS JOIN LATERAL jsonb_array_elements(d.options) o WHERE"
            + " v.product_id=p.id AND v.active AND v." + field + "=o->>'name'"
            + " AND o->>'id'=ANY(string_to_array(?,','))))");
        args.add(field);
        args.add(e.getValue());
        args.add(field);
        args.add(e.getValue());
      } else {
        sql.append(" AND p.attributes->>? = ANY(string_to_array(?,','))");
        args.add(field);
        args.add(e.getValue());
      }
    }
    String sort = params.getOrDefault("sort", "default");
    if (!Set.of("default", "asc", "desc").contains(sort))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    if (!sort.equals("default"))
      sql.append(
          " ORDER BY (SELECT min(v.price) FROM product_variants v WHERE v.product_id=p.id AND"
              + " v.active) "
              + (sort.equals("asc") ? "ASC" : "DESC")
              + ",p.id");
    else sql.append(" ORDER BY p.id");
    sql.append(" LIMIT ? OFFSET ?");
    args.add(Math.max(1, Math.min(limit, 100)));
    args.add(offset);
    return catalog.findBatch(
        db.query(sql.toString(), (rs, n) -> rs.getLong(1), args.toArray()), false);
  }

  @GetMapping("/bounds")
  public Map<String, Long> bounds() {
    return db.query(
        "SELECT coalesce(max(v.price),0) FROM product_variants v JOIN products p ON"
            + " p.id=v.product_id WHERE v.active AND p.status='PUBLISHED'",
        r -> {
          r.next();
          return Map.of("max", r.getLong(1));
        });
  }

  @GetMapping("/{id}")
  public ProductDto get(@PathVariable long id) {
    return catalog.findById(id);
  }
}
