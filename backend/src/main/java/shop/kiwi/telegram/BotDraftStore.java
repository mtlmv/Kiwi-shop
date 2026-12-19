package shop.kiwi.telegram;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class BotDraftStore {
  private final JdbcTemplate db;
  private final ObjectMapper json;

  public BotDraftStore(JdbcTemplate db, ObjectMapper json) {
    this.db = db;
    this.json = json;
  }

  public record Draft(String step, ObjectNode data) {}

  public Draft get(long adminId) {
    return db.query(
        "SELECT step,data::text FROM bot_drafts WHERE telegram_id=?",
        rs -> {
          if (!rs.next()) return null;
          try {
            return new Draft(rs.getString(1), (ObjectNode) json.readTree(rs.getString(2)));
          } catch (Exception ex) {
            throw new IllegalStateException("Invalid bot draft", ex);
          }
        },
        adminId);
  }

  public void set(long adminId, String step, ObjectNode data) {
    db.update(
        "INSERT INTO bot_drafts(telegram_id,step,data) VALUES (?,?,?::jsonb) ON"
            + " CONFLICT(telegram_id) DO UPDATE SET"
            + " step=EXCLUDED.step,data=EXCLUDED.data,updated_at=now()",
        adminId,
        step,
        data.toString());
  }

  public ObjectNode empty() {
    return json.createObjectNode();
  }

  public void clear(long adminId) {
    db.update("DELETE FROM bot_drafts WHERE telegram_id=?", adminId);
  }
}
