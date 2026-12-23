import { AuthProvider, type Auth } from '@skyrocket/auth';
import { DEFAULT_THEME, ThemeProvider } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import type { ShellConfig } from './config';
import { Layout } from './Layout';
import { LocaleProvider } from './locale';
import { MODULES } from './navigation';
import { AuthCallback } from './pages/AuthCallback';
import { Home } from './pages/Home';
import { ModuleRoute } from './pages/ModuleRoute';
import type { Remotes } from './remotes';
import { pathname, ShellRouter, underPrefix, useShellLocation } from './router';

function NotFound() {
  const { t } = useTranslation();
  return <p>{t('shell.notFound')}</p>;
}

/** Choisit la page selon l'adresse : accueil, retour de connexion ou module (microfrontend). */
function Page({ auth, config, remotes }: { auth: Auth; config: ShellConfig; remotes: Remotes }) {
  const { path } = useShellLocation();
  const current = pathname(path);
  if (current === '/') {
    return <Home />;
  }
  if (current === '/auth/callback') {
    return <AuthCallback completeLogin={auth.completeLogin} />;
  }
  const module = MODULES.find((candidate) => underPrefix(path, candidate.basePath));
  if (module) {
    return <ModuleRoute key={module.key} module={module} load={remotes[module.key]} apiBaseUrl={config.apiBaseUrl} />;
  }
  return <NotFound />;
}

/** Application du shell : session, langue, thème du locataire, cadre et module courant. */
export function ShellApp({ auth, config, remotes }: { auth: Auth; config: ShellConfig; remotes: Remotes }) {
  return (
    <ShellRouter>
      <AuthProvider auth={auth}>
        <LocaleProvider>
          <ThemeProvider theme={DEFAULT_THEME}>
            <Layout apiBaseUrl={config.apiBaseUrl}>
              <Page auth={auth} config={config} remotes={remotes} />
            </Layout>
          </ThemeProvider>
        </LocaleProvider>
      </AuthProvider>
    </ShellRouter>
  );
}
