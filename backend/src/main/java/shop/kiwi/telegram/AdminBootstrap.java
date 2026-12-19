package shop.kiwi.telegram;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class AdminBootstrap implements ApplicationRunner {
  private final JdbcTemplate db;
  private final long adminId;

  public AdminBootstrap(JdbcTemplate db, @Value("${kiwi.admin-id:0}") long adminId) {
    this.db = db;
    this.adminId = adminId;
  }

  @Override
  public void run(ApplicationArguments args) {
    if (adminId > 0)
      db.update(
          "INSERT INTO staff(telegram_id,role,active) VALUES (?,'OWNER',true) ON"
              + " CONFLICT(telegram_id) DO UPDATE SET role='OWNER',active=true",
          adminId);
  }
}
