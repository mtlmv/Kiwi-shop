package shop.kiwi.catalog;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class AttributeService {
  private final Map<Long, List<Definition>> definitionCache =
      new java.util.concurrent.ConcurrentHashMap<>();

  public void invalidate() {
    definitionCache.clear();
  }

  private final JdbcTemplate db;
  private final ObjectMapper json;

  public AttributeService(JdbcTemplate db, ObjectMapper json) {
    this.db = db;
    this.json = json;
  }

  public record Option(String id, String name) {}

  public record Definition(
      String id,
      String name,
      String type,
      String unit,
      int position,
      boolean filterable,
      List<Option> options) {}

  public List<Definition> definitions(long category) {
    return definitionCache.computeIfAbsent(category, key -> loadDefinitions(key));
  }

  @org.springframework.transaction.annotation.Transactional
  public void ensureOption(long category, String field, String label) {
    if (label == null || label.isBlank() || label.length() > 100) return;
    String raw = db.query(
        "SELECT options::text FROM attribute_definitions WHERE category_id=? AND id=? FOR UPDATE",
        rs -> rs.next() ? rs.getString(1) : null, category, field);
    if (raw == null) return;
    try {
      List<Option> options = new ArrayList<>(json.readValue(raw, new TypeReference<List<Option>>() {}));
      if (options.stream().anyMatch(option -> option.name().equalsIgnoreCase(label))) return;
      int next = options.stream().mapToInt(option -> Integer.parseInt(option.id())).max().orElse(0) + 1;
      options.add(new Option(Integer.toString(next), label));
      db.update("UPDATE attribute_definitions SET options=?::jsonb WHERE category_id=? AND id=?",
          json.writeValueAsString(options), category, field);
      invalidate();
    } catch (Exception ex) {
      throw new IllegalStateException("Invalid attribute options", ex);
    }
  }

  private List<Definition> loadDefinitions(long category) {
    return db.query(
        "SELECT * FROM attribute_definitions WHERE category_id=? ORDER BY position",
        (rs, n) -> {
          try {
            return new Definition(
                rs.getString("id"),
                rs.getString("name"),
                rs.getString("type"),
                rs.getString("unit"),
                rs.getInt("position"),
                rs.getBoolean("filterable"),
                json.readValue(rs.getString("options"), new TypeReference<List<Option>>() {}));
          } catch (Exception ex) {
            throw new IllegalStateException("Invalid attribute definition");
          }
        },
        category);
  }

  public Map<String, String> labels(long category, Map<String, String> values) {
    Map<String, String> result = new LinkedHashMap<>();
    for (var d : definitions(category))
      for (var o : d.options())
        if (o.id().equals(values.get(d.id()))) result.put(d.name(), o.name());
    return result;
  }

  public void validate(long category, Map<String, String> values) {
    for (var entry : values.entrySet()) {
      var d =
          definitions(category).stream()
              .filter(v -> v.id().equals(entry.getKey()))
              .findFirst()
              .orElseThrow(() -> new IllegalArgumentException("Неизвестная характеристика"));
      if (d.options().stream().noneMatch(o -> o.id().equals(entry.getValue())))
        throw new IllegalArgumentException("Выберите значение из списка");
    }
  }

  @org.springframework.transaction.annotation.Transactional
  public String accessoryType(long category, String label) {
    String name = label.trim().replaceAll("\\s+", " ");
    if (name.length() < 2 || name.length() > 40 || name.chars().anyMatch(Character::isISOControl))
      throw new IllegalArgumentException("Введите вид аксессуара от 2 до 40 символов");
    String raw = db.queryForObject(
        "SELECT options::text FROM attribute_definitions WHERE category_id=? AND id='item_type' FOR UPDATE",
        String.class, category);
    if (raw == null) throw new IllegalArgumentException("Категория не поддерживает виды аксессуаров");
    try {
      List<Option> current = json.readValue(raw, new TypeReference<List<Option>>() {});
      for (Option option : current)
        if (option.name().toLowerCase(Locale.ROOT).replace('ё', 'е')
            .equals(name.toLowerCase(Locale.ROOT).replace('ё', 'е'))) return option.id();
      String id = "custom_" + UUID.randomUUID().toString().replace("-", "");
      List<Option> updated = new ArrayList<>(current);
      updated.add(new Option(id, name));
      db.update("UPDATE attribute_definitions SET options=?::jsonb WHERE category_id=? AND id='item_type'",
          json.writeValueAsString(updated), category);
      invalidate();
      if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive())
        org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
            new org.springframework.transaction.support.TransactionSynchronization() {
              @Override public void afterCompletion(int status) { invalidate(); }
            });
      return id;
    } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
      throw new IllegalStateException("Invalid accessory definition", ex);
    }
  }
}
