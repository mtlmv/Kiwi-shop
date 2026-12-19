package shop.kiwi.catalog;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class CatalogRepository {
  private final JdbcTemplate db;
  private final ObjectMapper json;
  private final String imageBase;
  private final AttributeService attributeService;

  public CatalogRepository(
      JdbcTemplate db,
      ObjectMapper json,
      @Value("${kiwi.s3.public-base-url:}") String imageBase,
      AttributeService attributeService) {
    this.attributeService = attributeService;
    this.db = db;
    this.json = json;
    this.imageBase = imageBase;
  }

  public ProductDto findById(long id) {
    return findBatch(List.of(id), true).stream()
        .findFirst()
        .orElseThrow(
            () ->
                new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.NOT_FOUND));
  }

  public List<ProductDto> findPublished(int limit, int offset) {
    return findBatch(
        db.query(
            "SELECT id FROM products WHERE status='PUBLISHED' ORDER BY id LIMIT ? OFFSET ?",
            (r, n) -> r.getLong(1),
            Math.min(100, limit),
            Math.max(0, offset)),
        false);
  }

  public List<ProductDto> findBatch(List<Long> ids, boolean gallery) {
    if (ids.isEmpty()) return List.of();
    String marks = String.join(",", Collections.nCopies(ids.size(), "?"));
    Object[] args = ids.toArray();
    Map<Long, List<ProductDto.VariantDto>> variants = new HashMap<>();
    db.query(
        "SELECT id,product_id,sku,color,material,style,price,on_hand-reserved available FROM product_variants"
            + " WHERE active AND product_id IN ("
            + marks
            + ") ORDER BY id",
        (org.springframework.jdbc.core.RowCallbackHandler)
            r ->
                variants
                    .computeIfAbsent(r.getLong("product_id"), k -> new ArrayList<>())
                    .add(
                        new ProductDto.VariantDto(
                            r.getLong("id"),
                            r.getString("sku"),
                            r.getString("color"),
                            r.getString("material"),
                            r.getString("style"),
                            r.getLong("price"),
                            r.getInt("available"))),
        args);
    Map<Long, Map<String, Integer>> focus = new HashMap<>();
    Map<Long, List<String>> images = new HashMap<>();
    Map<Long, String> covers = new HashMap<>();
    String imageSql =
        gallery
            ? "SELECT product_id,storage_key,card_key,focus_y FROM product_images WHERE product_id"
                + " IN ("
                + marks
                + ") ORDER BY position,id"
            : "SELECT DISTINCT ON(product_id) product_id,storage_key,card_key,focus_y FROM"
                + " product_images WHERE product_id IN ("
                + marks
                + ") ORDER BY product_id,position,id";
    db.query(
        imageSql,
        (org.springframework.jdbc.core.RowCallbackHandler)
            r -> {
              long id = r.getLong("product_id");
              covers.putIfAbsent(id, url(r.getString("card_key")));
              var positions = focus.computeIfAbsent(id, k -> new HashMap<>());
              String card = url(r.getString("card_key")), large = url(r.getString("storage_key"));
              if (card != null) positions.put(card, r.getInt("focus_y"));
              if (large != null) positions.put(large, r.getInt("focus_y"));
              if (gallery)
                images
                    .computeIfAbsent(id, k -> new ArrayList<>())
                    .add(url(r.getString("storage_key")));
            },
        args);
    List<ProductDto> result =
        db.query(
            "SELECT p.*,c.name category FROM products p JOIN categories c ON c.id=p.category_id"
                + " WHERE p.status='PUBLISHED' AND p.id IN ("
                + marks
                + ")",
            (r, n) -> {
              long id = r.getLong("id");
              Map<String, String> values;
              try {
                values =
                    json.readValue(
                        r.getString("attributes"), new TypeReference<Map<String, String>>() {});
              } catch (Exception ex) {
                throw new IllegalStateException("Invalid attributes");
              }
              return new ProductDto(
                  id,
                  r.getString("name"),
                  r.getString("brand"),
                  r.getString("category"),
                  r.getString("artwork"),
                  r.getString("tone"),
                  r.getString("label"),
                  covers.get(id),
                  images.getOrDefault(id, List.of()),
                  attributeService.labels(r.getLong("category_id"), values),
                  values,
                  variants.getOrDefault(id, List.of()),
                  focus.getOrDefault(id, Map.of()));
            },
            args);
    Map<Long, ProductDto> byId = new HashMap<>();
    for (var p : result) if (!p.variants().isEmpty()) byId.put(p.id(), p);
    return ids.stream().map(byId::get).filter(Objects::nonNull).toList();
  }

  private String url(String key) {
    return key == null || imageBase.isBlank() ? null : imageBase.replaceAll("/+$", "") + "/" + key;
  }
}
