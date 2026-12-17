import { useRef, useState } from 'react';
import heartIcon from '../shared/assets/heart.png';
import cartIcon from '../shared/assets/cart.png';

export type Tab = 'catalog' | 'favorites' | 'cart';
const tabsOrder: Tab[] = ['catalog', 'favorites', 'cart'];
const tabs: [Tab, string, string][] = [
  ['catalog', '▦', 'Каталог'],
  ['favorites', heartIcon, 'Избранное'],
  ['cart', cartIcon, 'Корзина'],
];

export function BottomNav({ tab, onChange, count }: { tab: Tab; onChange: (tab: Tab) => void; count: number }) {
  const navRef = useRef<HTMLElement>(null);
  const gesture = useRef<{start: number; moved: boolean} | null>(null);
  const suppressClick = useRef(false);
  const [dragging, setDragging] = useState(false);
  const [position, setPosition] = useState<number | null>(null);
  const activeIndex = tabsOrder.indexOf(tab);
  const highlighted = dragging && position !== null ? tabsOrder[Math.round(position)] : tab;

  function positionAt(clientX: number) {
    const rect = navRef.current?.getBoundingClientRect();
    if (!rect) return activeIndex;
    return Math.max(0, Math.min(2, (clientX - rect.left) / rect.width * 3 - 0.5));
  }

  return (
    <nav
      ref={navRef}
      className={`bottom-nav${dragging ? ' dragging' : ''}`}
      aria-label="Главная навигация"
      onDragStart={event => event.preventDefault()}
      onContextMenu={event => event.preventDefault()}
      onPointerDown={event => {
        if (event.pointerType === 'touch' || event.pointerType === 'pen') {
          gesture.current = {start: event.clientX, moved: false};
        }
      }}
      onPointerMove={event => {
        const touch = gesture.current;
        if (!touch) return;
        if (!touch.moved && Math.abs(event.clientX - touch.start) > 8) {
          touch.moved = true;
          event.currentTarget.setPointerCapture(event.pointerId);
          setDragging(true);
        }
        if (touch.moved) setPosition(positionAt(event.clientX));
      }}
      onPointerUp={event => {
        if (gesture.current?.moved) {
          suppressClick.current = true;
          onChange(tabsOrder[Math.round(positionAt(event.clientX))]);
          window.setTimeout(() => { suppressClick.current = false; }, 0);
        }
        gesture.current = null;
        setDragging(false);
        setPosition(null);
      }}
      onPointerCancel={() => {
        gesture.current = null;
        setDragging(false);
        setPosition(null);
      }}
    >
      <span className="nav-indicator" style={{ transform: `translateX(${(position ?? activeIndex) * 100}%)` }} aria-hidden="true">
        <span className="nav-lens" />
      </span>
      {tabs.map(([id, icon, label]) => (
        <button
          key={id}
          type="button"
          className={`nav-item${highlighted === id ? ' active' : ''}`}
          aria-current={tab === id ? 'page' : undefined}
          onClick={() => { if (!suppressClick.current) onChange(id); }}
        >
          <span className="nav-icon">{id === 'catalog' ? icon : <img src={icon} alt="" draggable={false} />}{id === 'cart' && count > 0 && <span className="nav-count">{count}</span>}</span>
          {label}
        </button>
      ))}
    </nav>
  );
}
