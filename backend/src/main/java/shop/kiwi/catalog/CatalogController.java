package shop.kiwi.catalog;
import org.springframework.web.bind.annotation.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
@RestController
@RequestMapping("/api/v1/products")
public class CatalogController {
 private final CatalogRepository catalog;private final JdbcTemplate db;
 public CatalogController(CatalogRepository catalog,JdbcTemplate db){this.catalog=catalog;this.db=db;}
 @GetMapping @Transactional(readOnly=true)
 public List<ProductDto> list(@RequestParam(defaultValue="100") int limit,@RequestParam(defaultValue="0") int offset,@RequestParam(defaultValue="") String category,@RequestParam(defaultValue="") String query,@RequestParam(defaultValue="0") long min,@RequestParam(defaultValue="9223372036854775807") long max,@RequestParam Map<String,String> params){
  if(query.length()>120||category.length()>80||offset<0||offset>100_000||min<0||max<min)
    throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid catalog filters");
  List<Map.Entry<String,String>> filters=params.entrySet().stream().filter(e->e.getKey().startsWith("attr.")).toList();
  if(filters.size()>16||filters.stream().anyMatch(e->e.getKey().length()>69||!e.getKey().substring(5).matches("[a-z][a-z0-9_]{0,63}")||e.getValue().length()>256||!e.getValue().matches("[a-zA-Z0-9_,]+")))
    throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid catalog filters");
  String escapedQuery=query.replace("\\","\\\\").replace("%","\\%").replace("_","\\_");
  StringBuilder sql=new StringBuilder("SELECT p.id FROM products p JOIN categories c ON c.id=p.category_id WHERE p.status='PUBLISHED' AND p.name ILIKE ? ESCAPE '\\' AND EXISTS(SELECT 1 FROM product_variants v WHERE v.product_id=p.id AND v.active AND v.price BETWEEN ? AND ?)");
  List<Object> args=new ArrayList<>(List.of("%"+escapedQuery+"%",min,max));
  if(!category.isBlank()&&!category.equals("Все")){sql.append(" AND c.name=?");args.add(category);}
  for(var e:filters){sql.append(" AND p.attributes->>? = ANY(string_to_array(?,','))");args.add(e.getKey().substring(5));args.add(e.getValue());}
  sql.append(" ORDER BY p.id LIMIT ? OFFSET ?");args.add(Math.max(1,Math.min(limit,100)));args.add(offset);
  return db.query(sql.toString(),(rs,n)->catalog.findById(rs.getLong(1)),args.toArray());
 }
 @GetMapping("/{id}") public ProductDto get(@PathVariable long id){return catalog.findById(id);}
}
