import { ApiProblemError, createApiClient } from '@skyrocket/api-client';
import { I18nProvider, useTranslation } from '@skyrocket/i18n/react';
import type { MicrofrontendProps } from '@skyrocket/mfe-runtime';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { useMemo, useState } from 'react';
import { BrowserRouter, Route, Routes } from 'react-router';
import './tasks.css';
import { ApiContext } from './api';
import { createTasksI18n } from './i18n';
import { InboxPage } from './InboxPage';

const NO_ROLES: readonly string[] = [];

function NotFound() {
  const { t } = useTranslation();
  return <p>{t('tasks.notFound')}</p>;
}

/** Une erreur est retentée seulement si l'API la déclare transitoire (retryable), deux fois au plus. */
function shouldRetry(failureCount: number, error: Error): boolean {
  const retryable = error instanceof ApiProblemError ? error.problem.retryable : true;
  return retryable && failureCount < 2;
}

/**
 * Corbeille de tâches (module `task`, §8.2), exposée au shell sous « ./App » : tâches attribuées et à prendre, terminées,
 * et toutes les tâches ouvertes pour l'administrateur du locataire. Elle possède son routeur, limité au
 * chemin de montage choisi par le shell (basePath).
 */
export default function TasksApp({ apiBaseUrl, locale, getAccessToken, basePath, roles = NO_ROLES }: MicrofrontendProps) {
  const [queryClient] = useState(
    () => new QueryClient({ defaultOptions: { queries: { retry: shouldRetry, staleTime: 15_000 } } }),
  );
  const api = useMemo(
    () => createApiClient({ baseUrl: apiBaseUrl, getAccessToken, locale }),
    [apiBaseUrl, getAccessToken, locale],
  );
  const i18n = useMemo(() => createTasksI18n(locale), [locale]);

  return (
    <QueryClientProvider client={queryClient}>
      <I18nProvider i18n={i18n}>
        <ApiContext value={api}>
          <BrowserRouter basename={basePath}>
            <Routes>
              <Route index element={<InboxPage locale={locale} tenantAdmin={roles.includes('TENANT_ADMIN')} />} />
              <Route path="*" element={<NotFound />} />
            </Routes>
          </BrowserRouter>
        </ApiContext>
      </I18nProvider>
    </QueryClientProvider>
  );
}
