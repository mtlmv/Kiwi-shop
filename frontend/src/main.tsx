import { createRoot } from 'react-dom/client';
import { App } from './app/App';
import './shared/styles/base.css';
import './entities/product/product-card.css';
import './widgets/bottom-nav.css';
createRoot(document.getElementById('root')!).render(<App />);
