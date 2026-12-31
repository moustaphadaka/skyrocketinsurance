import { ApiProblemError, createApiClient } from '@skyrocket/api-client';
import { I18nProvider, useTranslation } from '@skyrocket/i18n/react';
import type { MicrofrontendProps } from '@skyrocket/mfe-runtime';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { useMemo, useState } from 'react';
import { BrowserRouter, Navigate, NavLink, Route, Routes } from 'react-router';
import './admin.css';
import { ApiContext } from './api';
import { AgreementPage } from './delegations/AgreementPage';
import { DelegationsPage } from './delegations/DelegationsPage';
import { createAdminI18n } from './i18n';
import { BrandPage } from './organization/BrandForm';
import { OrganizationPage } from './organization/OrganizationPage';
import { ReferentialPage } from './referentials/ReferentialPage';
import { ReferentialsPage } from './referentials/ReferentialsPage';
import { UsersPage } from './users/UsersPage';
import { ValidationCodePage } from './users/ValidationCodePage';

const NO_ROLES: readonly string[] = [];

/** Sections proposées selon les rôles : l'administrateur du locataire gère son organisation. */
function AdminNav({ tenantAdmin }: { tenantAdmin: boolean }) {
  const { t } = useTranslation();
  return (
    <nav aria-label={t('admin.nav.label')} className="admin-nav">
      {tenantAdmin ? (
        <>
          <NavLink to="/organisation">{t('admin.nav.organization')}</NavLink>
          <NavLink to="/marque">{t('admin.nav.brand')}</NavLink>
          <NavLink to="/utilisateurs">{t('admin.nav.users')}</NavLink>
          <NavLink to="/delegations">{t('admin.nav.delegations')}</NavLink>
          <NavLink to="/code-de-validation">{t('admin.nav.validationCode')}</NavLink>
        </>
      ) : null}
      <NavLink to="/referentiels">{t('admin.nav.referentials')}</NavLink>
    </nav>
  );
}

function NotFound() {
  const { t } = useTranslation();
  return <p>{t('admin.notFound')}</p>;
}

/** Une erreur est retentée seulement si l'API la déclare transitoire (retryable), deux fois au plus. */
function shouldRetry(failureCount: number, error: Error): boolean {
  const retryable = error instanceof ApiProblemError ? error.problem.retryable : true;
  return retryable && failureCount < 2;
}

/**
 * Administration, exposée au shell sous « ./App » : organisation, marque et utilisateurs du locataire (§3.3,
 * §3.4), référentiels communs (§11.5). Elle possède
 * son routeur, limité au chemin de montage choisi par le shell (basePath).
 */
export default function AdminApp({ apiBaseUrl, locale, getAccessToken, basePath, roles = NO_ROLES }: MicrofrontendProps) {
  const [queryClient] = useState(
    () => new QueryClient({ defaultOptions: { queries: { retry: shouldRetry, staleTime: 30_000 } } }),
  );
  const api = useMemo(
    () => createApiClient({ baseUrl: apiBaseUrl, getAccessToken, locale }),
    [apiBaseUrl, getAccessToken, locale],
  );
  const i18n = useMemo(() => createAdminI18n(locale), [locale]);
  const tenantAdmin = roles.includes('TENANT_ADMIN');

  return (
    <QueryClientProvider client={queryClient}>
      <I18nProvider i18n={i18n}>
        <ApiContext value={api}>
          <BrowserRouter basename={basePath}>
            <AdminNav tenantAdmin={tenantAdmin} />
            <Routes>
              <Route index element={<Navigate to={tenantAdmin ? 'organisation' : 'referentiels'} replace />} />
              <Route path="organisation" element={<OrganizationPage />} />
              <Route path="marque" element={<BrandPage />} />
              <Route path="utilisateurs" element={<UsersPage />} />
              <Route path="code-de-validation" element={<ValidationCodePage locale={locale} />} />
              <Route path="delegations" element={<DelegationsPage locale={locale} />} />
              <Route path="convention/:code" element={<AgreementPage locale={locale} />} />
              <Route path="referentiels" element={<ReferentialsPage locale={locale} />} />
              <Route
                path="referentiels/:code"
                element={<ReferentialPage locale={locale} canImport={roles.includes('PLATFORM_ADMIN')} />}
              />
              <Route path="*" element={<NotFound />} />
            </Routes>
          </BrowserRouter>
        </ApiContext>
      </I18nProvider>
    </QueryClientProvider>
  );
}
