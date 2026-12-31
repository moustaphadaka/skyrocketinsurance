import { useAuth } from '@skyrocket/auth';
import { Button, useTenantTheme } from '@skyrocket/design-system';
import { useOnline } from '@skyrocket/offline';
import type { ReactNode } from 'react';
import { useTranslation } from '@skyrocket/i18n/react';
import { useLocale } from './locale';
import { modulesFor, shortcutsFor } from './navigation';
import { Link } from './router';
import { useTaskCount } from './task-count';

/**
 * Cadre du back-office : marque du locataire, modules ouverts au profil (avec le nombre de tâches ouvertes),
 * langue et session ; sans réseau, un bandeau dit que les brouillons restent sur l'appareil.
 */
export function Layout({ apiBaseUrl, children }: { apiBaseUrl: string; children: ReactNode }) {
  const { t } = useTranslation();
  const { locale, setLocale } = useLocale();
  const { status, username, roles, login, logout } = useAuth();
  const online = useOnline();
  const theme = useTenantTheme();
  const modules = modulesFor(roles);
  const shortcuts = shortcutsFor(roles);
  const openTasks = useTaskCount(apiBaseUrl);

  return (
    <div className="shell">
      <a className="shell-skip" href="#contenu">
        {t('shell.skipToContent')}
      </a>
      <header className="shell-header">
        <span className="shell-brand">
          {theme.logoUrl ? <img src={theme.logoUrl} alt="" height={28} /> : null}
          {theme.brandName}
        </span>
        <nav aria-label={t('shell.modulesNav')} className="shell-nav">
          {modules.map((module) => (
            <Link key={module.key} to={module.entryPath} activePrefix={module.basePath}>
              {module.key === 'tasks' && openTasks !== undefined
                ? t('shell.modules.tasksCount', { count: openTasks })
                : t(module.labelKey)}
            </Link>
          ))}
        </nav>
        <div className="shell-tools">
          <Button
            variant="ghost"
            lang={t('shell.switchLanguageLang')}
            onClick={() => setLocale(locale === 'fr' ? 'en' : 'fr')}
          >
            {t('shell.switchLanguage')}
          </Button>
          {status === 'offline' ? <span className="shell-user">{username}</span> : null}
          {status === 'authenticated' ? (
            <>
              {shortcuts.map((shortcut) => (
                <Link key={shortcut.key} to={shortcut.path}>
                  {t(shortcut.labelKey)}
                </Link>
              ))}
              <span className="shell-user">{username}</span>
              <Button variant="secondary" onClick={() => void logout()}>
                {t('common.signOut')}
              </Button>
            </>
          ) : status === 'anonymous' ? (
            <Button onClick={() => void login(window.location.pathname + window.location.search)}>{t('common.signIn')}</Button>
          ) : null}
        </div>
      </header>
      {status === 'offline' || !online ? (
        <p role="status" className="shell-offline">
          {t('shell.offline')}
        </p>
      ) : null}
      <main id="contenu" className="shell-main">
        {children}
      </main>
    </div>
  );
}
