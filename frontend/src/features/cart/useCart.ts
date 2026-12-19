import { useEffect, useRef, useState } from 'react';
import {authenticatedFetch,hasSession} from '../../shared/telegram/auth';
export function useCart() {
 const [cart,setCart]=useState<Record<number,number>>(()=>{try{return JSON.parse(localStorage.getItem('kiwi-cart-guest')||'{}');}catch{return {};}});
 const cartRef=useRef(cart);cartRef.current=cart;
 const [pending,setPending]=useState<Record<number,boolean>>({}),[error,setError]=useState('');
 const busy=useRef(new Set<number>());
 const loading=useRef(hasSession());
 const [removed,setRemoved]=useState<Record<number,{quantity:number;until:number}>>({});
 useEffect(()=>{
  if(!hasSession()){
   if(window.Telegram?.WebApp?.initData)setError('Не удалось войти через Telegram. Корзина сохранится только на устройстве. Откройте магазин заново через /start.');
   return;
  }
  const controller=new AbortController();
  setCart({});
  void authenticatedFetch('/api/v1/cart',{signal:controller.signal})
   .then(response=>{if(!response.ok)throw new Error();return response.json();})
   .then(items=>{cartRef.current=items;setCart(items);setError('');})
   .catch(()=>{if(!controller.signal.aborted)setError('Не удалось загрузить корзину');})
   .finally(()=>{if(!controller.signal.aborted)loading.current=false;});
  return()=>controller.abort();
 },[]);
 useEffect(()=>{if(!hasSession())localStorage.setItem('kiwi-cart-guest',JSON.stringify(cart));},[cart]);
 useEffect(()=>{
  const deadlines=Object.values(removed).map(item=>item.until);
  if(!deadlines.length)return;
  const timer=setTimeout(()=>setRemoved(old=>Object.fromEntries(
   Object.entries(old).filter(([,item])=>item.until>Date.now())
  )),Math.max(0,Math.min(...deadlines)-Date.now()));
  return()=>clearTimeout(timer);
 },[removed]);
 async function change(id:number,quantity:number,max:number,ensure=false){
  if(loading.current){setError('Корзина загружается…');return;}
  if(busy.current.size)return;
  const n=Math.max(0,Math.min(max,Math.floor(quantity)));
  busy.current.add(id);setPending(old=>({...old,[id]:true}));setError('');
  try{
   let next:Record<number,number>;
   if(hasSession()){
    const response=await authenticatedFetch(`/api/v1/cart/items/${id}`,{method:ensure?'POST':'PUT',headers:{'Content-Type':'application/json'},body:JSON.stringify({quantity:n})});
    if(!response.ok)throw new Error('Не удалось изменить корзину. Проверьте наличие и повторите.');
    next=await response.json();
   }else{next={...cartRef.current};if(n)next[id]=ensure?next[id]||1:n;else delete next[id];}
   if(!n&&cartRef.current[id])setRemoved(old=>({...old,[id]:{quantity:cart[id],until:Date.now()+2500}}));
   if(n)setRemoved(old=>{const result={...old};delete result[id];return result;});
   cartRef.current=next;setCart(next);
  }catch(ex){setError(ex instanceof Error?ex.message:'Не удалось изменить корзину');}
  finally{busy.current.delete(id);setPending(old=>({...old,[id]:false}));}
 }
 function clearAfterOrder(){cartRef.current={};setCart({});setRemoved({});if(!hasSession())localStorage.removeItem('kiwi-cart-guest');}
 return {cart,removed,change,clearAfterOrder,pending,error};
}
