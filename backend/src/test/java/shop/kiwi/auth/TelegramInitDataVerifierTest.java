package shop.kiwi.auth;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

class TelegramInitDataVerifierTest {
  private static final String TOKEN = "123456:test-token";
  private final TelegramInitDataVerifier verifier =
      new TelegramInitDataVerifier(TOKEN, new ObjectMapper());

  @Test
  void acceptsSignedUserAndRejectsTampering() throws Exception {
    String date = Long.toString(Instant.now().getEpochSecond());
    String user = "{\"id\":123,\"first_name\":\"Kiwi\"}";
    byte[] secret =
        hmac("WebAppData".getBytes(StandardCharsets.UTF_8), TOKEN.getBytes(StandardCharsets.UTF_8));
    String check = "auth_date=" + date + "\nuser=" + user;
    String hash = HexFormat.of().formatHex(hmac(secret, check.getBytes(StandardCharsets.UTF_8)));
    String data =
        "auth_date="
            + date
            + "&user="
            + URLEncoder.encode(user, StandardCharsets.UTF_8)
            + "&hash="
            + hash;
    assertEquals(123, verifier.verify(data).id());
    String signed = check.replace("\nuser=", "\nsignature=test-signature\nuser=");
    String signedHash = HexFormat.of().formatHex(hmac(secret, signed.getBytes(StandardCharsets.UTF_8)));
    String withSignature = data.replace(hash, signedHash) + "&signature=test-signature";
    assertEquals(123, verifier.verify(withSignature).id());
    assertThrows(IllegalArgumentException.class, () -> verifier.verify(withSignature + "x"));
    assertThrows(
        IllegalArgumentException.class, () -> verifier.verify(data.replace("Kiwi", "Other")));
    assertThrows(
        IllegalArgumentException.class,
        () -> verifier.verify(data + "&user=" + URLEncoder.encode(user, StandardCharsets.UTF_8)));
  }

  private byte[] hmac(byte[] key, byte[] input) throws Exception {
    Mac mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(key, "HmacSHA256"));
    return mac.doFinal(input);
  }
}
