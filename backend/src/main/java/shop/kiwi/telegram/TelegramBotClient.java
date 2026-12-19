package shop.kiwi.telegram;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

@Component
public class TelegramBotClient {
  private final String token;
  private final org.springframework.jdbc.core.JdbcTemplate db;
  private final com.fasterxml.jackson.databind.ObjectMapper json;
  private final ThreadLocal<Boolean> queueMode = new ThreadLocal<>();

  public void beginQueuedReplies() {
    queueMode.set(true);
  }

  public void endQueuedReplies() {
    queueMode.remove();
  }

  private final RestClient rest;
  private final ThreadLocal<Integer> editMessageId = new ThreadLocal<>();

  public void setEditTarget(int messageId) {
    editMessageId.set(messageId);
  }

  public void clearEditTarget() {
    editMessageId.remove();
  }

  public TelegramBotClient(
      @Value("${kiwi.telegram.bot-token:}") String token,
      org.springframework.jdbc.core.JdbcTemplate db,
      com.fasterxml.jackson.databind.ObjectMapper json) {
    this.token = token;
    this.db = db;
    this.json = json;
    var factory = new org.springframework.http.client.SimpleClientHttpRequestFactory();
    factory.setConnectTimeout(5000);
    factory.setReadTimeout(15000);
    this.rest = RestClient.builder().requestFactory(factory).build();
  }

  public record Button(String text, String callbackData) {}

  public static Button button(String text, String data) {
    return new Button(text, data);
  }

  public void sendMessage(long chatId, String text, List<List<Button>> rows) {
    Integer target = editMessageId.get();
    List<List<Button>> shown = new ArrayList<>(rows);
    if (target != null && !rows.isEmpty()) {
      shown.add(List.of(button("↩ Назад", "back"), button("⌂ Главное меню", "menu")));
    }
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("chat_id", chatId);
    body.put("text", text);
    if (!shown.isEmpty())
      body.put(
          "reply_markup",
          Map.of(
              "inline_keyboard",
              shown.stream()
                  .map(
                      row ->
                          row.stream()
                              .map(b -> Map.of("text", b.text(), "callback_data", b.callbackData()))
                              .toList())
                  .toList()));
    if (target != null) {
      body.put("message_id", target);
      try {
        call("editMessageText", body);
        return;
      } catch (RuntimeException ignored) {
        body.remove("message_id");
      }
    }
    call("sendMessage", body);
  }

  public void sendMiniAppButton(long chatId, String text, String url) {
    if (url == null || url.isBlank()) {
      sendMessage(chatId, text, List.of());
      return;
    }
    call(
        "sendMessage",
        Map.of(
            "chat_id",
            chatId,
            "text",
            text,
            "reply_markup",
            Map.of(
                "inline_keyboard",
                List.of(List.of(Map.of("text", "Открыть Kiwi", "web_app", Map.of("url", url)))))));
  }

  @Value("${kiwi.telegram.mini-app-url:}")
  private String storeUrl;

  @Value("${kiwi.telegram.manager-username:}")
  private String manager;

  @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
  public void installStoreMenu() {
    if (token.isBlank() || storeUrl.isBlank()) return;
    beginQueuedReplies();
    try {
      setMiniAppMenu(0, storeUrl);
    } finally {
      endQueuedReplies();
    }
  }

  public void setMiniAppMenu(long chatId, String url) {
    if (url == null || url.isBlank()) return;
    Map<String, Object> body = new LinkedHashMap<>();
    if (chatId > 0) body.put("chat_id", chatId);
    body.put("menu_button", Map.of("type", "web_app", "text", "Каталог магазина",
        "web_app", Map.of("url", url)));
    call("setChatMenuButton", body);
  }

