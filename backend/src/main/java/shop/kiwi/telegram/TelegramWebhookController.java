package shop.kiwi.telegram;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/telegram")
public class TelegramWebhookController {
  private final String secret, miniAppUrl, managerUsername;
  private final JdbcTemplate db;
  private final TelegramBotClient bot;
  private final AdminCatalogService catalog;
  private final AdminBotService admin;
  private final AdminPhotoService photos;
  private final BotDraftStore drafts;
  private final org.springframework.transaction.support.TransactionTemplate transactions;
  private final com.fasterxml.jackson.databind.ObjectMapper json;
  // ReentrantLock, not synchronized: on Java 21 a virtual thread blocked on I/O inside synchronized
  // pins its carrier,
  // and with 2 vCPU two photo downloads would stall every HTTP request.
  private final java.util.concurrent.locks.ReentrantLock[] senderLocks =
      java.util.stream.IntStream.range(0, 64)
          .mapToObj(i -> new java.util.concurrent.locks.ReentrantLock())
          .toArray(java.util.concurrent.locks.ReentrantLock[]::new);

  public TelegramWebhookController(
      @Value("${kiwi.telegram.webhook-secret:}") String secret,
      @Value("${kiwi.telegram.mini-app-url:}") String miniAppUrl,
      @Value("${kiwi.telegram.manager-username:}") String managerUsername,
      JdbcTemplate db,
      TelegramBotClient bot,
      AdminCatalogService catalog,
      AdminBotService admin,
      org.springframework.transaction.PlatformTransactionManager manager,
      com.fasterxml.jackson.databind.ObjectMapper json,
      AdminPhotoService photos,
      BotDraftStore drafts) {
    this.photos = photos;
    this.drafts = drafts;
    this.secret = secret;
    this.miniAppUrl = miniAppUrl;
    this.managerUsername = managerUsername.replaceFirst("^@", "");
    this.db = db;
    this.bot = bot;
    this.catalog = catalog;
    this.admin = admin;
    this.json = json;
    this.transactions = new org.springframework.transaction.support.TransactionTemplate(manager);
  }

  @PostMapping("/webhook")
  public void receive(
      @RequestHeader(value = "X-Telegram-Bot-Api-Secret-Token", required = false) String supplied,
      @RequestBody JsonNode update) {
    if (secret.isBlank()
        || supplied == null
        || !MessageDigest.isEqual(
            secret.getBytes(StandardCharsets.UTF_8), supplied.getBytes(StandardCharsets.UTF_8)))
      throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    process(update);
  }

