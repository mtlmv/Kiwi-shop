package shop.kiwi.telegram;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.UUID;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import org.springframework.stereotype.Service;

@Service
public class AdminPhotoService {
  private final TelegramBotClient bot;
  private final AdminCatalogService catalog;
  private final S3Storage storage;

  public AdminPhotoService(TelegramBotClient bot, AdminCatalogService catalog, S3Storage storage) {
    this.bot = bot;
    this.catalog = catalog;
    this.storage = storage;
  }

  private record Prepared(long product, String file, String original, String card, String thumb) {}

  private final ThreadLocal<Prepared> prepared = new ThreadLocal<>();

  public void clearPrepared() {
    prepared.remove();
  }

  public void prepare(long updateId, long productId, String fileId) {
    prepared.set(
        upload(
            productId,
            fileId,
            UUID.nameUUIDFromBytes(
                    ("telegram-photo-" + updateId)
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8))
                .toString()));
  }

  public void addPhoto(long productId, String fileId) {
    Prepared photo = prepared.get();
    if (photo == null || photo.product() != productId || !photo.file().equals(fileId))
      throw new IllegalStateException("Photo must be prepared before transaction");
    catalog.addPhoto(productId, fileId, photo.original(), photo.card(), photo.thumb());
  }

  private Prepared upload(long productId, String fileId, String photoId) {
    if (catalog.get(productId) == null) throw new IllegalArgumentException("Product not found");
    byte[] source = bot.downloadFile(fileId);
    if (source.length > 20_000_000) throw new IllegalArgumentException("Photo too large");
    try {
      BufferedImage image;
      try (var input =
          new javax.imageio.stream.MemoryCacheImageInputStream(
              new java.io.ByteArrayInputStream(source))) {
        var readers = ImageIO.getImageReaders(input);
        if (!readers.hasNext()) throw new IllegalArgumentException("Invalid image");
        var reader = readers.next();
        try {
          reader.setInput(input);
          int width = reader.getWidth(0), height = reader.getHeight(0);
          if (width < 1 || height < 1 || (long) width * height > 25_000_000)
            throw new IllegalArgumentException("Image dimensions too large");
          image = reader.read(0);
        } finally {
          reader.dispose();
        }
      }
      if (image == null) throw new IllegalArgumentException("Invalid image");
      String prefix = "products/" + productId + "/" + photoId;
      String original = prefix + "-large.jpg",
          card = prefix + "-card.jpg",
          thumb = prefix + "-thumb.jpg";
      storage.put(original, jpeg(image, 1200));
      storage.put(card, jpeg(image, 480));
      storage.put(thumb, jpeg(image, 96));
      return new Prepared(productId, fileId, original, card, thumb);
    } catch (Exception ex) {
      throw new IllegalStateException("Photo upload failed");
    }
  }

  private byte[] jpeg(BufferedImage source, int max) throws Exception {
    double ratio = Math.min(1.0, (double) max / Math.max(source.getWidth(), source.getHeight()));
    int w = Math.max(1, (int) Math.round(source.getWidth() * ratio)),
        h = Math.max(1, (int) Math.round(source.getHeight() * ratio));
    BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
    Graphics2D g = out.createGraphics();
    g.setColor(Color.WHITE);
    g.fillRect(0, 0, w, h);
    g.setRenderingHint(
        RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
    g.drawImage(source, 0, 0, w, h, null);
    g.dispose();
    var writer = ImageIO.getImageWritersByFormatName("jpeg").next();
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (var stream = ImageIO.createImageOutputStream(bytes)) {
      writer.setOutput(stream);
      ImageWriteParam params = writer.getDefaultWriteParam();
      params.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
      params.setCompressionQuality(0.82f);
      writer.write(null, new IIOImage(out, null, null), params);
    } finally {
      writer.dispose();
    }
    return bytes.toByteArray();
  }
}
