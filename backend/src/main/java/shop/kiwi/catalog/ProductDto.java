package shop.kiwi.catalog;
import java.util.List;
import java.util.Map;
public record ProductDto(long id, String name, String category, String type,
 String tone, String label, String imageUrl, List<String> images, Map<String,String> attributes, Map<String,String> attributeValues, List<VariantDto> variants) {
 public record VariantDto(long id, String sku, String color, long price, int available) {}
}
