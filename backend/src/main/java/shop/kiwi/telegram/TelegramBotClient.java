package shop.kiwi.telegram;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.web.client.HttpClientErrorException;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.net.URI;

@Component
public class TelegramBotClient {
  private final String token;
  private final RestClient rest = RestClient.create();
  private final ThreadLocal<Integer> editMessageId = new ThreadLocal<>();
  public void setEditTarget(int messageId) { editMessageId.set(messageId); }
  public void clearEditTarget() { editMessageId.remove(); }
  public TelegramBotClient(@Value("${kiwi.telegram.bot-token:}") String token) { this.token = token; }

  public record Button(String text, String callbackData) {}
  public static Button button(String text, String data) { return new Button(text, data); }

  public void sendMessage(long chatId, String text, List<List<Button>> rows) {
    Integer target=editMessageId.get();
    List<List<Button>> shown=new ArrayList<>(rows);
    if(target!=null && !rows.isEmpty()) {
      shown.add(List.of(button("↩ Назад","back"),button("⌂ Главное меню","menu")));
    }
    Map<String,Object> body=new LinkedHashMap<>();
    body.put("chat_id",chatId);
    body.put("text",text);
    if(!shown.isEmpty())body.put("reply_markup",Map.of("inline_keyboard",shown.stream().map(row->row.stream().map(b->Map.of("text",b.text(),"callback_data",b.callbackData())).toList()).toList()));
    if(target!=null){
      body.put("message_id",target);
      try{call("editMessageText",body);return;}
      catch(RuntimeException ignored){body.remove("message_id");}
    }
    call("sendMessage",body);
  }

  public void sendMiniAppButton(long chatId, String text, String url) {
    if (url == null || url.isBlank()) { sendMessage(chatId, text, List.of()); return; }
    call("sendMessage", Map.of("chat_id", chatId, "text", text, "reply_markup", Map.of("inline_keyboard",
        List.of(List.of(Map.of("text", "Открыть Kiwi", "web_app", Map.of("url", url)))))));
  }

  public void answerCallback(String callbackId) {
    if (callbackId != null && !callbackId.isBlank()) call("answerCallbackQuery", Map.of("callback_query_id", callbackId));
  }

  public void sendPhoto(long chatId, String fileId, String caption) {
    call("sendPhoto", Map.of("chat_id", chatId, "photo", fileId, "caption", caption));
  }

  public JsonNode getFile(String fileId) {
    return call("getFile", Map.of("file_id", fileId)).path("result");
  }

  public JsonNode getUpdates(long offset) {
    return call("getUpdates", Map.of("offset", offset, "timeout", 10, "allowed_updates", List.of("message", "callback_query"))).path("result");
  }

  public byte[] downloadFile(String fileId) {
    String path=getFile(fileId).path("file_path").asText("");
    if(path.isBlank()||!path.matches("[A-Za-z0-9_./-]+")||path.startsWith("/")||path.contains(".."))throw new IllegalStateException("Invalid Telegram file path");
    try {return rest.get().uri(URI.create("https://api.telegram.org/file/bot"+token+"/"+path)).retrieve().body(byte[].class);}
    catch(Exception ex){throw new IllegalStateException("Telegram file download failed");}
  }

  private JsonNode call(String method, Map<String, Object> body) {
    if (token.isBlank()) throw new IllegalStateException("Telegram bot token is not configured");
    try {
      JsonNode response = rest.post().uri("https://api.telegram.org/bot{token}/{method}", token, method)
          .contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(JsonNode.class);
      if (response == null || !response.path("ok").asBoolean()) throw new IllegalStateException();
      return response;
    } catch (HttpClientErrorException ex) {
      if(method.equals("editMessageText") && ex.getResponseBodyAsString().contains("message is not modified")) return JsonNodeFactory.instance.objectNode();
      throw new IllegalStateException("Telegram API request failed");
    } catch (Exception ex) {
      // The exception may contain a URL with the token. Never propagate it.
      throw new IllegalStateException("Telegram API request failed");
    }
  }
}
