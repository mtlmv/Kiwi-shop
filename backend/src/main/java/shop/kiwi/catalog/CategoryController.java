package shop.kiwi.catalog;
import org.springframework.web.bind.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.*;
@RestController
@RequestMapping("/api/v1/categories")
public class CategoryController {
 private final JdbcTemplate db;private final AttributeService attributes;
 public CategoryController(JdbcTemplate db,AttributeService attributes){this.db=db;this.attributes=attributes;}
 public record Category(long id,String name,List<AttributeService.Definition> attributes,Map<String,List<String>> available){}
 private Map<String,List<String>> available(long category){Map<String,List<String>> values=new LinkedHashMap<>();for(var d:attributes.definitions(category))values.put(d.id(),db.query("SELECT DISTINCT attributes->>? FROM products WHERE category_id=? AND status='PUBLISHED' AND jsonb_exists(attributes,?)",(rs,n)->rs.getString(1),d.id(),category,d.id()));return values;}
 @GetMapping public List<Category> list(){return db.query("SELECT id,name FROM categories ORDER BY position",(rs,n)->new Category(rs.getLong(1),rs.getString(2),attributes.definitions(rs.getLong(1)),available(rs.getLong(1))));}
}
