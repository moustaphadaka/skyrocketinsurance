import '@skyrocket/design-system/tokens.css';
import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import App from './App';

const container = document.getElementById('root');
if (!container) {
  throw new Error('Élément #root absent de la page.');
}
createRoot(container).render(
  <StrictMode>
    <App apiBaseUrl={import.meta.env.PUBLIC_API_BASE_URL ?? 'http://localhost:8080'} />
  </StrictMode>,
);
