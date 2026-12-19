import { ApiProblemError, createApiClient } from '@skyrocket/api-client';
import type { MicrofrontendProps } from '@skyrocket/mfe-runtime';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { useMemo, useState } from 'react';
import { I18nProvider, useTranslation } from '@skyrocket/i18n/react';
import { BrowserRouter, Navigate, Route, Routes } from 'react-router';
import { ApiContext } from './api';
import { CatalogPage } from './catalog/CatalogPage';
import { createStudioI18n } from './i18n';
import './studio.css';

function NotFound() {
  const { t } = useTranslation();
  return <p>{t('studio.notFound')}</p>;
}

/** Une erreur est retentée seulement si l'API la déclare transitoire (retryable), deux fois au plus. */
function shouldRetry(failureCount: number, error: Error): boolean {
  const retryable = error instanceof ApiProblemError ? error.problem.retryable : true;
  return retryable && failureCount < 2;
}

/**
 * Usine à produits, exposée au shell sous « ./App ». Elle possède son routeur, limité au chemin de
 * montage choisi par le shell (basePath) ; le shell la prévient de ses navigations par popstate.
 */
export default function ProductStudioApp({ apiBaseUrl, locale, getAccessToken, basePath }: MicrofrontendProps) {
  const [queryClient] = useState(
    () => new QueryClient({ defaultOptions: { queries: { retry: shouldRetry, staleTime: 30_000 } } }),
  );
  const api = useMemo(
    () => createApiClient({ baseUrl: apiBaseUrl, getAccessToken, locale }),
    [apiBaseUrl, getAccessToken, locale],
  );
  const i18n = useMemo(() => createStudioI18n(locale), [locale]);

  return (
    <QueryClientProvider client={queryClient}>
      <I18nProvider i18n={i18n}>
        <ApiContext value={api}>
          <BrowserRouter basename={basePath}>
            <Routes>
              <Route index element={<Navigate to="catalogue" replace />} />
              <Route path="catalogue" element={<CatalogPage locale={locale} />} />
              <Route path="*" element={<NotFound />} />
            </Routes>
          </BrowserRouter>
        </ApiContext>
      </I18nProvider>
    </QueryClientProvider>
  );
}
