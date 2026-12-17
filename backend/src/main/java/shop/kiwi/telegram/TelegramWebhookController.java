package shop.kiwi.telegram;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

@RestController
@RequestMapping("/api/v1/telegram")
public class TelegramWebhookController {
  private final String secret, miniAppUrl;
  private final JdbcTemplate db;
  private final TelegramBotClient bot;
  private final AdminCatalogService catalog;
  private final AdminBotService admin;
  public TelegramWebhookController(@Value("${kiwi.telegram.webhook-secret:}") String secret,
      @Value("${kiwi.telegram.mini-app-url:}") String miniAppUrl,JdbcTemplate db,
      TelegramBotClient bot,AdminCatalogService catalog,AdminBotService admin){
    this.secret=secret;this.miniAppUrl=miniAppUrl;this.db=db;this.bot=bot;this.catalog=catalog;this.admin=admin;
  }
  @PostMapping("/webhook")
  @Transactional
  public void receive(@RequestHeader(value="X-Telegram-Bot-Api-Secret-Token",required=false) String supplied,@RequestBody JsonNode update){
    if(secret.isBlank()||supplied==null||!MessageDigest.isEqual(secret.getBytes(StandardCharsets.UTF_8),supplied.getBytes(StandardCharsets.UTF_8)))throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    process(update);
  }
  @Transactional
  public void process(JsonNode update){
    long updateId=update.path("update_id").asLong(-1);
    if(updateId<0)throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    if(db.update("INSERT INTO telegram_updates(update_id) VALUES (?) ON CONFLICT DO NOTHING",updateId)==0)return;
    JsonNode callback=update.path("callback_query");
    JsonNode message=callback.isMissingNode()?update.path("message"):callback.path("message");
    long chat=message.path("chat").path("id").asLong(0);
    long sender=(callback.isMissingNode()?message:callback).path("from").path("id").asLong(0);
    if(chat<=0||sender<=0||chat!=sender)return;
    if(!callback.isMissingNode()){
      bot.answerCallback(callback.path("id").asText());
      if(catalog.isAdmin(sender)){
        bot.setEditTarget(message.path("message_id").asInt());
        try{admin.callback(sender,chat,callback.path("data").asText(""));}
        finally{bot.clearEditTarget();}
      }
      return;
    }
    String command=message.path("text").asText("");
    if(command.equals("/start")||command.equals("/kiwi")){
      if(catalog.isAdmin(sender))admin.menu(chat);
      else bot.sendMiniAppButton(chat,"Добро пожаловать в Kiwi.",miniAppUrl);
    }else if(catalog.isAdmin(sender))admin.message(sender,chat,message);
  }
}
