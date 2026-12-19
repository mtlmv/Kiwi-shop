import { createRoot } from 'react-dom/client';
import { App } from './app/App';
import './shared/styles/base.css';
import './entities/product/product-card.css';
import './widgets/bottom-nav.css';
import './shared/styles/desktop.css';
import './pages/guest-checkout.css';
const textInput = (target: EventTarget | null) => target instanceof HTMLInputElement
  || target instanceof HTMLTextAreaElement || target instanceof HTMLSelectElement;
let keyboardHideTimer: ReturnType<typeof setTimeout> | undefined;
document.addEventListener('focusin', event => {
  if (!textInput(event.target)) return;
  clearTimeout(keyboardHideTimer);
  document.body.classList.add('text-input-focused');
});
document.addEventListener('focusout', event => {
  if (!textInput(event.target)) return;
  clearTimeout(keyboardHideTimer);
  keyboardHideTimer = setTimeout(() => {
    if (!textInput(document.activeElement)) document.body.classList.remove('text-input-focused');
  }, 500);
});
document.addEventListener('touchmove', event => {
  if (event.touches.length > 1 && !(event.target instanceof Element && event.target.closest('.full-gallery')))
    event.preventDefault();
}, { passive: false });
document.addEventListener('gesturestart', event => {
  if (!(event.target instanceof Element && event.target.closest('.full-gallery')))
    event.preventDefault();
}, { passive: false });
createRoot(document.getElementById('root')!).render(<App />);
