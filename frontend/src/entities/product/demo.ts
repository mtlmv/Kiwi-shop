import type { Product } from './types';
const source: {id:number;name:string;category:string;price:number;type:string;tone:string;label:string;attributes?:Record<string,string>}[] = [
 {id:1,name:'Барсетка Urban',category:'Сумки',price:2490,type:'bag',tone:'tone-olive',label:'Новая коллекция',attributes:{'Материал':'Кожа','Цвет':'Черный','Стиль':'Повседневный'}},
 {id:2,name:'Часы Minimal',category:'Часы',price:3890,type:'watch',tone:'tone-dark',label:'Хит',attributes:{'Тип механизма':'Кварцевый','Тип индикации':'Стрелочный','Материал корпуса':'Сталь','Цвет':'Черный','Форма корпуса':'Круглая','Материал ремешка':'Силикон','Тип застежки':'Классическая'}},
 {id:3,name:'Сумка через плечо',category:'Сумки',price:3190,type:'sling',tone:'tone-green',label:'На каждый день',attributes:{'Материал':'Текстиль','Цвет':'Хаки','Стиль':'Спортивный'}},
 {id:4,name:'Часы Classic',category:'Часы',price:4290,type:'watch2',tone:'tone-black',label:'Классика',attributes:{'Тип механизма':'Механический','Тип индикации':'Стрелочный','Материал корпуса':'Сталь','Цвет':'Серебристый','Форма корпуса':'Круглая','Материал ремешка':'Кожа','Тип застежки':'Раскладная'}},
 {id:5,name:'Кошелёк Compact',category:'Аксессуары',price:1490,type:'wallet',tone:'tone-dark',label:'Компактный формат'},
 {id:6,name:'Ремень Basic',category:'Аксессуары',price:1190,type:'belt',tone:'tone-olive',label:'Базовая вещь'}
];
export const demoProducts: Product[] = source.map(p => ({ ...p, category: p.category === 'Сумки' ? 'Барсетки' : p.category, attributes: p.attributes as Record<string,string> || {}, variants: [{ id: p.id, sku: `DEMO-${p.id}`, color: p.attributes?.Цвет || 'Черный', price: p.price * 100, available: 10 }] }));
