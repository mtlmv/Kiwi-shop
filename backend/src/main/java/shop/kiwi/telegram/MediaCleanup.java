package shop.kiwi.telegram;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class MediaCleanup {
  private final JdbcTemplate db;
  private final S3Storage storage;
  private final TransactionTemplate tx;

  public MediaCleanup(JdbcTemplate db, S3Storage storage, PlatformTransactionManager tm) {
    this.db = db;
    this.storage = storage;
    tx = new TransactionTemplate(tm);
  }

  @Scheduled(fixedDelay = 10000)
  public void clean() {
    String key =
        tx.execute(
            status -> {
              var rows =
                  db.queryForList(
                      "SELECT storage_key FROM media_cleanup WHERE next_attempt_at<=now() AND"
                          + " (locked_until IS NULL OR locked_until<now()) ORDER BY next_attempt_at"
                          + " LIMIT 1 FOR UPDATE SKIP LOCKED",
                      String.class);
              if (rows.isEmpty()) return null;
              String selected = rows.getFirst();
              db.update(
                  "UPDATE media_cleanup SET locked_until=now()+interval '2"
                      + " minutes',attempts=least(attempts+1,1000000) WHERE storage_key=?",
                  selected);
              return selected;
            });
    if (key == null) return;
    try {
      Integer references =
          db.queryForObject(
              "SELECT count(*) FROM product_images WHERE storage_key=? OR card_key=? OR"
                  + " thumbnail_key=?",
              Integer.class,
              key,
              key,
              key);
      if (references != null && references > 0) {
        db.update("DELETE FROM media_cleanup WHERE storage_key=?", key);
        return;
      }
      if (!key.matches("products/[0-9]+/[a-fA-F0-9-]+-(large|card|thumb)\\.jpg"))
        throw new IllegalArgumentException("Invalid stored key");
      storage.delete(key);
      db.update("DELETE FROM media_cleanup WHERE storage_key=?", key);
    } catch (RuntimeException ex) {
      db.update(
          "UPDATE media_cleanup SET locked_until=NULL,next_attempt_at=now()+interval '1"
              + " hour',last_error='Storage deletion failed' WHERE storage_key=?",
          key);
    }
  }
}
