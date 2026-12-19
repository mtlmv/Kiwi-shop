package shop.kiwi.auth;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
  private final TelegramInitDataVerifier verifier;
  private final JdbcTemplate db;
  private final SecureRandom random = new SecureRandom();

  public AuthController(TelegramInitDataVerifier verifier, JdbcTemplate db) {
    this.verifier = verifier;
    this.db = db;
  }

  public record LoginRequest(String initData) {}

  public record LoginResponse(String token, long userId, String firstName, String expiresAt) {}

  @PostMapping("/telegram")
  @Transactional
  public LoginResponse login(@RequestBody LoginRequest request) {
    final TelegramInitDataVerifier.TelegramUser user;
    try {
      user = verifier.verify(request.initData());
    } catch (IllegalArgumentException ex) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid Telegram credentials");
    }
    Long userId =
        db.queryForObject(
            """
            INSERT INTO users(telegram_id, username, first_name, bot_write_allowed) VALUES (?, ?, ?, ?)
            ON CONFLICT (telegram_id) DO UPDATE SET username=EXCLUDED.username, first_name=EXCLUDED.first_name,
              bot_write_allowed=users.bot_write_allowed OR EXCLUDED.bot_write_allowed
            RETURNING id
            """,
            Long.class,
            user.id(),
            user.username(),
            user.firstName(), user.allowsWrite());
    // User upsert holds the row lock until commit, serializing the session cap.
    db.update(
        "DELETE FROM auth_sessions WHERE user_id=? AND (expires_at<now() OR token_hash IN (SELECT"
            + " token_hash FROM auth_sessions WHERE user_id=? ORDER BY expires_at DESC,token_hash"
            + " OFFSET 4))",
        userId,
        userId);
    byte[] tokenBytes = new byte[32];
    random.nextBytes(tokenBytes);
    String token = HexFormat.of().formatHex(tokenBytes);
    Instant expiry = Instant.now().plusSeconds(24 * 3600);
    try {
      byte[] tokenHash = MessageDigest.getInstance("SHA-256").digest(tokenBytes);
      db.update(
          "INSERT INTO auth_sessions(token_hash,user_id,expires_at) VALUES (?,?,?)",
          tokenHash,
          userId,
          java.sql.Timestamp.from(expiry));
    } catch (java.security.NoSuchAlgorithmException ex) {
      throw new IllegalStateException(ex);
    }
    return new LoginResponse(token, userId, user.firstName(), expiry.toString());
  }
}
