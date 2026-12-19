package shop.kiwi.telegram;

import java.net.URI;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

@Component
public class S3Storage implements ApplicationRunner {
  private final String bucket, region, endpoint, accessKey, secretKey;
  private final boolean localAutoSetup;

  public S3Storage(
      @Value("${kiwi.s3.bucket:}") String bucket,
      @Value("${kiwi.s3.region:us-east-1}") String region,
      @Value("${kiwi.s3.endpoint:}") String endpoint,
      @Value("${kiwi.s3.access-key:}") String accessKey,
      @Value("${kiwi.s3.secret-key:}") String secretKey,
      @Value("${kiwi.s3.local-auto-setup:false}") boolean localAutoSetup) {
    this.bucket = bucket;
    this.region = region;
    this.endpoint = endpoint;
    this.accessKey = accessKey;
    this.secretKey = secretKey;
    this.localAutoSetup = localAutoSetup;
  }

  private S3Client sharedClient;

  private synchronized S3Client client() {
    if (sharedClient != null) return sharedClient;
    if (bucket.isBlank() || accessKey.isBlank() || secretKey.isBlank())
      throw new IllegalStateException("S3 is not configured");
    var builder =
        S3Client.builder()
            .region(Region.of(region))
            .credentialsProvider(
                StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey)));
    if (!endpoint.isBlank()) builder.endpointOverride(URI.create(endpoint)).forcePathStyle(true);
    return sharedClient =
        builder
            .overrideConfiguration(
                c ->
                    c.apiCallTimeout(java.time.Duration.ofSeconds(30))
                        .apiCallAttemptTimeout(java.time.Duration.ofSeconds(15)))
            .build();
  }

  @Override
  public void run(ApplicationArguments args) {
    if (!localAutoSetup) return;
    if (!endpoint.startsWith("http://127.0.0.1:") && !endpoint.startsWith("http://localhost:"))
      throw new IllegalStateException("Local S3 setup requires a loopback endpoint");
    {
      S3Client s3 = client();
      try {
        s3.headBucket(HeadBucketRequest.builder().bucket(bucket).build());
      } catch (NoSuchBucketException ex) {
        s3.createBucket(CreateBucketRequest.builder().bucket(bucket).build());
      }
    }
  }

  @jakarta.annotation.PreDestroy
  public synchronized void close() {
    if (sharedClient != null) sharedClient.close();
  }

  public void delete(String key) {
    client().deleteObject(b -> b.bucket(bucket).key(key));
  }

  public void put(String key, byte[] bytes) {
    {
      S3Client s3 = client();
      s3.putObject(
          PutObjectRequest.builder()
              .bucket(bucket)
              .key(key)
              .contentType("image/jpeg")
              .cacheControl("public, max-age=31536000, immutable")
              .build(),
          RequestBody.fromBytes(bytes));
    }
  }

  public byte[] get(String key) {
    {
      S3Client s3 = client();
      return s3.getObjectAsBytes(GetObjectRequest.builder().bucket(bucket).key(key).build())
          .asByteArray();
    }
  }
}
