package shop.kiwi.telegram;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;
import java.util.List;
import java.util.Map;

import static shop.kiwi.telegram.TelegramBotClient.button;

@Service
public class AdminBotService {
  private static final List<String> COLORS=List.of("Черный","Синий","Коричневый","Хаки","Красный","Серебристый","Золотой");
  private final TelegramBotClient bot;
  private final AdminCatalogService catalog;
  private final BotDraftStore drafts;
  private final JdbcTemplate db;
  private final AdminPhotoService photos;
  private final AttributeBotService attributeBot;
  private final Map<Long,Deque<String>> history=new ConcurrentHashMap<>();
  private final Map<Long,String> current=new ConcurrentHashMap<>();

  public AdminBotService(TelegramBotClient bot,AdminCatalogService catalog,BotDraftStore drafts,JdbcTemplate db,AdminPhotoService photos,AttributeBotService attributeBot){this.attributeBot=attributeBot;
    this.bot=bot;this.catalog=catalog;this.drafts=drafts;this.db=db;this.photos=photos;
  }

  public void menu(long chat){
    history.remove(chat);current.put(chat,"menu");
    bot.sendMessage(chat,"Kiwi · Управление магазином",List.of(
      List.of(button("➕ Добавить товар","new"),button("📦 Товары","list:0")),
      List.of(button("📋 Заявки","orders"),button("📊 Остатки","stock"))));
  }

  public void callback(long admin,long chat,String data){
    if(data.equals("back")&&drafts.get(admin)!=null&&drafts.get(admin).step().equals("ATTRIBUTES")){attributeBot.callback(admin,chat,"ac:screen");return;}
    if(data.equals("back")){
      Deque<String> stack=history.computeIfAbsent(admin,k->new ArrayDeque<>());
      data=stack.isEmpty()?"menu":stack.pop();
    }else if(!data.equals("menu")){
      String previous=current.getOrDefault(admin,"menu");
      if(!previous.equals(data))history.computeIfAbsent(admin,k->new ArrayDeque<>()).push(previous);
    }
    try{handleCallback(admin,chat,data);current.put(admin,data);}
    catch(RuntimeException ex){bot.sendMessage(chat,"Действие не выполнено. Проверьте данные и повторите.",List.of(List.of(button("Меню","menu"))));}
  }

