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
