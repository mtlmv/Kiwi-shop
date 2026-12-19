package shop.kiwi.catalog;

import java.util.List;
import java.util.Map;

public record ProductDto(
    long id,
    String name,
    String brand,
    String category,
    String type,
    String tone,
    String label,
    String imageUrl,
    List<String> images,
    Map<String, String> attributes,
    Map<String, String> attributeValues,
    List<VariantDto> variants,
    Map<String, Integer> imageFocus) {
  public ProductDto(
      long id,
      String name,
      String category,
      String type,
      String tone,
      String label,
      String imageUrl,
      List<String> images,
      Map<String, String> attributes,
      Map<String, String> attributeValues,
      List<VariantDto> variants) {
    this(
        id,
        name,
        null,
        category,
        type,
        tone,
        label,
        imageUrl,
        images,
        attributes,
        attributeValues,
        variants,
        Map.of());
  }

  public record VariantDto(long id, String sku, String color, String material, String style,
      long price, int available) {}
}