  public void process(JsonNode update) {
    long updateId = update.path("update_id").asLong(-1);
    if (updateId < 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    if (update.toString().length() > 262144)
      throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
    transactions.executeWithoutResult(
        tx ->
            db.update(
                "INSERT INTO telegram_updates(update_id,payload,state) VALUES"
                    + " (?,?::jsonb,'PENDING') ON CONFLICT DO NOTHING",
                updateId,
                update.toString()));
    dispatch(updateId, update);
  }

  private void dispatch(long updateId, JsonNode update) {
    JsonNode callback = update.path("callback_query");
    long sender =
        (callback.isMissingNode() ? update.path("message") : callback)
            .path("from")
            .path("id")
            .asLong();
    var lock = senderLocks[Math.floorMod(Long.hashCode(sender), senderLocks.length)];
    lock.lock();
    try {
      Boolean claimed =
          transactions.execute(
              tx ->
                  db.update(
                          "UPDATE telegram_updates SET"
                              + " state='PROCESSING',attempts=attempts+1,lease_until=now()+interval"
                              + " '10 minutes' WHERE update_id=? AND ((state='PENDING' AND"
                              + " retry_at<=now()) OR (state='PROCESSING' AND lease_until<now()))",
                          updateId)
                      == 1);
      if (!Boolean.TRUE.equals(claimed)) return;
      try {
        // Download and resize before opening the database transaction.
        JsonNode message = update.path("message");
        JsonNode images = message.path("photo");
        if (images.isArray()
            && !images.isEmpty()
            && message.path("chat").path("id").asLong() == sender
            && sender > 0
            && catalog.isAdmin(sender)) {
          var draft = drafts.get(sender);
          if (draft != null && draft.step().equals("ADD_PHOTO")) {
            // A rejected photo (size, format, S3) must reach the admin as a reply, not loop through
            // 5 retries
            // that re-download up to 20 MB each time. Without a prepared photo the handler replies
            // with an error.
            try {
              photos.prepare(
                  updateId,
                  draft.data().path("productId").asLong(),
                  images.get(images.size() - 1).path("file_id").asText());
            } catch (RuntimeException ex) {
              org.slf4j.LoggerFactory.getLogger(getClass())
                  .warn("Photo for update {} was not prepared", updateId);
            }
          }
        }
        bot.beginQueuedReplies();
        try {
          transactions.executeWithoutResult(
              tx -> {
                handle(update);
                db.update(
                    "UPDATE telegram_updates SET state='DONE',payload=NULL,lease_until=NULL WHERE"
                        + " update_id=?",
                    updateId);
              });
        } finally {
          bot.endQueuedReplies();
          photos.clearPrepared();
        }
      } catch (RuntimeException ex) {
        transactions.executeWithoutResult(
            tx ->
                db.update(
                    "UPDATE telegram_updates SET state=CASE WHEN attempts>=5 THEN 'FAILED' ELSE"
                        + " 'PENDING' END,retry_at=now()+interval '30 seconds',lease_until=NULL"
                        + " WHERE update_id=?",
                    updateId));
        // Safe operational signal, without Telegram payloads or credentials.
        org.slf4j.LoggerFactory.getLogger(getClass())
            .warn("Telegram update {} failed; retained for retry or inspection", updateId);
      }
    } finally {
      lock.unlock();
    }
  }

  @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 30000)
  public void retry() {
    var rows =
        db.query(
            "SELECT update_id,payload::text FROM telegram_updates WHERE payload IS NOT NULL AND"
                + " ((state='PENDING' AND retry_at<=now()) OR (state='PROCESSING' AND"
                + " lease_until<now())) ORDER BY update_id LIMIT 20",
            (rs, n) -> new Object[] {rs.getLong(1), rs.getString(2)});
    for (var row : rows)
      try {
        dispatch((Long) row[0], json.readTree((String) row[1]));
      } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
        // One corrupt row must not block the rest of the retry batch forever.
        db.update(
            "UPDATE telegram_updates SET state='FAILED',lease_until=NULL WHERE update_id=?",
            row[0]);
      }
  }

  private void handle(JsonNode update) {
    JsonNode callback = update.path("callback_query");
    JsonNode message = callback.isMissingNode() ? update.path("message") : callback.path("message");
    long chat = message.path("chat").path("id").asLong(0);
    long sender = (callback.isMissingNode() ? message : callback).path("from").path("id").asLong(0);
    if (chat <= 0 || sender <= 0 || chat != sender) return;
    if (!callback.isMissingNode()) {
      bot.answerCallback(callback.path("id").asText());
      String data = callback.path("data").asText("");
      if (data.equals("cart_reminders_off") || data.equals("cart_reminders_on")) {
        boolean enabled = data.equals("cart_reminders_on");
        db.update("UPDATE users SET cart_reminders_enabled=? WHERE telegram_id=?", enabled, sender);
        bot.sendMessage(chat, enabled ? "Напоминания о корзине включены."
            : "Напоминания о корзине отключены. Чтобы снова включить их, отправьте /reminders_on.",
            java.util.List.of());
        return;
      }
      if (catalog.isAdmin(sender)) {
        bot.setEditTarget(message.path("message_id").asInt());
        try {
          admin.callback(sender, chat, callback.path("data").asText(""));
        } finally {
          bot.clearEditTarget();
        }
      }
      return;
    }
    String command = message.path("text").asText("").strip().split("\\s+", 2)[0]
        .replaceFirst("@[A-Za-z0-9_]+$", "");
    if (command.equals("/start") || command.equals("/kiwi")) {
      boolean staff = catalog.isAdmin(sender);
      if (staff && command.equals("/kiwi")) {
        admin.menu(chat);
        return;
      }
      JsonNode profile = message.path("from");
      db.update("INSERT INTO users(telegram_id,username,first_name,bot_write_allowed)"
          + " VALUES (?,?,?,TRUE) ON CONFLICT(telegram_id) DO UPDATE SET"
          + " username=EXCLUDED.username,first_name=EXCLUDED.first_name,bot_write_allowed=TRUE",
          sender, profile.path("username").asText(null), profile.path("first_name").asText("Покупатель"));
      bot.setMiniAppMenu(chat, miniAppUrl);
      boolean remindersEnabled = Boolean.TRUE.equals(db.queryForObject(
          "SELECT cart_reminders_enabled FROM users WHERE telegram_id=?", Boolean.class, sender));
      bot.sendCustomerWelcome(chat, miniAppUrl, managerUsername, remindersEnabled);
      if (staff) admin.menu(chat);
    } else if (command.equals("/reminders_on") || command.equals("/reminders_off")) {
      boolean enabled = command.equals("/reminders_on");
      int changed = db.update("UPDATE users SET cart_reminders_enabled=? WHERE telegram_id=?",
          enabled, sender);
      if (changed > 0) bot.sendMessage(chat, enabled ? "Напоминания о корзине включены."
          : "Напоминания о корзине отключены.", java.util.List.of());
    } else if (catalog.isAdmin(sender)) admin.message(sender, chat, message);
  }
}
