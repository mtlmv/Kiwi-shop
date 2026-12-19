package shop.kiwi.inventory;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InventoryService {
  private final JdbcTemplate db;

  public InventoryService(JdbcTemplate db) {
    this.db = db;
  }

  /**
   * Caller must lock variants in ascending id order and record the order/audit in the same
   * transaction.
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public void reserve(long variantId, int quantity) {
    if (quantity < 1) throw new IllegalArgumentException("Quantity must be positive");
    int changed =
        db.update(
            "UPDATE product_variants SET reserved=reserved+?,version=version+1 WHERE id=? AND"
                + " active AND on_hand-reserved>=?",
            quantity,
            variantId,
            quantity);
    if (changed != 1) throw new IllegalStateException("Insufficient inventory");
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void release(long variantId, int quantity) {
    if (quantity < 1) throw new IllegalArgumentException("Quantity must be positive");
    if (db.update(
            "UPDATE product_variants SET reserved=reserved-?,version=version+1 WHERE id=? AND"
                + " reserved>=?",
            quantity,
            variantId,
            quantity)
        != 1) throw new IllegalStateException("Reservation mismatch");
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void complete(long variantId, int quantity) {
    if (quantity < 1) throw new IllegalArgumentException("Quantity must be positive");
    if (db.update(
            "UPDATE product_variants SET reserved=reserved-?,on_hand=on_hand-?,version=version+1"
                + " WHERE id=? AND reserved>=?",
            quantity,
            quantity,
            variantId,
            quantity)
        != 1) throw new IllegalStateException("Reservation mismatch");
  }
}