  private void handleCallback(long admin,long chat,String data){
    if(data.startsWith("ac:")){attributeBot.callback(admin,chat,data);return;}
    String[] parts=data.split(":");
    switch(parts[0]){
      case "menu"->{drafts.clear(admin);menu(chat);}
      case "new"->{drafts.clear(admin);categoryButtons(chat,"newcat");}
      case "newcat"->attributeBot.start(admin,chat,Long.parseLong(parts[1]),null);
      case "list"->list(chat,Integer.parseInt(parts[1]));
      case "p"->product(chat,Long.parseLong(parts[1]));
      case "full"->full(chat,Long.parseLong(parts[1]));
      case "edit"->edit(chat,Long.parseLong(parts[1]));
      case "field"->{ObjectNode draft=drafts.empty();draft.put("productId",Long.parseLong(parts[1]));draft.put("field",parts[2]);if(parts[2].equals("description")){menu(chat);return;}drafts.set(admin,"EDIT_TEXT",draft);prompt(chat,"Введите новое значение поля «"+fieldName(parts[2])+"».");}
      case "category"->categoryButtons(chat,"setcat:"+parts[1]);
      case "setcat"->{bot.sendMessage(chat,"Смена категории удалит несовместимые характеристики. Продолжить?",List.of(List.of(button("Подтвердить","confirmcat:"+parts[1]+":"+parts[2]),button("Отмена","p:"+parts[1]))));}
      case "confirmcat"->{attributeBot.changeCategory(Long.parseLong(parts[1]),Long.parseLong(parts[2]));product(chat,Long.parseLong(parts[1]));}
      case "variant"->variant(chat,Long.parseLong(parts[1]));
      case "vf"->{ObjectNode draft=drafts.empty();draft.put("variantId",Long.parseLong(parts[1]));draft.put("field",parts[2]);if(parts[2].equals("description")){menu(chat);return;}drafts.set(admin,"EDIT_VARIANT",draft);prompt(chat,"Введите новое значение. Для цены укажите рубли, для остатка — штуки.");}
      case "attrs"->{long id=Long.parseLong(parts[1]);Long category=db.queryForObject("SELECT category_id FROM products WHERE id=?",Long.class,id);attributeBot.start(admin,chat,category,id);}
      case "addv"->{ObjectNode draft=drafts.empty();draft.put("productId",Long.parseLong(parts[1]));drafts.set(admin,"ADD_VARIANT_COLOR",draft);colorButtons(chat);}
      case "color"->{BotDraftStore.Draft draft=drafts.get(admin);if(draft==null||!(draft.step().equals("ADD_VARIANT_COLOR")||draft.step().equals("NEW_COLOR")))throw new IllegalArgumentException();draft.data().put("color",COLORS.get(Integer.parseInt(parts[1])));boolean creating=draft.step().equals("NEW_COLOR");drafts.set(admin,creating?"NEW_SKU":"ADD_VARIANT_SKU",draft.data());prompt(chat,creating?"Введите артикул.":"Введите артикул нового варианта.");}
      case "images"->images(chat,Long.parseLong(parts[1]));
      case "addphoto"->{ObjectNode draft=drafts.empty();draft.put("productId",Long.parseLong(parts[1]));drafts.set(admin,"ADD_PHOTO",draft);prompt(chat,"Отправьте фотографию как фото Telegram. Можно отправить несколько по одной.");}
      case "showphoto"->{long imageId=Long.parseLong(parts[1]);AdminCatalogService.Product p=catalog.get(Long.parseLong(parts[2]));p.images().stream().filter(i->i.id()==imageId).findFirst().ifPresent(i->bot.sendPhoto(chat,i.fileId(),p.name()));}
      case "delphoto"->{catalog.removePhoto(Long.parseLong(parts[1]),Long.parseLong(parts[2]));images(chat,Long.parseLong(parts[2]));}
      case "publish"->{long id=Long.parseLong(parts[1]);AdminCatalogService.Product p=catalog.get(id);if(p.images().isEmpty()){bot.sendMessage(chat,"Добавьте хотя бы одно фото перед публикацией.",List.of(List.of(button("Фото","images:"+id))));return;}catalog.setStatus(id,"PUBLISHED");product(chat,id);}
      case "archive"->{long id=Long.parseLong(parts[1]);bot.sendMessage(chat,"Скрыть товар из каталога? История заявок сохранится.",List.of(List.of(button("Да, скрыть","confirmarchive:"+id),button("Назад","p:"+id))));}
      case "confirmarchive"->{long id=Long.parseLong(parts[1]);catalog.setStatus(id,"ARCHIVED");product(chat,id);}
      case "orders"->orders(chat);
      case "stock"->stock(chat);
      default->menu(chat);
    }
  }

  public void message(long admin,long chat,JsonNode message){
    BotDraftStore.Draft draft=drafts.get(admin);
    if(draft==null)return;
    if(draft.step().equals("NEW_DESCRIPTION")||draft.data().path("field").asText().equals("description")){drafts.clear(admin);menu(chat);return;}
    if(draft.step().equals("ADD_PHOTO")){
      JsonNode photosNode=message.path("photo");
      if(!photosNode.isArray()||photosNode.isEmpty()){prompt(chat,"Отправьте именно фото, не текст или файл.");return;}
      String fileId=photosNode.get(photosNode.size()-1).path("file_id").asText("");
      try{photos.addPhoto(draft.data().path("productId").asLong(),fileId);}
      catch(RuntimeException ex){bot.sendMessage(chat,"Фото не сохранено в хранилище. Проверьте настройки S3.",List.of(List.of(button("Меню","menu"))));return;}
      bot.sendMessage(chat,"Фото сохранено. Отправьте ещё одно или откройте товар.",List.of(List.of(button("Товар","p:"+draft.data().path("productId").asLong()),button("Готово","menu"))));
      return;
    }
    String text=message.path("text").asText("").trim();
    if(text.isBlank()||text.length()>2000){prompt(chat,"Введите текст до 2000 символов.");return;}
    try{handleText(admin,chat,draft,text);}catch(RuntimeException ex){prompt(chat,"Значение не принято. Проверьте формат и повторите.");}
  }

