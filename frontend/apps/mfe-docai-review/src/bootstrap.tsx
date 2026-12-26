import '@skyrocket/design-system/tokens.css';
import { DEFAULT_THEME, ThemeProvider } from '@skyrocket/design-system';
import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import App from './App';

/**
 * Exécution autonome, pour développer les écrans sans le shell : sans session, rien ne se charge (l'API répond 401).
 * L'usage normal passe par le shell, qui fournit jeton, rôles, langue et chemin de montage.
 */
if (!window.location.pathname.startsWith('/revue-pieces')) {
  window.history.replaceState(null, '', '/revue-pieces');
}

const container = document.getElementById('root');
if (!container) {
  throw new Error('Élément #root absent de la page.');
}
createRoot(container).render(
  <StrictMode>
    <ThemeProvider theme={DEFAULT_THEME}>
      <App
        apiBaseUrl={import.meta.env.PUBLIC_API_BASE_URL ?? 'http://localhost:8080'}
        locale="fr"
        getAccessToken={async () => undefined}
        basePath="/revue-pieces"
        roles={['UNDERWRITER']}
      />
    </ThemeProvider>
  </StrictMode>,
);
