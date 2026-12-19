package shop.kiwi.orders;

import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/orders")
public class OrderController {
  private final OrderService orders;

  public OrderController(OrderService orders) {
    this.orders = orders;
  }

  public record GuestItem(long variantId, int quantity) {}
  public record GuestOrder(String name, String phone, String kind, String delivery,
      String deliveryDetails, List<GuestItem> items) {}

  @PostMapping("/guest")
  public Map<String, Object> createGuest(
      @RequestBody GuestOrder request, @RequestHeader("Idempotency-Key") UUID key,
      Authentication authentication) {
    Long user = authentication != null && authentication.getPrincipal() instanceof Number number
        ? number.longValue() : null;
    return orders.createGuest(request, key, user);
  }

  @GetMapping("/guest/{key}")
  public Map<String, Object> guestStatus(@PathVariable UUID key) {
    return orders.guestStatus(key);
  }

  @PostMapping
  public Map<String, Object> create(
      Authentication auth, @RequestHeader("Idempotency-Key") UUID key) {
    return orders.create(((Number) auth.getPrincipal()).longValue(), key);
  }

  @GetMapping
  public List<Map<String, Object>> list(Authentication auth) {
    return orders.list(((Number) auth.getPrincipal()).longValue());
  }
}
