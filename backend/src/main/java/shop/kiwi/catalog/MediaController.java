package shop.kiwi.catalog;

import java.util.concurrent.TimeUnit;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import shop.kiwi.telegram.S3Storage;

@RestController
public class MediaController {
  private final JdbcTemplate db;
  private final S3Storage storage;

  public MediaController(JdbcTemplate db, S3Storage storage) {
    this.db = db;
    this.storage = storage;
  }

  @GetMapping("/api/v1/media/products/{productId}/{name:.+}")
  public ResponseEntity<byte[]> image(@PathVariable long productId, @PathVariable String name) {
    if (productId <= 0 || !name.matches("[a-zA-Z0-9-]+-(card|thumb|large)\\.jpg"))
      throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    String key = "products/" + productId + "/" + name;
    Integer found =
        db.queryForObject(
            "SELECT count(*) FROM product_images i JOIN products p ON p.id=i.product_id WHERE"
                + " i.product_id=? AND p.status='PUBLISHED' AND (i.storage_key=? OR i.card_key=? OR"
                + " i.thumbnail_key=?)",
            Integer.class,
            productId,
            key,
            key,
            key);
    if (found == null || found == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    try {
      return ResponseEntity.ok()
          .contentType(MediaType.IMAGE_JPEG)
          .cacheControl(CacheControl.maxAge(365, TimeUnit.DAYS).cachePublic().immutable())
          .body(storage.get(key));
    } catch (RuntimeException ex) {
      throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
    }
  }
}
