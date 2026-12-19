package shop.kiwi.telegram;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

class S3StorageIntegrationTest {
  @Test
  @EnabledIfEnvironmentVariable(named = "S3_LOCAL_AUTO_SETUP", matches = "true")
  void writesAndReadsLocalObject() {
    S3Storage storage =
        new S3Storage(
            System.getenv("S3_BUCKET"),
            System.getenv("S3_REGION"),
            System.getenv("S3_ENDPOINT"),
            System.getenv("S3_ACCESS_KEY"),
            System.getenv("S3_SECRET_KEY"),
            true);
    storage.run(null);
    byte[] data = "kiwi-s3-check".getBytes(StandardCharsets.UTF_8);
    String key = "checks/" + UUID.randomUUID() + ".jpg";
    storage.put(key, data);
    assertArrayEquals(data, storage.get(key));
    storage.delete(key);
    storage.close();
  }
}
