import { useState } from 'react';
import './order-history.css';

type Item = {
  variantId: number;
  name: string;
  color: string;
  material: string;
  style: string;
  unitPrice: number;
  quantity: number;
  imageUrl: string | null;
};

export type OrderSummary = {
  number: number;
  status: string;
  total: number;
  kind: string;
  items: Item[];
};

const statuses: Record<string, string> = {
  NEW: 'Новая', CONFIRMED: 'Подтверждена', COMPLETED: 'Выполнена',
  CANCELLED: 'Отменена', EXPIRED: 'Резерв истёк',
};
const price = (amount: number) => (amount / 100).toLocaleString('ru-RU') + ' ₽';

function OrderCard({ item }: { item: Item }) {
  const [failed, setFailed] = useState(false);
  return <article className="card">
    <div className="photo">
      {item.imageUrl && !failed
        ? <img className="product-photo" src={item.imageUrl} alt={item.name} loading="lazy"
            onError={() => setFailed(true)} />
        : <span className="muted">Нет фото</span>}
    </div>
    <div className="product-info">
      <h5 className="product-title">
        {[item.name, item.color, item.material, item.style].filter(Boolean).join(' · ')}
      </h5>
      <div className="product-bottom">
        <span className="price">{price(item.unitPrice)}</span>
        <span className="order-qty">{item.quantity} шт.</span>
      </div>
    </div>
  </article>;
}

export function OrderHistory({ orders }: { orders: OrderSummary[] }) {
  return <section className="order-history">
    <h3>Мои заявки</h3>
    {orders.map(order => <section key={order.number} className="order-group">
      <header>
        <h4>{order.kind === 'QUICK' ? 'Срочный заказ' : 'Заказ'} K-{order.number}</h4>
        <span>{statuses[order.status] ?? order.status}</span>
      </header>
      <div className="grid">
        {order.items?.map(item => <OrderCard key={item.variantId} item={item} />)}
      </div>
      <footer>Итого <strong>{price(order.total)}</strong></footer>
    </section>)}
  </section>;
}
