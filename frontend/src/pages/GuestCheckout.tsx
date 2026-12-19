import { useState, type FormEvent } from 'react';

export type CheckoutItem = { variantId: number; quantity: number };

export function GuestCheckout({ title, items, total, image, productName, onClose, onSuccess }: {
  title: string;
  items: CheckoutItem[];
  total: number;
  image?: string | null;
  productName?: string;
  onClose: () => void;
  onSuccess: (number: number) => void;
}) {
  const [name, setName] = useState('');
  const [phone, setPhone] = useState('');
  const [sending, setSending] = useState(false);
  const [error, setError] = useState('');

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (sending) return;
    setSending(true);
    setError('');
    try {
      const fingerprint = JSON.stringify([...items].sort((a, b) => a.variantId - b.variantId));
      const previous = JSON.parse(sessionStorage.getItem('kiwi-guest-order-attempt') || 'null') as
        { fingerprint: string; key: string } | null;
      const key = previous?.fingerprint === fingerprint ? previous.key : crypto.randomUUID();
      sessionStorage.setItem('kiwi-guest-order-attempt', JSON.stringify({ fingerprint, key }));
      const response = await fetch('/api/v1/orders/guest', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', 'Idempotency-Key': key },
        body: JSON.stringify({ name: name.trim(), phone: phone.trim(), items }),
      });
      if (!response.ok) throw new Error(response.status === 409
        ? 'Товар закончился. Проверьте корзину и повторите.'
        : 'Не удалось отправить заказ. Попробуйте ещё раз.');
      const order = await response.json() as { number: number };
      sessionStorage.removeItem('kiwi-guest-order-attempt');
      onSuccess(order.number);
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : 'Не удалось отправить заказ.');
    } finally {
      setSending(false);
    }
  }

  return <div className="checkout-backdrop" onClick={onClose}>
    <section className="checkout-sheet" role="dialog" aria-modal="true" aria-label={title} onClick={event => event.stopPropagation()}>
      <button className="checkout-close" type="button" onClick={onClose} aria-label="Закрыть">×</button>
      <h2>{title}</h2>
      {productName && <div className="checkout-product">
        {image && <img src={image} alt="" />}
        <span>{productName}</span>
      </div>}
      <form onSubmit={event => void submit(event)}>
        <label>Имя<input value={name} onChange={event => setName(event.target.value)}
          autoComplete="name" minLength={2} maxLength={100} required /></label>
        <label>Телефон<input value={phone} onChange={event => setPhone(event.target.value)}
          type="tel" autoComplete="tel" placeholder="+7 999 123-45-67" required /></label>
        <p>Доставку и оплату продавец согласует с вами по телефону.</p>
        <div className="checkout-total"><span>Итого</span><strong>{(total / 100).toLocaleString('ru-RU')} ₽</strong></div>
        {error && <p role="alert">{error}</p>}
        <button className="hero-cta" type="submit" disabled={sending}>{sending ? 'Отправляем…' : 'Отправить заказ'}</button>
      </form>
    </section>
  </div>;
}