  private void handleText(long admin,long chat,BotDraftStore.Draft draft,String text){
    ObjectNode data=draft.data();
    switch(draft.step()){
      case "NEW_NAME"->{data.put("name",text);drafts.set(admin,"NEW_COLOR",data);colorButtons(chat);}
      case "NEW_COLOR"->{data.put("color",text);drafts.set(admin,"NEW_SKU",data);prompt(chat,"Введите артикул.");}
      case "NEW_SKU"->{data.put("sku",text);drafts.set(admin,"NEW_PRICE",data);prompt(chat,"Введите цену в рублях, например 2490.");}
      case "NEW_PRICE"->{data.put("price",price(text));drafts.set(admin,"NEW_STOCK",data);prompt(chat,"Введите количество на складе.");}
      case "NEW_STOCK"->{int stock=stockValue(text);long id=catalog.create(data.path("categoryId").asLong(),data.path("name").asText(),"",data.path("sku").asText(),data.path("color").asText(),data.path("price").asLong(),stock);db.update("UPDATE products SET attributes=?::jsonb WHERE id=?",data.path("attributes").toString(),id);drafts.clear(admin);bot.sendMessage(chat,"Черновик создан. Добавьте фото и опубликуйте товар.",List.of(List.of(button("Фото","addphoto:"+id),button("Товар","p:"+id))));}
      case "EDIT_TEXT"->{long id=data.path("productId").asLong();catalog.updateText(id,data.path("field").asText(),text);drafts.clear(admin);product(chat,id);}
      case "EDIT_VARIANT"->{long id=data.path("variantId").asLong();String field=data.path("field").asText();String value=field.equals("price")?Long.toString(price(text)):field.equals("stock")?Integer.toString(stockValue(text)):text;catalog.updateVariant(id,field,value,admin);drafts.clear(admin);variant(chat,id);}
      case "ADD_VARIANT_SKU"->{data.put("sku",text);drafts.set(admin,"ADD_VARIANT_PRICE",data);prompt(chat,"Введите цену в рублях.");}
      case "ADD_VARIANT_PRICE"->{data.put("price",price(text));drafts.set(admin,"ADD_VARIANT_STOCK",data);prompt(chat,"Введите количество на складе.");}
      case "ADD_VARIANT_STOCK"->{long id=catalog.addVariant(data.path("productId").asLong(),data.path("sku").asText(),data.path("color").asText(),data.path("price").asLong(),stockValue(text),admin);drafts.clear(admin);variant(chat,id);}
      default->menu(chat);
    }
  }

  private long price(String raw){
    String value=raw.replace(' ',' ').replace(" ","").replace(',','.');
    java.math.BigDecimal amount=new java.math.BigDecimal(value);
    if(amount.signum()<0||amount.compareTo(new java.math.BigDecimal("100000000"))>0)throw new IllegalArgumentException();
    return amount.movePointRight(2).longValueExact();
  }
  private int stockValue(String raw){int n=Integer.parseInt(raw);if(n<0||n>1000000)throw new IllegalArgumentException();return n;}
  private void prompt(long chat,String text){bot.sendMessage(chat,text,List.of(List.of(button("Отмена · Меню","menu"))));}
  private String fieldName(String field){return switch(field){case "name"->"Название";case "description"->"Описание";case "brand"->"Бренд";default->field;};}

