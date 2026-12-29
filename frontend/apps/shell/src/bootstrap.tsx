import '@skyrocket/design-system/tokens.css';
import './shell.css';
import { createAuth } from '@skyrocket/auth';
import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { readShellConfig } from './config';
import { federatedRemotes } from './federated-remotes';
import { registerServiceWorker } from './service-worker-registration';
import { ShellApp } from './ShellApp';

const config = readShellConfig();
const auth = createAuth({
  authority: config.oidcAuthority,
  clientId: config.oidcClientId,
  redirectUri: `${config.appUrl}/auth/callback`,
  postLogoutRedirectUri: `${config.appUrl}/`,
});

const container = document.getElementById('root');
if (!container) {
  throw new Error('Élément #root absent de la page.');
}
createRoot(container).render(
  <StrictMode>
    <ShellApp auth={auth} config={config} remotes={federatedRemotes} />
  </StrictMode>,
);

// Service worker hors ligne (production) : une fois visitée, l'application s'ouvre sans réseau.
registerServiceWorker(
  'serviceWorker' in navigator ? navigator.serviceWorker : undefined,
  import.meta.env.REMOTE_ORIGINS.split(','),
  import.meta.env.PROD,
).catch((error: unknown) => console.warn('Service worker hors ligne non inscrit.', error));
