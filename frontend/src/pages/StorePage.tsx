import {authenticatedFetch,hasSession} from '../shared/telegram/auth';
import {useTelegramBack} from '../shared/telegram/useBack';
import { ProductView } from './ProductView';
import { GuestCheckout } from './GuestCheckout';
import { useEffect,useRef } from 'react';
import searchIcon from '../shared/assets/search.png';
import cartIcon from '../shared/assets/cart.png';
import heartIcon from '../shared/assets/heart.png';
import filterIcon from '../shared/assets/filter.png';
import sortIcon from '../shared/assets/sort.png';
import { useState } from 'react';
import type { Product } from '../entities/product/types';
import { ProductCard } from '../entities/product/ProductCard';
import { useCart } from '../features/cart/useCart';
import { attributes as demoAttributes } from '../features/filters/schema';
import { BottomNav, type Tab } from '../widgets/BottomNav';
export function StorePage({products:initialProducts}:{products:Product[]}) {
 const [variantChoices,setVariantChoices]=useState<Record<number,number>>({});
 const [fresh,setFresh]=useState<Record<number,Product>>({});
 const products=Object.values<Product>({...Object.fromEntries(initialProducts.map(p=>[p.id,p])),...fresh}).map(p=>{const chosen=p.variants.find(v=>v.id===variantChoices[p.id])||p.variants.find(v=>v.available>0)||p.variants[0];return {...p,variants:[chosen,...p.variants.filter(v=>v.id!==chosen.id)]};});
 const [tab,setTab]=useState<Tab>(()=>new URLSearchParams(location.search).has('cart')?'cart':'catalog'),[category,setCategory]=useState('Все'),[query,setQuery]=useState(''),[sort,setSort]=useState('default'),[filters,setFilters]=useState(false),[sortOpen,setSortOpen]=useState(false),[favorites,setFavorites]=useState<number[]>(()=>{try{return JSON.parse(localStorage.getItem('kiwi-favorites-guest')||'[]');}catch{return [];}}),[options,setOptions]=useState<Record<string,string[]>>({});
 useTelegramBack(filters||sortOpen,10,()=>{setFilters(false);setSortOpen(false);});
 const [guestCheckout,setGuestCheckout]=useState(false);
 const [orderNotice,setOrderNotice]=useState(''),[orders,setOrders]=useState<{number:number;status:string;total:number;kind:string;delivery:string}[]>([]);
 useEffect(()=>{const load=()=>{if(hasSession())void authenticatedFetch('/api/v1/favorites').then(async r=>{if(r.ok)setFavorites(await r.json());});};load();window.addEventListener('kiwi-session',load);return()=>window.removeEventListener('kiwi-session',load);},[]);
 async function favorite(id:number){if(hasSession()){const r=await authenticatedFetch('/api/v1/favorites/'+id,{method:favorites.includes(id)?'DELETE':'PUT'});if(!r.ok){setOrderNotice('Не удалось изменить избранное');return;}}setFavorites(old=>{const next=old.includes(id)?old.filter(v=>v!==id):[...old,id];if(!hasSession())localStorage.setItem('kiwi-favorites-guest',JSON.stringify(next));return next;});}
 useEffect(()=>{if(!hasSession())return;if(tab==='favorites')favorites.forEach(id=>{if(!products.some(p=>p.id===id))void fetch('/api/v1/products/'+id).then(async r=>{if(r.ok){const p:Product=await r.json();setFresh(old=>({...old,[p.id]:p}));}});});},[tab,favorites]);
 useEffect(()=>{
  if(tab!=='cart')return;
  const load=()=>{
   let keys:string[]=[];
   try{keys=JSON.parse(localStorage.getItem('kiwi-guest-order-keys')||'[]');}catch{keys=[];}
   type OrderSummary={number:number;status:string;total:number;kind:string;delivery:string};
   const accountOrders:Promise<OrderSummary[]>=hasSession()
    ?authenticatedFetch('/api/v1/orders').then(r=>r.ok?r.json():[]).catch(()=>[])
    :Promise.resolve([]);
   const guestOrders=Promise.all(keys.slice(0,20).map(key=>fetch('/api/v1/orders/guest/'+encodeURIComponent(key))
    .then(r=>r.ok?r.json():null).catch(()=>null)));
   void Promise.all([accountOrders,guestOrders]).then(([account,guest])=>{
    const merged=new Map<number,OrderSummary>();
    for(const order of [...account,...guest.filter((value):value is OrderSummary=>value!==null)])merged.set(order.number,order);
    setOrders([...merged.values()].sort((a,b)=>b.number-a.number));
   });
  };
  load();window.addEventListener('kiwi-order-created',load);window.addEventListener('kiwi-session',load);
  return()=>{window.removeEventListener('kiwi-order-created',load);window.removeEventListener('kiwi-session',load);};
 },[tab]);
 function submitOrder(){if(count)setGuestCheckout(true);}
 const [selected,setSelected]=useState<number|null>(()=>{const value=new URLSearchParams(location.search).get('item');return value?Number(value):null;});
 const [viewed,setViewed]=useState<number[]>(()=>{try{return JSON.parse(localStorage.getItem('kiwi-viewed')||'[]');}catch{return [];}});
 function openProduct(id:number){history.pushState({},'',`?item=${id}`);setSelected(id);setViewed(old=>{const next=[id,...old.filter(v=>v!==id)].slice(0,30);localStorage.setItem('kiwi-viewed',JSON.stringify(next));return next;});}
 useEffect(()=>{const back=()=>setSelected(Number(new URLSearchParams(location.search).get('item'))||null);window.addEventListener('popstate',back);return()=>window.removeEventListener('popstate',back);},[]);
 const [definitions,setDefinitions]=useState<{name:string;available:Record<string,string[]>;attributes:{id:string;name:string;filterable:boolean;options:{id:string;name:string}[]}[]}[]>([]);
 const lastCatalogRequest=useRef('Все||0|9007199254740991|{}|0|default');
 const [filteredIds,setFilteredIds]=useState<number[]|null>(()=>initialProducts.map(p=>p.id));
 const watchFilters = new Set(['Цвет', 'Материал корпуса', 'Материал ремешка', 'Тип застежки']);
 const attributes=definitions.length?Object.fromEntries(definitions.map(c=>[c.name,Object.fromEntries(c.attributes.filter(a=>a.filterable && (c.name!=='Часы'||watchFilters.has(a.name))).map(a=>[a.name,a.options.filter(o=>(c.available[a.id]||[]).includes(o.id)).map(o=>o.name)]))])):demoAttributes;
 useEffect(()=>{if(import.meta.env.VITE_DEMO_MODE!=='true')void fetch('/api/v1/categories').then(r=>r.json()).then(setDefinitions).catch(()=>{});},[]);
 const [globalMax,setGlobalMax]=useState(0);
 useEffect(()=>{void fetch("/api/v1/products/bounds").then(r=>r.ok?r.json():null).then(v=>{if(v)setGlobalMax(v.max);}).catch(()=>{});},[]);
 const limit=Math.max(globalMax,0,...products.flatMap(p=>p.variants.map(v=>v.price)));
 const [range,setRange]=useState([0,Number.MAX_SAFE_INTEGER]);
 const [page,setPage]=useState(0),[more,setMore]=useState(true),[loadingPage,setLoadingPage]=useState(false);const sentinel=useRef<HTMLDivElement>(null);
 useEffect(()=>{setPage(0);setMore(true);},[category,query,range,options,sort]);
 useEffect(()=>{const el=sentinel.current;if(!el)return;const observer=new IntersectionObserver(entries=>{if(entries[0].isIntersecting&&more&&!loadingPage)setPage(n=>n+1);},{rootMargin:'300px'});observer.observe(el);return()=>observer.disconnect();},[more,loadingPage,tab]);
 const {cart,removed,change,clearAfterOrder,pending,error:cartError}=useCart();
 const cartIds=Object.keys(cart).join(',');
 const [missing,setMissing]=useState<number[]>([]);
 const [stockError,setStockError]=useState(false);
 const [checked,setChecked]=useState('');
 const demo=import.meta.env.VITE_DEMO_MODE==='true';
 useTelegramBack(guestCheckout,30,()=>setGuestCheckout(false));
 useEffect(()=>{
  if(demo)return;
  setChecked('');
  let controller:AbortController|undefined;
  const refresh=async()=>{
   if(document.hidden)return;
   controller?.abort();
   controller=new AbortController();
   const signal=controller.signal;
   try{
    if(!selected&&tab!=='cart'){
     const cards=Array.from(document.querySelectorAll<HTMLElement>('.card[data-variant]')).filter(card=>{
      const rect=card.getBoundingClientRect();
      return rect.bottom>=0&&rect.top<=window.innerHeight;
     }).slice(0,100);
     const visible=cards.map(card=>Number(card.dataset.variant));
     if(!visible.length)return;
     const response=await fetch('/api/v1/products/variants?ids='+visible.join(','),{signal,cache:'no-store'});
     if(!response.ok)return;
     const items:Product[]=await response.json();
     const found=new Set(items.map(item=>item.id));
     const absent=new Set(cards.map(card=>Number(card.dataset.product)).filter(id=>!found.has(id)));
     setFresh(old=>({...old,...Object.fromEntries(items.map(p=>[p.id,p]))}));
     if(absent.size)setFilteredIds(old=>old?.filter(id=>!absent.has(id))??null);
     return;
    }
    if(tab==='cart'&&cartIds){
     const response=await fetch('/api/v1/products/variants?ids='+cartIds,{signal,cache:'no-store'});
     if(!response.ok)throw new Error();
     const items:Product[]=await response.json();
     const found=new Set(items.flatMap(p=>p.variants.map(v=>v.id)));
     setMissing(cartIds.split(',').map(Number).filter(id=>!found.has(id)));
     setFresh(old=>({...old,...Object.fromEntries(items.map(p=>[p.id,{...old[p.id],...p,images:old[p.id]?.images??p.images}]))}));
     setChecked(cartIds);
     setStockError(false);
    }
    if(selected){
     const response=await fetch('/api/v1/products/'+selected,{signal,cache:'no-store'});
     if(response.status===404){setSelected(null);setFilteredIds(old=>old?.filter(id=>id!==selected)??null);return;}
     if(response.ok){
      const item:Product=await response.json();
      setFresh(old=>({...old,[item.id]:item}));
     }
    }
   }catch{if(!signal.aborted&&tab==='cart')setStockError(true);}
  };
  if(selected||tab==='cart')void refresh();
  const timer=window.setInterval(refresh,30000);
  document.addEventListener('visibilitychange',refresh);
  window.addEventListener('kiwi-order-created',refresh);
  window.addEventListener('kiwi-stock-change',refresh);
  return()=>{
   controller?.abort();
   clearInterval(timer);
   document.removeEventListener('visibilitychange',refresh);
   window.removeEventListener('kiwi-order-created',refresh);
   window.removeEventListener('kiwi-stock-change',refresh);
  };
 },[tab,cartIds,selected,demo]);
 const orderIndex=new Map(filteredIds?.map((id,index)=>[id,index]));
 const stock=new Map(products.flatMap(p=>p.variants.map(v=>[v.id,v.available] as const)));
 const unavailable=Object.entries(cart).some(([id,n])=>n>(stock.get(Number(id))??0)||missing.includes(Number(id)));
 const checking=!demo&&!!cartIds&&checked!==cartIds;
 const blocked=checking||stockError||unavailable||Object.values(pending).some(Boolean);
 const displayProducts=tab==='cart'?products.flatMap(p=>p.variants.filter(v=>cart[v.id]||removed[v.id]).map(v=>({...p,variants:[v],name:p.name+' · '+[v.color,v.material,v.style].filter(Boolean).join(' · ')}))):products;
 const shown=displayProducts.filter(p=>tab==='cart'?!!cart[p.variants[0].id]||!!removed[p.variants[0].id]:(tab!=='favorites'||favorites.includes(p.id))&&(tab==='favorites'||filteredIds===null||orderIndex.has(p.id))&&(category==='Все'||p.category===category)&&p.name.toLowerCase().includes(query.toLowerCase())&&p.variants.some(v=>v.price>=range[0]&&v.price<=range[1]&&Object.entries(options).every(([key,values])=>!values.length||values.includes((key==='Цвет'?v.color:key==='Материал'?v.material||p.attributes[key]:key==='Стиль'?v.style||p.attributes[key]:p.attributes[key])||'')))).sort((a,b)=>{if(tab==='catalog'&&filteredIds)return (orderIndex.get(a.id)??0)-(orderIndex.get(b.id)??0);const price=(p:Product)=>Math.min(...p.variants.map(v=>v.price));return sort==='asc'?price(a)-price(b):sort==='desc'?price(b)-price(a):0;});
 useEffect(()=>{
  if(import.meta.env.VITE_DEMO_MODE==='true')return;
  const signature=[category,query,range[0],range[1],JSON.stringify(options),page,sort].join('|');
  if(signature===lastCatalogRequest.current)return;
  const abort=new AbortController();
  const params=new URLSearchParams({category,query,min:String(range[0]),max:String(range[1]),sort});
  const defs=definitions.find(c=>c.name===category)?.attributes||[];
  for(const [name,values] of Object.entries(options)){const d=defs.find(v=>v.name===name);if(d&&values.length)params.set('attr.'+d.id,d.options.filter(o=>values.includes(o.name)).map(o=>o.id).join(','));}
  setLoadingPage(true);
  const timer=setTimeout(()=>void (async()=>{params.set('limit','20');params.set('offset',String(page*20));const response=await fetch('/api/v1/products?'+params,{signal:abort.signal});if(!response.ok)throw new Error();const items:Product[]=await response.json();lastCatalogRequest.current=signature;setFresh(old=>({...old,...Object.fromEntries(items.map(p=>[p.id,p]))}));setFilteredIds(old=>page?[...(old||[]),...items.map(p=>p.id)]:items.map(p=>p.id));setMore(items.length===20);})().catch(()=>{}).finally(()=>{if(!abort.signal.aborted)setLoadingPage(false);}),275);
  return()=>{clearTimeout(timer);abort.abort();};
 },[category,query,range,options,definitions,page,sort]);
 const count=Object.keys(cart).length,total=products.reduce((sum,p)=>sum+p.variants.reduce((n,v)=>n+v.price*(cart[v.id]||0),0),0);
 const selectedProduct=products.find(p=>p.id===selected);
 const currentVariant=selectedProduct?.variants[0]?.id;
 useEffect(()=>{
  if(selected&&currentVariant)setVariantChoices(old=>old[selected]===currentVariant?old:{...old,[selected]:currentVariant});
 },[selected,currentVariant]);
 const productOverlay=selectedProduct?<ProductView key={selectedProduct.id} onCart={()=>{history.pushState({},'',location.pathname);setSelected(null);setTab('cart');}} onVariant={id=>setVariantChoices(old=>({...old,[selectedProduct.id]:id}))} product={selectedProduct} products={products} viewed={viewed} favorite={favorites.includes(selectedProduct.id)} onFavorite={()=>void favorite(selectedProduct.id)} quantity={cart[selectedProduct.variants[0].id]||0} pending={!!pending[selectedProduct.variants[0].id]} cartError={cartError} onQuantity={n=>void change(selectedProduct.variants[0].id,n,selectedProduct.variants[0].available,n>0)} onOpen={openProduct} onClose={()=>{history.pushState({},'',location.pathname);setSelected(null);}}/>:null;
 return <><main className="phone"><header className="topbar"><button className="wordmark wordmark-button" aria-label="На главную" onClick={()=>{setTab('catalog');window.scrollTo({top:0,behavior:'smooth'});}}>kiwi<span>.</span></button><div className="top-actions"><button className="icon-btn" aria-label="Избранное" onClick={()=>setTab('favorites')}><img src={heartIcon} alt=""/></button><button className="icon-btn" aria-label="Корзина" onClick={()=>setTab('cart')}><img src={cartIcon} alt=""/>{count>0&&<span className="badge">{count}</span>}</button></div></header>{tab==='catalog'&&<section className="hero"><div><div className="eyebrow">Вещи на каждый день</div></div><div className="hero-foot"><button className="hero-cta" onClick={()=>document.getElementById('catalog')?.scrollIntoView({behavior:'smooth'})}>Смотреть каталог →</button></div></section>}<section id="catalog"><div className="section-head"><h2>{tab==='catalog'?'':tab==='favorites'?'Избранное':'Корзина'}</h2></div>{tab!=='cart'&&<><div className="catalog-toolbar"><div className="categories">{['Все','Барсетки','Часы','Аксессуары'].map(c=><button key={c} className={'chip '+(category===c?'active':'')} onClick={()=>{setCategory(c);setOptions({});}}>{c}</button>)}</div><button className="tool-btn filter-trigger" aria-label="Фильтр" onClick={()=>setFilters(true)}><img src={filterIcon} alt=""/></button><button className="tool-btn sort-trigger" aria-label="Сортировка" onClick={()=>setSortOpen(true)}><img src={sortIcon} alt=""/></button></div><label className="search"><img src={searchIcon} alt=""/><input aria-label="Поиск товаров" placeholder="Найти сумку, часы..." value={query} onChange={e=>setQuery(e.target.value)}/></label></>}{cartError&&<p role="alert">{cartError}</p>}<div className="grid">{shown.map((p,index)=><ProductCard priority={index<4} pending={!!pending[p.variants[0].id]} inCart={tab==='cart'} onCart={()=>void change(p.variants[0].id,0,p.variants[0].available)} onOpen={()=>{if(tab==='cart')setVariantChoices(old=>({...old,[p.id]:p.variants[0].id}));openProduct(p.id);}} key={p.variants[0].id} product={p} qty={cart[p.variants[0].id]||0} removed={tab==='cart'&&!!removed[p.variants[0].id]} favorite={favorites.includes(p.id)} onFavorite={()=>void favorite(p.id)} onChange={n=>void change(p.variants[0].id,n,p.variants[0].available,tab!=='cart')} onUndo={()=>change(p.variants[0].id,removed[p.variants[0].id]?.quantity||1,p.variants[0].available)}/>)}{!shown.length&&<p className="empty">{tab==='cart'?'Корзина пока пуста':'Товары не найдены'}{tab!=='cart'&&<button className="chip" onClick={()=>{setCategory('Все');setQuery('');setOptions({});setRange([0,Number.MAX_SAFE_INTEGER]);}}>Сбросить фильтры</button>}</p>}</div>{tab==='catalog'&&<div ref={sentinel} aria-hidden="true" style={{height:1}}/>}{tab==='cart'&&<div className="cart-summary"><div className="cart-total"><span>Итого</span><span>{(total/100).toLocaleString('ru-RU')} ₽</span></div>{count>0&&<p>{stockError?'Не удалось проверить наличие. Откройте корзину ещё раз.':checking?'Проверяем наличие…':unavailable?'Не хватает товара. Уменьшите количество или удалите недоступные позиции.':'Выберите доставку при оформлении.'}</p>}
 {missing.filter(id=>cart[id]&&!stock.has(id)).map(id=><button key={id} onClick={()=>change(id,0,0)}>Удалить недоступный товар №{id}</button>)}<button className="hero-cta" disabled={!count||blocked} onClick={()=>void submitOrder()}>Отправить корзину продавцу</button>{orderNotice&&<p role="status">{orderNotice}</p>}<h3>Мои заявки</h3>{orders.map(o=><p key={o.number}>K-{o.number} · {o.kind==='QUICK'?'Срочный заказ':'Заказ'} · {o.status} · {(o.total/100).toLocaleString("ru-RU")} ₽</p>)}</div>}</section><BottomNav tab={tab} onChange={setTab} count={count}/>{sortOpen&&<div className="modal-backdrop" onClick={()=>setSortOpen(false)}><section role="dialog" aria-modal="true" aria-label="Сортировка" className="sort-sheet" onClick={e=>e.stopPropagation()}>{[["default","По умолчанию"],["asc","Сначала дешёвые"],["desc","Сначала дорогие"]].map(([value,label])=><button key={value} className="sort-choice" onClick={()=>{setSort(value);setSortOpen(false)}}><span>{label}</span><span className={sort===value?"sort-radio selected":"sort-radio"}/></button>)}</section></div>}{filters&&<div className="modal-backdrop filter-backdrop" onClick={()=>setFilters(false)}><section role="dialog" aria-modal="true" aria-label="Фильтры" className="filter-sheet" onClick={e=>e.stopPropagation()}><div className="filter-head">Фильтры<button onClick={()=>setFilters(false)}>Закрыть</button></div><div className="filter-cats">{['Все','Барсетки','Часы','Аксессуары'].map(c=><button key={c} className={'chip '+(category===c?'active':'')} onClick={()=>{setCategory(c);setOptions({});}}>{c}</button>)}</div><div className="price-values"><span>От {range[0]/100} ₽</span><span>До {Math.min(range[1],limit)/100} ₽</span></div><div className="range-wrap"><div className="range-track"/>{[0,1].map(i=><input key={i} type="range" aria-label={i?'Цена до':'Цена от'} min="0" max={limit} step="100" value={Math.min(range[i],limit)} onChange={e=>{const n=Number(e.target.value);setRange(i?[Math.min(range[0],n),n]:[n,Math.max(range[1],n)]);}}/>)}</div>{Object.entries(attributes[category]||{}).map(([name,values])=><div key={name} className="filter-section"><h3>{name}</h3><div className="option-list">{values.map(value=><button key={value} disabled={value==='Скоро'} className={'option-chip '+(options[name]?.includes(value)?'selected':'')} onClick={()=>setOptions(old=>({...old,[name]:old[name]?.includes(value)?old[name].filter(v=>v!==value):[...(old[name]||[]),value]}))}>{value}</button>)}</div></div>)}<div className="filter-actions"><button className="chip" onClick={()=>{setCategory('Все');setOptions({});setRange([0,Number.MAX_SAFE_INTEGER]);}}>Сбросить</button><button className="hero-cta" onClick={()=>setFilters(false)}>Показать {shown.length} товаров</button></div></section></div>}</main>{productOverlay}{guestCheckout&&<GuestCheckout title="Оформить заказ" kind="CART" blocked={blocked} items={Object.entries(cart).map(([variantId,quantity])=>({variantId:Number(variantId),quantity}))} total={total} onClose={()=>setGuestCheckout(false)} onSuccess={number=>{clearAfterOrder();setGuestCheckout(false);setOrderNotice('Заявка K-'+number+' отправлена продавцу');}}/>}</>;
}
