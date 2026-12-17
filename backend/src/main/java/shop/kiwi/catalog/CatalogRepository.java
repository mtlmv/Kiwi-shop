package shop.kiwi.catalog;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;
import java.util.*;
@Repository
public class CatalogRepository {
 private final JdbcTemplate db; private final ObjectMapper json; private final String imageBase; private final AttributeService attributeService;

 public CatalogRepository(JdbcTemplate db,ObjectMapper json,@Value("${kiwi.s3.public-base-url:}") String imageBase,AttributeService attributeService){this.attributeService=attributeService;this.db=db;this.json=json;this.imageBase=imageBase;}

 public ProductDto findById(long id){return findPublished(1,0,id).stream().findFirst().orElseThrow(()->new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND));}
 public List<ProductDto> findPublished(int limit,int offset){return findPublished(limit,offset,null);}
 private List<ProductDto> findPublished(int limit,int offset,Long productId){
  return db.query("SELECT p.*, c.name category FROM products p JOIN categories c ON c.id=p.category_id WHERE p.status='PUBLISHED' AND EXISTS (SELECT 1 FROM product_variants v WHERE v.product_id=p.id AND v.active) AND (?::bigint IS NULL OR p.id=?) ORDER BY p.id LIMIT ? OFFSET ?",(r,n)->{
   long id=r.getLong("id");
   Map<String,String> attributes;
   try{
    attributes=json.readValue(r.getString("attributes"),new TypeReference<Map<String,String>>(){});
    }catch
    (Exception e){
        throw new IllegalStateException("Invalid product attributes",e);
    }
   var variants=db.query("SELECT id,sku,color,price,on_hand-reserved available FROM product_variants WHERE product_id=? AND active ORDER BY id",(v,i)->new ProductDto.VariantDto(v.getLong("id"),v.getString("sku"),v.getString("color"),v.getLong("price"),v.getInt("available")),id);
   String key=db.query("SELECT card_key FROM product_images WHERE product_id=? ORDER BY position,id LIMIT 1",rs->rs.next()?rs.getString(1):null,id);
   String imageUrl=key==null||imageBase.isBlank()?null:imageBase.replaceAll("/+$","")+"/"+key;
   return new ProductDto(id,r.getString("name"),r.getString("category"),r.getString("artwork"),r.getString("tone"),r.getString("label"),imageUrl,db.query("SELECT coalesce(storage_key,card_key) FROM product_images WHERE product_id=? ORDER BY position,id",(im,i)->imageBase.isBlank()?null:imageBase.replaceAll("/+$","")+"/"+im.getString(1),id).stream().filter(Objects::nonNull).toList(),attributeService.labels(r.getLong("category_id"),attributes),attributes,variants);
  },productId,productId,limit,offset);
 }
}
