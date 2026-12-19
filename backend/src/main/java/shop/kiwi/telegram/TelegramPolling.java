package shop.kiwi.telegram;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

@Component
public class TelegramPolling implements SmartLifecycle {
  private final TelegramBotClient bot;
  private final TelegramWebhookController webhook;
  private final boolean enabled;
  private final String secret;
  private volatile boolean running;
  private Thread worker;

  public TelegramPolling(
      TelegramBotClient bot,
      TelegramWebhookController webhook,
      @Value("${kiwi.telegram.polling-enabled:false}") boolean enabled,
      @Value("${kiwi.telegram.webhook-secret:}") String secret) {
    this.bot = bot;
    this.webhook = webhook;
    this.enabled = enabled;
    this.secret = secret;
  }

  @Override
  public void start() {
    if (!enabled) return;
    if (secret.isBlank())
      throw new IllegalStateException("Telegram webhook secret is required for polling");
    running = true;
    worker = new Thread(this::poll, "kiwi-telegram-polling");
    worker.setDaemon(true);
    worker.start();
  }

  private void poll() {
    long offset = 0;
    while (running) {
      try {
        JsonNode updates = bot.getUpdates(offset);
        if (updates.isArray())
          for (JsonNode update : updates) {
            long id = update.path("update_id").asLong();
            try {
              webhook.receive(secret, update);
            } catch (RuntimeException ignored) {
              /* A bad update must not stop polling. */
            }
            offset = Math.max(offset, id + 1);
          }
      } catch (RuntimeException ignored) {
        try {
          Thread.sleep(3000);
        } catch (InterruptedException ex) {
          Thread.currentThread().interrupt();
          break;
        }
      }
    }
  }

  @Override
  public void stop() {
    running = false;
    if (worker != null) worker.interrupt();
  }

  @Override
  public boolean isRunning() {
    return running;
  }

  @Override
  public int getPhase() {
    return Integer.MAX_VALUE;
  }
}