  public void sendCustomerWelcome(long chatId, String url, String managerUsername, boolean remindersEnabled) {
    if (url == null || url.isBlank()) {
      sendMessage(chatId, "Добро пожаловать в Kiwi!", List.of());
      return;
    }
    List<List<Map<String, Object>>> rows = new ArrayList<>();
    rows.add(List.of(Map.of("text", "🛍 Каталог магазина", "web_app", Map.of("url", url))));
    if (managerUsername != null && managerUsername.matches("[A-Za-z0-9_]{5,32}"))
      rows.add(List.of(Map.of("text", "💬 Написать менеджеру",
          "url", "https://t.me/" + managerUsername)));
    if (!remindersEnabled)
      rows.add(List.of(Map.of("text", "🔔 Включить напоминания о корзине",
          "callback_data", "cart_reminders_on")));
    call("sendMessage", Map.of("chat_id", chatId,
        "text", "👋 Добро пожаловать в Kiwi!\n\n"
            + "👜 Барсетки, часы и аксессуары\n"
            + "🚚 Доставка по городу, в пункты OZON и WB\n\n"
            + "Выберите товар и нажмите «Заказать» или соберите заказ в корзине. "
            + "Оплату согласуем по телефону.\n\n👇 Открыть каталог",
        "reply_markup", Map.of("inline_keyboard", rows)));
  }

  public void sendCartReminder(long chatId, String text, String url, String photoFileId) {
    if (url == null || url.isBlank()) return;
    String cartUrl = url + (url.contains("?") ? "&" : "?") + "cart=1";
    List<List<Map<String, Object>>> rows = new ArrayList<>();
    rows.add(List.of(Map.of("text", "🛒 Вернуться в корзину", "web_app", Map.of("url", cartUrl))));
    if (manager != null && manager.matches("@?[A-Za-z0-9_]{5,32}"))
      rows.add(List.of(Map.of("text", "💬 Написать менеджеру",
          "url", "https://t.me/" + manager.replaceFirst("^@", ""))));
    rows.add(List.of(Map.of("text", "🔕 Не напоминать о корзине", "callback_data", "cart_reminders_off")));
    Map<String, Object> markup = Map.of("inline_keyboard", rows);
    var body = new LinkedHashMap<String, Object>();
    body.put("chat_id", chatId);
    body.put("reply_markup", markup);
    if (Boolean.TRUE.equals(queueMode.get())) body.put("_cartReminder", true);
    boolean photo = photoFileId != null && !photoFileId.isBlank() && text.length() <= 1024;
    if (photo) body.put("photo", photoFileId);
    body.put(photo ? "caption" : "text", text);
    call(photo ? "sendPhoto" : "sendMessage", body);
  }

  public void answerCallback(String callbackId) {
    if (callbackId != null && !callbackId.isBlank())
      call("answerCallbackQuery", Map.of("callback_query_id", callbackId));
  }

  public void sendPhoto(long chatId, String fileId, String caption) {
    call("sendPhoto", Map.of("chat_id", chatId, "photo", fileId, "caption", caption));
  }

  public JsonNode getFile(String fileId) {
    return call("getFile", Map.of("file_id", fileId)).path("result");
  }

  public JsonNode getUpdates(long offset) {
    return call(
            "getUpdates",
            Map.of(
                "offset",
                offset,
                "timeout",
                10,
                "allowed_updates",
                List.of("message", "callback_query")))
        .path("result");
  }

  public byte[] downloadFile(String fileId) {
    JsonNode file = getFile(fileId);
    long size = file.path("file_size").asLong(-1);
    if (size < 0 || size > 20_000_000) throw new IllegalArgumentException("Invalid photo size");
    String path = file.path("file_path").asText("");
    if (path.isBlank()
        || !path.matches("[A-Za-z0-9_./-]+")
        || path.startsWith("/")
        || path.contains("..")) throw new IllegalStateException("Invalid Telegram file path");
    try {
      return rest.get()
          .uri(URI.create("https://api.telegram.org/file/bot" + token + "/" + path))
          .exchange(
              (request, response) -> {
                if (!response.getStatusCode().is2xxSuccessful())
                  throw new java.io.IOException("Download rejected");
                byte[] bytes = response.getBody().readNBytes(20_000_001);
                if (bytes.length > 20_000_000) throw new java.io.IOException("Photo too large");
                return bytes;
              });
    } catch (Exception ex) {
      throw new IllegalStateException("Telegram file download failed");
    }
  }

