import type { Product } from '../../entities/product/types';
export async function getProducts(): Promise<Product[]> {
 if (import.meta.env.VITE_DEMO_MODE === 'true') return (await import('../../entities/product/demo')).demoProducts;
 const response=await fetch('/api/v1/products?limit=20');
 if(!response.ok)throw new Error('Не удалось загрузить каталог');
 return response.json();
}