  private void categoryButtons(long chat,String prefix){
    List<List<TelegramBotClient.Button>> rows=new ArrayList<>();
    for(AdminCatalogService.Category c:catalog.categories())rows.add(List.of(button(c.name(),prefix+":"+c.id())));
    rows.add(List.of(button("Назад","menu")));
    bot.sendMessage(chat,"Выберите категорию.",rows);
  }
  private void colorButtons(long chat){
    List<List<TelegramBotClient.Button>> rows=new ArrayList<>();
    for(int i=0;i<COLORS.size();i++)rows.add(List.of(button(COLORS.get(i),"color:"+i)));
    bot.sendMessage(chat,"Выберите цвет.",rows);
  }
  private void list(long chat,int offset){
    List<List<TelegramBotClient.Button>> rows=new ArrayList<>();
    for(AdminCatalogService.Product p:catalog.products(offset))rows.add(List.of(button(p.name()+" · "+p.status(),"p:"+p.id())));
    rows.add(List.of(button("Назад","menu"),button("Далее","list:"+(offset+8))));
    bot.sendMessage(chat,"Товары",rows);
  }
  private void product(long chat,long id){
    AdminCatalogService.Product p=catalog.get(id);
    if(p==null){bot.sendMessage(chat,"Товар не найден.",List.of(List.of(button("Товары","list:0"))));return;}
    bot.sendMessage(chat,p.name()+" · "+p.status()+"\n"+p.category()+"\nВариантов: "+p.variants().size()+", фото: "+p.images().size(),List.of(
      List.of(button("Полное описание","full:"+id),button("Редактировать","edit:"+id)),
      List.of(button("Фото","images:"+id),button("Атрибуты","attrs:"+id)),
      List.of(button("Добавить вариант","addv:"+id),button("Опубликовать","publish:"+id)),
      List.of(button("Скрыть товар","archive:"+id),button("Список","list:0"))));
  }
  private void full(long chat,long id){
    AdminCatalogService.Product p=catalog.get(id);if(p==null)return;
    StringBuilder text=new StringBuilder(p.name()+"\nКатегория: "+p.category()+"\nСтатус: "+p.status()+"\nБренд: "+(p.brand()==null?"—":p.brand())+"\nХарактеристики: "+attributeBot.labels(id)+"\n");
    for(AdminCatalogService.Variant v:p.variants())text.append("\n").append(v.color()).append(" · ").append(v.sku()).append(" · ").append(v.price()/100).append(" ₽ · остаток ").append(v.onHand()).append(" · резерв ").append(v.reserved());
    bot.sendMessage(chat,text.toString(),List.of(List.of(button("Товар","p:"+id))));
  }
  private void edit(long chat,long id){
    AdminCatalogService.Product p=catalog.get(id);if(p==null)return;
    List<List<TelegramBotClient.Button>> rows=new ArrayList<>();
    rows.add(List.of(button("Название","field:"+id+":name"),button("Характеристики","attrs:"+id)));
    rows.add(List.of(button("Бренд","field:"+id+":brand"),button("Категория","category:"+id)));
    for(AdminCatalogService.Variant v:p.variants())rows.add(List.of(button(v.color()+" · цена / остаток","variant:"+v.id())));
    rows.add(List.of(button("Фото","images:"+id),button("Назад","p:"+id)));
    bot.sendMessage(chat,"Что изменить?",rows);
  }
  private void variant(long chat,long id){
    AdminCatalogService.Variant v=db.query("SELECT id,sku,color,price,on_hand,reserved FROM product_variants WHERE id=?",rs->rs.next()?new AdminCatalogService.Variant(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getLong(4),rs.getInt(5),rs.getInt(6)):null,id);
    if(v==null)return;
    Long productId=db.queryForObject("SELECT product_id FROM product_variants WHERE id=?",Long.class,id);
    bot.sendMessage(chat,v.color()+" · "+v.sku()+"\nЦена: "+v.price()/100+" ₽\nНа складе: "+v.onHand()+"\nРезерв: "+v.reserved(),List.of(
      List.of(button("Цена","vf:"+id+":price"),button("Остаток","vf:"+id+":stock")),
      List.of(button("Артикул","vf:"+id+":sku"),button("Цвет","vf:"+id+":color")),
      List.of(button("Назад","p:"+productId))));
  }
  private void images(long chat,long id){
    AdminCatalogService.Product p=catalog.get(id);if(p==null)return;
    List<List<TelegramBotClient.Button>> rows=new ArrayList<>();
    for(int n=0;n<p.images().size();n++){AdminCatalogService.Image i=p.images().get(n);rows.add(List.of(button("Фото "+(n+1),"showphoto:"+i.id()+":"+id),button("Удалить фото "+(n+1),"delphoto:"+i.id()+":"+id)));}
    rows.add(List.of(button("Добавить / заменить","addphoto:"+id),button("Товар","p:"+id)));
    bot.sendMessage(chat,"Фотографии товара. Для замены добавьте новое фото, затем удалите старое.",rows);
  }
  private void orders(long chat){
    List<String> rows=db.query("SELECT number,status,total FROM orders ORDER BY created_at DESC LIMIT 10",(rs,n)->"K-"+rs.getLong(1)+" · "+rs.getString(2)+" · "+rs.getLong(3)/100+" ₽");
    bot.sendMessage(chat,rows.isEmpty()?"Заявок пока нет.":String.join("\n",rows),List.of(List.of(button("Меню","menu"))));
  }
  private void stock(long chat){
    List<String> rows=db.query("SELECT p.name,v.color,v.on_hand,v.reserved FROM product_variants v JOIN products p ON p.id=v.product_id ORDER BY p.id DESC LIMIT 30",(rs,n)->rs.getString(1)+" · "+rs.getString(2)+" · доступно "+(rs.getInt(3)-rs.getInt(4))+" / "+rs.getInt(3));
    bot.sendMessage(chat,rows.isEmpty()?"Товаров пока нет.":String.join("\n",rows),List.of(List.of(button("Меню","menu"))));
  }
}
