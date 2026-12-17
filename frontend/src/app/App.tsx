import { useEffect, useState } from 'react';
import type { Product } from '../entities/product/types';
import { getProducts } from '../shared/api/catalog';
import { initializeTelegram } from '../shared/telegram';
import { connectTelegram } from '../shared/telegram/auth';
import { StorePage } from '../pages/StorePage';
export function App(){
 const [products,setProducts]=useState<Product[]|null>(null),[error,setError]=useState('');
 function load(){setError('');getProducts().then(setProducts).catch(()=>setError('Не удалось загрузить товары. Проверьте соединение.'));}
 useEffect(()=>{initializeTelegram();void connectTelegram().catch(console.error);load();},[]);
 if(!products)return <div className="loading-screen"><div className="wordmark">kiwi<span>.</span></div>{error&&<><p role="alert">{error}</p><button className="hero-cta" onClick={load}>Повторить</button></>}</div>;
 return <StorePage products={products}/>;
}
