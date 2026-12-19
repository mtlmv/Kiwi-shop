import { useEffect, useState } from 'react';
import type { Product } from '../entities/product/types';
import { getProducts } from '../shared/api/catalog';
import { initializeTelegram } from '../shared/telegram';
import { connectTelegram } from '../shared/telegram/auth';
import { StorePage } from '../pages/StorePage';
export function App(){
 const [products,setProducts]=useState<Product[]|null>(null),[error,setError]=useState('');
 async function load(){
  setError('');
  try {
   // A cart opened from a reminder must start with the Telegram session already available.
   const [items] = await Promise.all([getProducts(), connectTelegram().catch(() => null)]);
   setProducts(items);
  } catch {
   setError('Не удалось загрузить товары. Проверьте соединение.');
  }
 }
 useEffect(()=>{initializeTelegram();void load();},[]);
 if(!products)return <div className="loading-screen"><div className="wordmark">kiwi<span>.</span></div>{error&&<><p role="alert">{error}</p><button className="hero-cta" onClick={load}>Повторить</button></>}</div>;
 return <StorePage products={products}/>;
}
