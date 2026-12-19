import { useLayoutEffect, useRef, useState, type FormEvent } from 'react';
import { createPortal } from 'react-dom';
import { authenticatedFetch, hasSession } from '../shared/telegram/auth';

export type CheckoutItem = { variantId: number; quantity: number };

export function GuestCheckout({ title, kind, items, total, image, productName, onClose, onSuccess }: {
  title: string;
  kind: 'CART' | 'QUICK';
  items: CheckoutItem[];
  total: number;
  image?: string | null;
  productName?: string;
  onClose: () => void;
  onSuccess: (number: number) => void;
}) {
  const [name, setName] = useState('');
  const [phone, setPhone] = useState('');
  const [delivery, setDelivery] = useState<'CITY' | 'OZON' | 'WB'>('CITY');
  const [deliveryDetails, setDeliveryDetails] = useState('');
  const [sending, setSending] = useState(false);
  const [error, setError] = useState('');
  const backdrop = useRef<HTMLDivElement>(null);

  useLayoutEffect(() => {
    document.body.classList.add('checkout-open');
    const viewport = window.visualViewport;
    const element = backdrop.current!;
    let frame = 0;
    const updateViewport = () => {
      cancelAnimationFrame(frame);
      frame = requestAnimationFrame(() => {
        // Telegram can resize the entire WebView or only the visible area.
        // Reserve only the space still covered inside the current backdrop.
        const height = element.clientHeight;
        const visible = viewport?.height || height;
        const top = Math.max(0, Math.min(viewport?.offsetTop ?? 0, height - visible));
        element.style.paddingTop = `${top + 8}px`;
        element.style.paddingBottom = `${Math.max(0, height - top - visible)}px`;

        const field = document.activeElement;
        const sheet = element.querySelector<HTMLElement>('.checkout-sheet');
        if (!sheet || !(field instanceof HTMLInputElement) || !sheet.contains(field)) return;
        const bounds = sheet.getBoundingClientRect();
        const input = field.getBoundingClientRect();
        if (input.bottom > bounds.bottom - 12) sheet.scrollTop += input.bottom - bounds.bottom + 12;
        else if (input.top < bounds.top + 12) sheet.scrollTop += input.top - bounds.top - 12;
      });
    };
    updateViewport();
    element.addEventListener("focusin", updateViewport);
    viewport?.addEventListener('resize', updateViewport);
    viewport?.addEventListener('scroll', updateViewport);
    window.addEventListener('resize', updateViewport);
    return () => {
      cancelAnimationFrame(frame);
      element.removeEventListener("focusin", updateViewport);
      viewport?.removeEventListener('resize', updateViewport);
      viewport?.removeEventListener('scroll', updateViewport);
      window.removeEventListener('resize', updateViewport);
      document.body.classList.remove('checkout-open');
    };
  }, []);

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (sending) return;
    setSending(true);
    setError('');
    try {
      const fingerprint = JSON.stringify({ kind, items: [...items].sort((a, b) => a.variantId - b.variantId) });
      const previous = JSON.parse(sessionStorage.getItem('kiwi-guest-order-attempt') || 'null') as
        { fingerprint: string; key: string } | null;
      const key = previous?.fingerprint === fingerprint ? previous.key : crypto.randomUUID();
      sessionStorage.setItem('kiwi-guest-order-attempt', JSON.stringify({ fingerprint, key }));
      const response = await authenticatedFetch('/api/v1/orders/guest', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', 'Idempotency-Key': key },
        body: JSON.stringify({ name: name.trim(), phone: phone.trim(), delivery,
          deliveryDetails: deliveryDetails.trim(), kind, items }),
      });
      if (!response.ok) throw new Error(response.status === 409
        ? 'Товар закончился. Проверьте корзину и повторите.'
        : 'Не удалось отправить заказ. Попробуйте ещё раз.');
      const order = await response.json() as { number: number };
      sessionStorage.removeItem('kiwi-guest-order-attempt');
      if (!hasSession()) {
        const keys = JSON.parse(localStorage.getItem('kiwi-guest-order-keys') || '[]') as string[];
        localStorage.setItem('kiwi-guest-order-keys', JSON.stringify([key, ...keys.filter(value => value !== key)].slice(0, 20)));
      }
      window.dispatchEvent(new Event('kiwi-order-created'));
      onSuccess(order.number);
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : 'Не удалось отправить заказ.');
    } finally {
      setSending(false);
    }
  }

  return createPortal(<div ref={backdrop} className="checkout-backdrop" onClick={onClose}>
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
        <fieldset className="checkout-delivery"><legend>Доставка</legend>
          {([['CITY', 'По городу'], ['OZON', 'OZON'], ['WB', 'WB']] as const).map(([value, label]) =>
            <button type="button" key={value} className={delivery === value ? 'selected' : ''}
              aria-pressed={delivery === value} onClick={() => setDelivery(value)}>{label}</button>)}
        </fieldset>
        <label>{delivery === 'CITY' ? 'Адрес доставки' : 'Адрес или номер пункта выдачи'}
          <input value={deliveryDetails} onChange={event => setDeliveryDetails(event.target.value)}
            minLength={3} maxLength={300} required /></label>
        <p>Оплату продавец согласует с вами по телефону.</p>
        <div className="checkout-total"><span>Итого</span><strong>{(total / 100).toLocaleString('ru-RU')} ₽</strong></div>
        {error && <p role="alert">{error}</p>}
        <button className="hero-cta" type="submit" disabled={sending}>{sending ? 'Отправляем…' : 'Отправить заказ'}</button>
      </form>
    </section>
  </div>, document.body);
}
