import { ApiProblemError, createApiClient } from '@skyrocket/api-client';
import { I18nProvider, useTranslation } from '@skyrocket/i18n/react';
import type { MicrofrontendProps } from '@skyrocket/mfe-runtime';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { useMemo, useState } from 'react';
import { BrowserRouter, Route, Routes } from 'react-router';
import './docai-review.css';
import { ApiContext } from './api';
import { createReviewI18n } from './i18n';
import { QueuePage } from './QueuePage';
import { ReviewPage } from './ReviewPage';

function NotFound() {
  const { t } = useTranslation();
  return <p>{t('review.notFound')}</p>;
}

/** Une erreur est retentée seulement si l'API la déclare transitoire (retryable), deux fois au plus. */
function shouldRetry(failureCount: number, error: Error): boolean {
  const retryable = error instanceof ApiProblemError ? error.problem.retryable : true;
  return retryable && failureCount < 2;
}

/**
 * Console de revue des pièces (IA documentaire, §7.7 et §7.8), exposée au shell sous « ./App » : file priorisée des
 * pièces à vérifier et des validations à auditer, puis revue d'une pièce. Elle possède son routeur, limité au chemin
 * de montage choisi par le shell (basePath).
 */
export default function DocaiReviewApp({ apiBaseUrl, locale, getAccessToken, basePath }: MicrofrontendProps) {
  const [queryClient] = useState(
    () => new QueryClient({ defaultOptions: { queries: { retry: shouldRetry, staleTime: 15_000 } } }),
  );
  const api = useMemo(
    () => createApiClient({ baseUrl: apiBaseUrl, getAccessToken, locale }),
    [apiBaseUrl, getAccessToken, locale],
  );
  const i18n = useMemo(() => createReviewI18n(locale), [locale]);

  return (
    <QueryClientProvider client={queryClient}>
      <I18nProvider i18n={i18n}>
        <ApiContext value={api}>
          <BrowserRouter basename={basePath}>
            <Routes>
              <Route index element={<QueuePage locale={locale} />} />
              <Route path="devis/:quoteId/pieces/:pieceId" element={<ReviewPage locale={locale} />} />
              <Route path="*" element={<NotFound />} />
            </Routes>
          </BrowserRouter>
        </ApiContext>
      </I18nProvider>
    </QueryClientProvider>
  );
}
