package shop.kiwi.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class TelegramInitDataVerifier {
  private final String botToken;
  private final ObjectMapper json;

  public TelegramInitDataVerifier(
      @Value("${kiwi.telegram.bot-token:}") String botToken, ObjectMapper json) {
    this.botToken = botToken;
    this.json = json;
  }

  public TelegramUser verify(String initData) {
    if (botToken.isBlank() || initData == null || initData.isBlank() || initData.length() > 16384) {
      throw new IllegalArgumentException("Telegram authentication unavailable");
    }
    try {
      Map<String, String> fields = new TreeMap<>();
      for (String part : initData.split("&", -1)) {
        String[] pair = part.split("=", 2);
        if (pair.length != 2) throw new IllegalArgumentException("Malformed initData");
        String key = URLDecoder.decode(pair[0], StandardCharsets.UTF_8);
        String value = URLDecoder.decode(pair[1], StandardCharsets.UTF_8);
        if (fields.putIfAbsent(key, value) != null)
          throw new IllegalArgumentException("Duplicate initData field");
      }
      String hash = fields.remove("hash");
      // Bot-token HMAC covers signature when present. Only hash is omitted.
      if (hash == null || !hash.matches("[0-9a-fA-F]{64}"))
        throw new IllegalArgumentException("Invalid hash");
      String check =
          fields.entrySet().stream()
              .map(e -> e.getKey() + "=" + e.getValue())
              .collect(Collectors.joining("\n"));
      byte[] secret =
          hmac(
              "WebAppData".getBytes(StandardCharsets.UTF_8),
              botToken.getBytes(StandardCharsets.UTF_8));
      byte[] expected = hmac(secret, check.getBytes(StandardCharsets.UTF_8));
      byte[] supplied = java.util.HexFormat.of().parseHex(hash);
      if (!MessageDigest.isEqual(expected, supplied))
        throw new IllegalArgumentException("Invalid signature");
      long authDate = Long.parseLong(fields.getOrDefault("auth_date", "0"));
      long now = Instant.now().getEpochSecond();
      if (authDate > now + 60 || now - authDate > 3600)
        throw new IllegalArgumentException("Expired initData");
      JsonNode user = json.readTree(fields.getOrDefault("user", ""));
      long id = user.path("id").asLong(0);
      if (id <= 0) throw new IllegalArgumentException("Missing Telegram user");
      return new TelegramUser(
          id,
          user.path("username").isMissingNode() ? null : user.path("username").asText(),
          user.path("first_name").asText(""),
          user.path("allows_write_to_pm").asBoolean(false));
    } catch (IllegalArgumentException ex) {
      throw ex;
    } catch (Exception ex) {
      throw new IllegalArgumentException("Invalid Telegram initData", ex);
    }
  }

  private byte[] hmac(byte[] key, byte[] message) throws Exception {
    Mac mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(key, "HmacSHA256"));
    return mac.doFinal(message);
  }

  public record TelegramUser(long id, String username, String firstName, boolean allowsWrite) {}
}
