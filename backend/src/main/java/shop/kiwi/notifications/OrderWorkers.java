package shop.kiwi.notifications;
import org.springframework.stereotype.Component;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import shop.kiwi.orders.OrderService;
import shop.kiwi.telegram.TelegramBotClient;
import java.util.*;
@Component
public class OrderWorkers {
 private final OrderService orders;private final JdbcTemplate db;private final TelegramBotClient bot;private final TransactionTemplate tx;
 public OrderWorkers(OrderService orders,JdbcTemplate db,TelegramBotClient bot,PlatformTransactionManager tm){this.orders=orders;this.db=db;this.bot=bot;this.tx=new TransactionTemplate(tm);}
 @Scheduled(fixedDelay=30000) public void expire(){orders.expire();}
 // One row per claim (own lease), up to 20 per tick: one message per 5 s delayed staff alerts when several staff exist.
 @Scheduled(fixedDelay=5000) public void deliver(){for(int i=0;i<20;i++)if(!deliverOne())return;}
 private boolean deliverOne(){
  var row=tx.execute(status->{
   var rows=db.queryForList("SELECT id,recipient,payload->>'text' AS text FROM notification_outbox WHERE attempts<5 AND next_attempt_at<=now() AND (status IN ('PENDING','FAILED') OR (status='SENDING' AND locked_until<now())) ORDER BY id LIMIT 1 FOR UPDATE SKIP LOCKED");
   if(rows.isEmpty())return null;
   var selected=rows.getFirst();db.update("UPDATE notification_outbox SET status='SENDING',attempts=attempts+1,locked_until=now()+interval '2 minutes' WHERE id=?",selected.get("id"));return selected;
  });
  if(row==null)return false;
  try {bot.sendMessage(((Number)row.get("recipient")).longValue(),(String)row.get("text"),List.of());db.update("UPDATE notification_outbox SET status='SENT',locked_until=NULL,last_error=NULL WHERE id=?",row.get("id"));return true;}
  catch(RuntimeException ex){db.update("UPDATE notification_outbox SET status='FAILED',locked_until=NULL,next_attempt_at=now()+interval '1 minute',last_error='Telegram delivery failed' WHERE id=?",row.get("id"));return false;}
 }
}
