import { ApiProblemError, createApiClient } from '@skyrocket/api-client';
import { I18nProvider, useTranslation } from '@skyrocket/i18n/react';
import type { MicrofrontendProps } from '@skyrocket/mfe-runtime';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { useMemo, useState } from 'react';
import { BrowserRouter, Navigate, NavLink, Route, Routes } from 'react-router';
import '@skyrocket/questionnaire/questionnaire.css';
import './subscription.css';
import { ApiContext } from './api';
import { CASHIER_ROLES, CashPage, CashSessionPage } from './cash/CashPage';
import { CreatePartyPage, EditPartyPage } from './clients/PartyForm';
import { PartyPage } from './clients/PartyPage';
import { SearchPage } from './clients/SearchPage';
import { COMMISSION_ROLES, CommissionsPage } from './policies/CommissionsPage';
import { PolicyListPage } from './policies/PolicyListPage';
import { PolicyPage } from './policies/PolicyPage';
import { RECEIVABLE_ROLES, ReceivablesPage } from './policies/ReceivablesPage';
import { RENEWAL_ROLES, RenewalsPage } from './policies/RenewalsPage';
import { QuoteListPage } from './quotes/QuoteListPage';
import { NewQuotePage, QuotePage } from './quotes/QuotePage';
import { createSubscriptionI18n } from './i18n';
import { DraftPage } from './offline/DraftPage';
import { NotKeptOfflineError } from './offline/offline-cache';
import { DraftsPage, useDrafts } from './offline/DraftsPage';
import { OfflineProvider, useOffline } from './offline/OfflineContext';
import { OfflineSyncProvider } from './offline/OfflineSync';

/**
 * Navigation interne de la souscription : clients, devis, contrats et, pour l'agent et l'administrateur, contrats à
 * renouveler, impayés, commissions et caisse.
 */
function Navigation({ roles }: { roles: readonly string[] }) {
  const { t } = useTranslation();
  const { vault } = useOffline();
  const drafts = useDrafts();
  const count = drafts.data?.length ?? 0;
  return (
    <nav className="subscription-nav" aria-label={t('subscription.nav.label')}>
      <NavLink to="/clients">{t('subscription.nav.clients')}</NavLink>
      <NavLink to="/devis">{t('subscription.nav.quotes')}</NavLink>
      <NavLink to="/contrats">{t('subscription.nav.policies')}</NavLink>
      {roles.some((role) => RENEWAL_ROLES.includes(role)) ? (
        <NavLink to="/renouvellements">{t('subscription.nav.renewals')}</NavLink>
      ) : null}
      {roles.some((role) => RECEIVABLE_ROLES.includes(role)) ? (
        <NavLink to="/impayes">{t('subscription.nav.receivables')}</NavLink>
      ) : null}
      {roles.some((role) => COMMISSION_ROLES.includes(role)) ? (
        <NavLink to="/commissions">{t('subscription.nav.commissions')}</NavLink>
      ) : null}
      {roles.some((role) => CASHIER_ROLES.includes(role)) ? (
        <NavLink to="/caisse">{t('subscription.nav.cash')}</NavLink>
      ) : null}
      {vault ? (
        <NavLink to="/brouillons" end>
          {count > 0 ? t('subscription.nav.draftsCount', { count }) : t('subscription.nav.drafts')}
        </NavLink>
      ) : null}
    </nav>
  );
}

function NotFound() {
  const { t } = useTranslation();
  return <p>{t('subscription.notFound')}</p>;
}

/** Une erreur est retentée seulement si l'API la déclare transitoire (retryable), deux fois au plus. */
function shouldRetry(failureCount: number, error: Error): boolean {
  if (error instanceof NotKeptOfflineError) {
    return false;
  }
  const retryable = error instanceof ApiProblemError ? error.problem.retryable : true;
  return retryable && failureCount < 2;
}

/**
 * Souscription (§5.1), exposée au shell sous « ./App » : recherche, fiche et création des clients, avec leur
 * niveau de KYC et leurs consentements ; devis (saisie, tarification, comparaison, paiement, révisions) ; émission et
 * contrats (conditions particulières, quittances) ; caisse agence.
 * Elle possède son routeur, limité au chemin de montage choisi par le
 * shell (basePath).
 */
export default function SubscriptionApp(props: MicrofrontendProps) {
  const { apiBaseUrl, locale, getAccessToken, basePath, roles = [], userId, offline = false } = props;
  // networkMode always : sans réseau, les lectures passent par le coffre de l'appareil au lieu d'attendre.
  const [queryClient] = useState(
    () =>
      new QueryClient({
        defaultOptions: {
          queries: { retry: shouldRetry, staleTime: 15_000, networkMode: 'always' },
          mutations: { networkMode: 'always' },
        },
      }),
  );
  const api = useMemo(
    () => createApiClient({ baseUrl: apiBaseUrl, getAccessToken, locale }),
    [apiBaseUrl, getAccessToken, locale],
  );
  const i18n = useMemo(() => createSubscriptionI18n(locale), [locale]);

  return (
    <QueryClientProvider client={queryClient}>
      <I18nProvider i18n={i18n}>
        <ApiContext value={api}>
          <OfflineProvider userId={userId} sessionOffline={offline}>
          <OfflineSyncProvider>
          <BrowserRouter basename={basePath}>
            <Navigation roles={roles} />
            <Routes>
              <Route index element={<Navigate to="/clients" replace />} />
              <Route path="clients" element={<SearchPage />} />
              <Route path="clients/nouveau" element={<CreatePartyPage />} />
              <Route path="clients/:id" element={<PartyPage />} />
              <Route path="clients/:id/modifier" element={<EditPartyPage />} />
              <Route path="devis" element={<QuoteListPage />} />
              <Route path="devis/nouveau" element={<NewQuotePage />} />
              <Route path="devis/:id" element={<QuotePage />} />
              <Route path="contrats" element={<PolicyListPage />} />
              <Route path="contrats/:id" element={<PolicyPage roles={roles} />} />
              <Route path="renouvellements" element={<RenewalsPage />} />
              <Route path="impayes" element={<ReceivablesPage />} />
              <Route path="commissions" element={<CommissionsPage roles={roles} />} />
              <Route path="caisse" element={<CashPage roles={roles} />} />
              <Route path="caisse/:id" element={<CashSessionPage />} />
              <Route path="brouillons" element={<DraftsPage />} />
              <Route path="brouillons/:id" element={<DraftPage />} />
              <Route path="*" element={<NotFound />} />
            </Routes>
          </BrowserRouter>
          </OfflineSyncProvider>
          </OfflineProvider>
        </ApiContext>
      </I18nProvider>
    </QueryClientProvider>
  );
}
