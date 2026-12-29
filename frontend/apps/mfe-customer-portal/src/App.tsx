import type { Locale } from '@skyrocket/i18n';
import { I18nProvider, useTranslation } from '@skyrocket/i18n/react';
import { useMemo, useState } from 'react';
import { BrowserRouter, Navigate, Route, Routes } from 'react-router';
import './customer-portal.css';
import { TenantLayout } from './brand';
import { ContractPage } from './ContractPage';
import { ContractsPage } from './ContractsPage';
import { createPortalI18n, storedLocale, storeLocale } from './i18n';
import { RequireSession } from './session-guard';
import { SignInPage } from './SignInPage';

function NotFound() {
  const { t } = useTranslation();
  return <p className="portal-status">{t('portal.notFound')}</p>;
}

/**
 * Espace client (§5.12), application autonome : chaque adresse commence par le code public du locataire
 * (/SKYROCKET/connexion, /SKYROCKET/contrats, /SKYROCKET/contrats/:id). La langue choisie est gardée sur le navigateur.
 */
export default function CustomerPortalApp({ apiBaseUrl }: { apiBaseUrl: string }) {
  const [locale, setLocale] = useState<Locale>(storedLocale);
  const i18n = useMemo(() => createPortalI18n(locale), [locale]);

  function changeLocale(next: Locale) {
    storeLocale(next);
    setLocale(next);
  }

  return (
    <I18nProvider i18n={i18n}>
      <BrowserRouter>
        <Routes>
          <Route path=":tenant" element={<TenantLayout apiBaseUrl={apiBaseUrl} locale={locale} onLocaleChange={changeLocale} />}>
            <Route index element={<Navigate to="contrats" replace />} />
            <Route path="connexion" element={<SignInPage />} />
            <Route
              path="contrats"
              element={
                <RequireSession>
                  <ContractsPage />
                </RequireSession>
              }
            />
            <Route
              path="contrats/:id"
              element={
                <RequireSession>
                  <ContractPage />
                </RequireSession>
              }
            />
            <Route path="*" element={<NotFound />} />
          </Route>
          <Route path="*" element={<NotFound />} />
        </Routes>
      </BrowserRouter>
    </I18nProvider>
  );
}
