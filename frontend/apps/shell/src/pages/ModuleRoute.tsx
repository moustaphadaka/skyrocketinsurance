import { useAuth } from '@skyrocket/auth';
import { RemoteBoundary, type MicrofrontendProps } from '@skyrocket/mfe-runtime';
import { lazy, useMemo, useState } from 'react';
import { useTranslation } from '@skyrocket/i18n/react';
import { useLocale } from '../locale';
import { canOpen, type ShellModule } from '../navigation';
import type { RemoteModule } from '../remotes';

/**
 * Monte un microfrontend sous son chemin, pour un utilisateur connecté qui y a droit. Chaque nouvel
 * essai recrée le chargement : un composant lazy garde son échec en mémoire.
 */
export function ModuleRoute(props: {
  module: ShellModule;
  load: () => Promise<RemoteModule>;
  apiBaseUrl: string;
}) {
  const { module, load, apiBaseUrl } = props;
  const { t } = useTranslation();
  const { locale } = useLocale();
  const { status, roles, getAccessToken } = useAuth();
  const [attempt, setAttempt] = useState(0);
  const Remote = useMemo(() => lazy(load), [load, attempt]);
  const remoteProps = useMemo<MicrofrontendProps>(
    () => ({ apiBaseUrl, locale, getAccessToken, basePath: module.basePath, roles }),
    [apiBaseUrl, locale, getAccessToken, module.basePath, roles],
  );

  if (status === 'loading') {
    return <p role="status">{t('common.loading')}</p>;
  }
  if (status === 'anonymous') {
    return <p>{t('shell.guard.signIn')}</p>;
  }
  if (!canOpen(module.key, roles)) {
    return <p>{t('shell.guard.forbidden')}</p>;
  }
  return (
    <RemoteBoundary name={t(module.labelKey)} locale={locale} onRetry={() => setAttempt((n) => n + 1)}>
      <Remote {...remoteProps} />
    </RemoteBoundary>
  );
}
