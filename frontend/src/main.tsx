import { createRoot } from 'react-dom/client';
import { App } from './app/App';
import './shared/styles/base.css';
import './entities/product/product-card.css';
import './widgets/bottom-nav.css';
import './shared/styles/desktop.css';
import './pages/guest-checkout.css';
document.addEventListener('touchmove', event => {
  if (event.touches.length > 1 && !(event.target instanceof Element && event.target.closest('.full-gallery')))
    event.preventDefault();
}, { passive: false });
document.addEventListener('gesturestart', event => {
  if (!(event.target instanceof Element && event.target.closest('.full-gallery')))
    event.preventDefault();
}, { passive: false });
createRoot(document.getElementById('root')!).render(<App />);
