package shop.kiwi.telegram;

import java.text.NumberFormat;
import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class CartReminderService {
  private final JdbcTemplate db;
  private final TelegramBotClient bot;
  private final TransactionTemplate transactions;
  private final String miniAppUrl;

  public CartReminderService(JdbcTemplate db, TelegramBotClient bot,
      PlatformTransactionManager manager,
      @Value("${kiwi.telegram.mini-app-url:}") String miniAppUrl) {
    this.db = db;
    this.bot = bot;
    this.transactions = new TransactionTemplate(manager);
    this.miniAppUrl = miniAppUrl;
  }

  @Scheduled(fixedDelay = 30000)
  public void sendDueReminders() {
    if (miniAppUrl.isBlank()) return;
    transactions.executeWithoutResult(tx -> {
      List<long[]> due = db.query(
          "SELECT c.user_id,u.telegram_id FROM carts c JOIN users u ON u.id=c.user_id"
              + " WHERE c.reminder_sent_at IS NULL AND c.updated_at<=now()-interval '10 minutes'"
              + " AND u.bot_write_allowed AND u.cart_reminders_enabled"
              + " AND EXISTS (SELECT 1 FROM cart_items ci WHERE ci.user_id=c.user_id)"
              + " ORDER BY c.updated_at LIMIT 20 FOR UPDATE OF c SKIP LOCKED",
          (rs, row) -> new long[] {rs.getLong(1), rs.getLong(2)});
      bot.beginQueuedReplies();
      try {
        for (long[] customer : due) {
          List<CartItem> items = db.query(
              "SELECT p.name,v.color,ci.quantity,v.price,photo.telegram_file_id FROM cart_items ci"
                  + " JOIN product_variants v ON v.id=ci.variant_id"
                  + " JOIN products p ON p.id=v.product_id"
                  + " LEFT JOIN LATERAL (SELECT telegram_file_id FROM product_images"
                  + " WHERE product_id=p.id AND telegram_file_id IS NOT NULL"
                  + " AND (variant_id IS NULL OR variant_id=v.id)"
                  + " ORDER BY (variant_id=v.id) DESC,position,id LIMIT 1) photo ON true"
                  + " WHERE ci.user_id=? AND v.active AND p.status='PUBLISHED'"
                  + " AND v.on_hand-v.reserved>=ci.quantity ORDER BY ci.variant_id LIMIT 100",
              (rs, row) -> new CartItem(rs.getString(1), rs.getString(2), rs.getInt(3),
                  rs.getLong(4), rs.getString(5)), customer[0]);
          if (!items.isEmpty()) bot.sendCartReminder(customer[1], reminderText(items), miniAppUrl,
              items.stream().map(CartItem::photoFileId).filter(id -> id != null && !id.isBlank())
                  .findFirst().orElse(null));
          db.update("UPDATE carts SET reminder_sent_at=now() WHERE user_id=?", customer[0]);
        }
      } finally {
        bot.endQueuedReplies();
      }
    });
  }

  private String reminderText(List<CartItem> items) {
    StringBuilder text = new StringBuilder("🛒 Ваша корзина ждёт!\n\nВы добавили:\n");
    long total = 0;
    for (int i = 0; i < items.size(); i++) {
      CartItem item = items.get(i);
      total = Math.addExact(total, Math.multiplyExact(item.price(), item.quantity()));
      if (i < 8) text.append("• ").append(item.name()).append(" · ").append(item.color())
          .append(" ×").append(item.quantity()).append('\n');
    }
    if (items.size() > 8) text.append("…и ещё ").append(items.size() - 8).append(" товаров\n");
    text.append("\nНа сумму ").append(NumberFormat.getIntegerInstance(Locale.forLanguageTag("ru-RU"))
        .format(total / 100)).append(" ₽.\n\nВернитесь в корзину, чтобы оформить заказ.");
    return text.toString();
  }

  private record CartItem(String name, String color, int quantity, long price, String photoFileId) {}
}
