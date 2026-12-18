package shop.kiwi.catalog;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.core.type.TypeReference;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.*;
@Service
public class AttributeService {
 private final Map<Long,List<Definition>> definitionCache=new java.util.concurrent.ConcurrentHashMap<>();
 public void invalidate(){definitionCache.clear();}
 private final JdbcTemplate db;private final ObjectMapper json;
 public AttributeService(JdbcTemplate db,ObjectMapper json){this.db=db;this.json=json;}
 public record Option(String id,String name){}
 public record Definition(String id,String name,String type,String unit,int position,boolean filterable,List<Option> options){}
 public List<Definition> definitions(long category){return definitionCache.computeIfAbsent(category,key->loadDefinitions(key));}
 private List<Definition> loadDefinitions(long category){return db.query("SELECT * FROM attribute_definitions WHERE category_id=? ORDER BY position",(rs,n)->{try{return new Definition(rs.getString("id"),rs.getString("name"),rs.getString("type"),rs.getString("unit"),rs.getInt("position"),rs.getBoolean("filterable"),json.readValue(rs.getString("options"),new TypeReference<List<Option>>(){}));}catch(Exception ex){throw new IllegalStateException("Invalid attribute definition");}},category);}
 public Map<String,String> labels(long category,Map<String,String> values){Map<String,String> result=new LinkedHashMap<>();for(var d:definitions(category))for(var o:d.options())if(o.id().equals(values.get(d.id())))result.put(d.name(),o.name());return result;}
 public void validate(long category,Map<String,String> values){for(var entry:values.entrySet()){var d=definitions(category).stream().filter(v->v.id().equals(entry.getKey())).findFirst().orElseThrow(()->new IllegalArgumentException("Неизвестная характеристика"));if(d.options().stream().noneMatch(o->o.id().equals(entry.getValue())))throw new IllegalArgumentException("Выберите значение из списка");}}
}
