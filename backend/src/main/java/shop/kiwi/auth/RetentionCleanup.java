package shop.kiwi.auth;

import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration
@EnableScheduling
public class RetentionCleanup {
  private final JdbcTemplate db;

  public RetentionCleanup(JdbcTemplate db) {
    this.db = db;
  }

  @Scheduled(
      fixedDelayString = "${kiwi.cleanup-delay-ms:3600000}",
      initialDelayString = "${kiwi.cleanup-delay-ms:3600000}")
  public void clean() {
    db.update(
        "DELETE FROM telegram_outgoing WHERE id IN (SELECT id FROM telegram_outgoing WHERE"
            + " state='DONE' AND created_at<now()-interval '7 days' LIMIT 10000)");
    // Bounded batches avoid a long write transaction after downtime.
    db.update(
        "DELETE FROM auth_sessions WHERE token_hash IN (SELECT token_hash FROM auth_sessions WHERE"
            + " expires_at<now() LIMIT 10000)");
    db.update(
        "DELETE FROM telegram_updates WHERE update_id IN (SELECT update_id FROM telegram_updates"
            + " WHERE state='DONE' AND processed_at<now()-interval '7 days' LIMIT 10000)");
    // FAILED rows keep the raw Telegram payload (names, usernames, messages): keep 30 days for
    // inspection, then drop.
    db.update(
        "DELETE FROM telegram_updates WHERE update_id IN (SELECT update_id FROM telegram_updates"
            + " WHERE state='FAILED' AND processed_at<now()-interval '30 days' LIMIT 10000)");
    db.update(
        "DELETE FROM telegram_outgoing WHERE id IN (SELECT id FROM telegram_outgoing WHERE"
            + " state='FAILED' AND created_at<now()-interval '30 days' LIMIT 10000)");
    db.update(
        "DELETE FROM notification_outbox WHERE id IN (SELECT id FROM notification_outbox WHERE"
            + " (status='SENT' OR attempts>=5) AND created_at<now()-interval '30 days' LIMIT"
            + " 10000)");
    db.update(
        "UPDATE orders SET guest_name=NULL,guest_phone=NULL WHERE id IN (SELECT id FROM orders"
            + " WHERE user_id IS NULL AND guest_phone IS NOT NULL AND status IN"
            + " ('COMPLETED','CANCELLED','EXPIRED') AND created_at<now()-interval '12 months'"
            + " LIMIT 10000)");
  }
}
