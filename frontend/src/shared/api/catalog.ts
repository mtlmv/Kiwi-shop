import type { Product } from '../../entities/product/types';
export async function getProducts(): Promise<Product[]> {
 if (import.meta.env.VITE_DEMO_MODE === 'true') return (await import('../../entities/product/demo')).demoProducts;
 const products:Product[]=[];
 for(let offset=0;;offset+=100){
  const response=await fetch(`/api/v1/products?offset=${offset}`);
  if(!response.ok)throw new Error('Не удалось загрузить каталог');
  const page:Product[]=await response.json();products.push(...page);if(page.length<100)break;
 }
 return products;
}
