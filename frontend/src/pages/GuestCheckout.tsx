import { useLayoutEffect, useRef, useState, type FormEvent } from 'react';
import { createPortal } from 'react-dom';
import { authenticatedFetch, hasSession } from '../shared/telegram/auth';

export type CheckoutItem = { variantId: number; quantity: number };

export function GuestCheckout({ title, kind, blocked, items, total, image, productName, onClose, onSuccess }: {
  title: string;
  blocked?: boolean;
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
    const element = backdrop.current!;
    const content = element.querySelector<HTMLElement>('.checkout-content')!;
    const root = document.documentElement;
    const body = document.body;
    const savedY = window.scrollY;
    const lockedByProduct = body.style.position === 'fixed';
    if (!lockedByProduct) body.style.setProperty('--checkout-scroll', `-${savedY}px`);
    root.classList.add('checkout-open');
    body.classList.add('checkout-open');
    const viewport = window.visualViewport;
    let frame = 0;

    function fitForm() {
      // Only the form scrolls. iOS can pan the visual viewport even with a locked document.
      const height = element.clientHeight;
      const visible = viewport?.height || height;
      const top = Math.max(0, Math.min(viewport?.offsetTop ?? 0, height - visible));
      element.style.paddingTop = `${top + 8}px`;
      element.style.paddingBottom = `${Math.max(0, height - top - visible)}px`;
      const field = document.activeElement;
      if (!(field instanceof HTMLInputElement) || !content.contains(field)) return;
      const bounds = content.getBoundingClientRect();
      const input = field.getBoundingClientRect();
      const bottom = input.bottom - bounds.bottom + 12;
      const above = input.top - bounds.top - 12;
      if (bottom > 0) content.scrollTop += bottom;
      else if (above < 0) content.scrollTop += above;
    }

    function update() {
      cancelAnimationFrame(frame);
      frame = requestAnimationFrame(fitForm);
    }
    fitForm();
    element.addEventListener('focusin', update);
    viewport?.addEventListener('resize', update);
    viewport?.addEventListener('scroll', update);
    window.addEventListener('resize', update);
    return () => {
      cancelAnimationFrame(frame);
      element.removeEventListener('focusin', update);
      viewport?.removeEventListener('resize', update);
      viewport?.removeEventListener('scroll', update);
      window.removeEventListener('resize', update);
      root.classList.remove('checkout-open');
      body.classList.remove('checkout-open');
      if (!lockedByProduct) {
        body.style.removeProperty('--checkout-scroll');
        window.scrollTo(0, savedY);
      }
    };
  }, []);

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (sending || blocked) return;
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
      if (response.status === 409) window.dispatchEvent(new Event('kiwi-stock-change'));
      if (!response.ok) throw new Error(response.status === 409
        ? 'Проверьте наличие товара и активные заявки в корзине.'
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
      <div className="checkout-content">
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
        {blocked && <p role="alert">Проверьте наличие товара перед отправкой.</p>}
        {error && <p role="alert">{error}</p>}
        <button className="hero-cta" type="submit" disabled={sending || blocked}>{sending ? 'Отправляем…' : 'Отправить заказ'}</button>
      </form>
      </div>
    </section>
  </div>, document.body);
}
