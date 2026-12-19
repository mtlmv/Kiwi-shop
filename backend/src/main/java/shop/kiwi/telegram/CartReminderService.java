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
      List<Customer> due = db.query(
          "SELECT c.user_id,u.telegram_id,u.first_name FROM carts c JOIN users u ON u.id=c.user_id"
              + " WHERE c.reminder_sent_at IS NULL AND c.updated_at<=now()-interval '20 minutes'"
              + " AND u.bot_write_allowed AND u.cart_reminders_enabled"
              + " AND EXISTS (SELECT 1 FROM cart_items ci WHERE ci.user_id=c.user_id)"
              + " ORDER BY c.updated_at LIMIT 20 FOR UPDATE OF c SKIP LOCKED",
          (rs, row) -> new Customer(rs.getLong(1), rs.getLong(2), rs.getString(3)));
      bot.beginQueuedReplies();
      try {
        for (Customer customer : due) {
          List<CartItem> items = db.query(
              "SELECT p.name,v.color,ci.quantity,v.price,photo.telegram_file_id FROM cart_items ci"
                  + " JOIN product_variants v ON v.id=ci.variant_id"
                  + " JOIN products p ON p.id=v.product_id"
                  + " LEFT JOIN LATERAL (SELECT telegram_file_id FROM product_images"
                  + " WHERE product_id=p.id AND telegram_file_id IS NOT NULL"
                  + " AND (variant_id IS NULL OR variant_id=v.id)"
                  + " ORDER BY (variant_id=v.id) DESC NULLS LAST,position,id LIMIT 1) photo ON true"
                  + " WHERE ci.user_id=? AND v.active AND p.status='PUBLISHED'"
                  + " AND NOT EXISTS (SELECT 1 FROM orders o JOIN order_items oi ON oi.order_id=o.id"
                  + " JOIN carts c ON c.user_id=o.user_id WHERE o.user_id=ci.user_id"
                  + " AND o.created_at>=c.updated_at AND oi.variant_id=ci.variant_id)"
                  + " AND v.on_hand-v.reserved>=ci.quantity ORDER BY ci.variant_id LIMIT 100",
              (rs, row) -> new CartItem(rs.getString(1), rs.getString(2), rs.getInt(3),
                  rs.getLong(4), rs.getString(5)), customer.id());
          if (!items.isEmpty()) bot.sendCartReminder(customer.chat(), reminderText(customer.name(), items), miniAppUrl,
              items.stream().map(CartItem::photoFileId).filter(id -> id != null && !id.isBlank())
                  .findFirst().orElse(null));
          db.update("UPDATE carts SET reminder_sent_at=now() WHERE user_id=?", customer.id());
        }
      } finally {
        bot.endQueuedReplies();
      }
    });
  }

  private String reminderText(String name, List<CartItem> items) {
    StringBuilder text = new StringBuilder("🛒 ").append(name.isBlank() ? "Ваша" : name + ", ваша").append(" корзина ждёт!\n\nВы добавили:\n");
    long total = 0;
    int shown = 0;
    for (int i = 0; i < items.size(); i++) {
      CartItem item = items.get(i);
      total = Math.addExact(total, Math.multiplyExact(item.price(), item.quantity()));
      String line = "• " + item.name() + " · " + item.color() + " ×" + item.quantity() + "\n";
      if (shown < 8 && text.length() + line.length() <= 850) {
        text.append(line);
        shown++;
      }
    }
    if (items.size() > shown) text.append("…и ещё ").append(items.size() - shown).append(" товаров\n");
    text.append("\nНа сумму ").append(NumberFormat.getNumberInstance(Locale.forLanguageTag("ru-RU"))
        .format(java.math.BigDecimal.valueOf(total, 2))).append(" ₽.\n\nВернитесь в корзину, чтобы оформить заказ.");
    return text.toString();
  }

  private record Customer(long id, long chat, String name) {}
  private record CartItem(String name, String color, int quantity, long price, String photoFileId) {}
}
