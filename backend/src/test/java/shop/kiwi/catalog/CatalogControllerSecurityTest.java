package shop.kiwi.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class CatalogControllerSecurityTest {
  private final CatalogController controller = new CatalogController(null, null);

  @Test
  void rejectsOversizedAnonymousSearchBeforeDatabaseAccess() {
    ResponseStatusException error =
        assertThrows(
            ResponseStatusException.class,
            () -> controller.list(100, 0, "", "x".repeat(121), 0, Long.MAX_VALUE, Map.of()));
    assertEquals(400, error.getStatusCode().value());
  }

  @Test
  void rejectsUnboundedAttributePredicatesBeforeDatabaseAccess() {
    Map<String, String> filters = new LinkedHashMap<>();
    for (int i = 0; i < 17; i++) filters.put("attr.field" + i, "1");
    ResponseStatusException error =
        assertThrows(
            ResponseStatusException.class,
            () -> controller.list(100, 0, "", "", 0, Long.MAX_VALUE, filters));
    assertEquals(400, error.getStatusCode().value());
  }
}