  @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 1000)
  public void sendQueuedReplies() {
    // Claim one message at a time (each with its own lease) but drain up to 20 per tick:
    // one message per second made every admin screen (answerCallback + reply) take 2+ seconds.
    for (int i = 0; i < 20; i++) if (!sendNextQueuedReply()) return;
  }

  private boolean sendNextQueuedReply() {
    var rows =
        db.query(
            "UPDATE telegram_outgoing SET"
                + " state='PROCESSING',attempts=attempts+1,lease_until=now()+interval '2 minutes'"
                + " WHERE id IN (SELECT id FROM telegram_outgoing WHERE (state='PENDING' AND"
                + " retry_at<=now()) OR (state='PROCESSING' AND lease_until<now()) ORDER BY id FOR"
                + " UPDATE SKIP LOCKED LIMIT 1) RETURNING id,method,body::text",
            (rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getString(3)});
    rows.sort(java.util.Comparator.comparingLong(row -> (Long) row[0]));
    for (var row : rows) {
      long id = (Long) row[0];
      String method = (String) row[1];
      try {
        Map<String, Object> body =
            json.readValue(
                (String) row[2],
                new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {});
        // An order, opt-out or cart edit can arrive while a message is waiting for retry.
        boolean reminder = Boolean.TRUE.equals(body.remove("_cartReminder"));
        try {
          if (!reminder || reminderStillValid(id, ((Number) body.get("chat_id")).longValue()))
            call(method, body);
        } catch (RuntimeException ex) {
          if (!method.equals("editMessageText")) throw ex;
          body.remove("message_id");
          call("sendMessage", body);
        }
        db.update(
            "UPDATE telegram_outgoing SET state='DONE',body='{}',lease_until=NULL WHERE id=?", id);
      } catch (Exception ex) {
        db.update(
            "UPDATE telegram_outgoing SET state=CASE WHEN attempts>=5 THEN 'FAILED' ELSE 'PENDING'"
                + " END,retry_at=now()+interval '30 seconds',lease_until=NULL WHERE id=?",
            id);
        org.slf4j.LoggerFactory.getLogger(getClass())
            .warn("Outgoing Telegram message {} retained after failure", id);
        return false;
      }
    }
    return !rows.isEmpty();
  }

  boolean reminderStillValid(long message, long chat) {
    return Boolean.TRUE.equals(db.queryForObject("""
        SELECT EXISTS (
          SELECT 1 FROM users u JOIN carts c ON c.user_id=u.id
          JOIN telegram_outgoing t ON t.id=?
          WHERE u.telegram_id=? AND u.bot_write_allowed AND u.cart_reminders_enabled
            AND c.reminder_sent_at=t.created_at
            AND EXISTS (SELECT 1 FROM cart_items ci WHERE ci.user_id=u.id)
            AND NOT EXISTS (SELECT 1 FROM orders o WHERE o.user_id=u.id AND o.created_at>=t.created_at)
        )
        """, Boolean.class, message, chat));
  }

  private JsonNode call(String method, Map<String, Object> body) {
    if (Boolean.TRUE.equals(queueMode.get())
        && java.util.Set.of("sendMessage", "editMessageText", "sendPhoto", "answerCallbackQuery", "setChatMenuButton")
            .contains(method)) {
      try {
        db.update(
            "INSERT INTO telegram_outgoing(method,body) VALUES (?,?::jsonb)",
            method,
            json.writeValueAsString(body));
      } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
        throw new IllegalStateException("Invalid outgoing message");
      }
      return JsonNodeFactory.instance.objectNode();
    }
    if (token.isBlank()) throw new IllegalStateException("Telegram bot token is not configured");
    try {
      // RestClient's default JSON converter may use a different Jackson major version than the
      // JsonNode used by this client. Read text first, then parse with our configured mapper.
      String raw =
          rest.post()
              .uri("https://api.telegram.org/bot{token}/{method}", token, method)
              .contentType(MediaType.APPLICATION_JSON)
              .body(body)
              .retrieve()
              .body(String.class);
      JsonNode response = raw == null ? null : json.readTree(raw);
      if (response == null || !response.path("ok").asBoolean()) throw new IllegalStateException();
      return response;
    } catch (HttpClientErrorException ex) {
      if (method.equals("editMessageText")
          && ex.getResponseBodyAsString().contains("message is not modified"))
        return JsonNodeFactory.instance.objectNode();
      org.slf4j.LoggerFactory.getLogger(getClass()).warn(
          "Telegram rejected {} with HTTP {}", method, ex.getStatusCode().value());
      throw new IllegalStateException("Telegram API request failed");
    } catch (Exception ex) {
      // The exception may contain a URL with the token. Never propagate it.
      throw new IllegalStateException("Telegram API request failed");
    }
  }
}
