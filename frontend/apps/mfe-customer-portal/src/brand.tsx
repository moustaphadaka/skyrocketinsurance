import { ApiProblemError, createPortalClient, type PortalBrand, type PortalClient } from '@skyrocket/api-client';
import { ThemeProvider } from '@skyrocket/design-system';
import { LOCALES, type Locale } from '@skyrocket/i18n';
import { useTranslation } from '@skyrocket/i18n/react';
import { useCallback, useEffect, useMemo, useState } from 'react';
import { Outlet, useNavigate, useParams } from 'react-router';
import { PortalContext, type Portal } from './portal';
import { SessionStore } from './session';

const TENANT_CODE = /^[A-Z0-9][A-Z0-9-]{1,31}$/;

type BrandState = { kind: 'loading' } | { kind: 'ready'; brand: PortalBrand } | { kind: 'unknown' } | { kind: 'failed' };

interface LayoutProps {
  apiBaseUrl: string;
  locale: Locale;
  onLocaleChange: (locale: Locale) => void;
}

/**
 * Espace d'un locataire : lit sa marque à l'ouverture (nom, couleur en variable CSS, titre du document), puis rend la
 * page demandée sous un en-tête portant la marque, le choix de la langue et la déconnexion. Un code de locataire mal
 * formé ou inconnu le dit, sans autre appel.
 */
export function TenantLayout({ apiBaseUrl, locale, onLocaleChange }: LayoutProps) {
  const { t } = useTranslation();
  const raw = useParams().tenant ?? '';
  const tenant = raw.toUpperCase();
  const valid = TENANT_CODE.test(tenant);
  const session = useMemo(() => new SessionStore(tenant), [tenant]);
  const client = useMemo<PortalClient | null>(
    () =>
      valid
        ? createPortalClient({ baseUrl: apiBaseUrl, tenant, locale, getAccessToken: async () => session.accessToken() })
        : null,
    [apiBaseUrl, tenant, valid, locale, session],
  );
  const [state, setState] = useState<BrandState>(valid ? { kind: 'loading' } : { kind: 'unknown' });
  const [attempt, setAttempt] = useState(0);
  const [signedIn, setSignedIn] = useState(() => session.accessToken() !== undefined);
  const [hasDevice, setHasDevice] = useState(() => session.deviceToken() !== undefined);
  const [deviceNotice, setDeviceNotice] = useState<string | null>(null);
  const refreshSession = useCallback(() => {
    setSignedIn(session.accessToken() !== undefined);
    setHasDevice(session.deviceToken() !== undefined);
  }, [session]);
  const navigate = useNavigate();

  useEffect(() => {
    if (!client) {
      setState({ kind: 'unknown' });
      return;
    }
    let active = true;
    setState({ kind: 'loading' });
    client.getBrand().then(
      (brand) => active && setState({ kind: 'ready', brand }),
      (error: unknown) =>
        active && setState(error instanceof ApiProblemError && error.status === 404 ? { kind: 'unknown' } : { kind: 'failed' }),
    );
    return () => {
      active = false;
    };
    // La marque ne dépend pas de la langue : relue seulement pour un autre locataire ou un nouvel essai.
  }, [tenant, attempt]);

  const brandName = state.kind === 'ready' ? state.brand.name : undefined;
  useEffect(() => {
    document.title = brandName ? `${brandName} — ${t('portal.title')}` : t('portal.title');
    document.documentElement.lang = locale;
  }, [brandName, locale, t]);

  if (state.kind === 'loading') {
    return <p className="portal-status">{t('common.loading')}</p>;
  }
  if (state.kind === 'unknown' || !client) {
    return (
      <main className="portal-main">
        <p role="alert">{t('portal.unknownTenant')}</p>
      </main>
    );
  }
  if (state.kind === 'failed') {
    return (
      <main className="portal-main">
        <p role="alert">{t('portal.unavailable')}</p>
        <button type="button" onClick={() => setAttempt((value) => value + 1)}>
          {t('common.retry')}
        </button>
      </main>
    );
  }

  const portal: Portal = {
    tenant,
    brand: state.brand,
    client,
    session,
    signedIn,
    refreshSession,
    expireOn: (error) => {
      if (error instanceof ApiProblemError && error.status === 401) {
        session.endAccess();
        refreshSession();
        return true;
      }
      return false;
    },
  };

  async function forgetDevice() {
    const deviceToken = session.deviceToken();
    if (!deviceToken) {
      return;
    }
    setDeviceNotice(null);
    try {
      await client!.signOut(deviceToken);
      session.forgetDevice();
      setHasDevice(false);
      setDeviceNotice(t('contracts.deviceForgotten'));
    } catch (error) {
      if (!portal.expireOn(error)) {
        setDeviceNotice(t('contracts.deviceForgetFailed'));
      }
    }
  }

  async function signOut() {
    const deviceToken = session.deviceToken();
    try {
      await client!.signOut(deviceToken);
    } catch {
      // Session déjà close côté serveur : on oublie quand même tout dans ce navigateur.
    }
    session.clear();
    refreshSession();
    navigate(`/${tenant}/connexion`, { replace: true });
  }

  return (
    <ThemeProvider theme={{ brandName: state.brand.name, primaryColor: state.brand.primaryColor }}>
      <PortalContext value={portal}>
        <header className="portal-header">
          <span className="portal-brand">{state.brand.name}</span>
          <label className="portal-language">
            <span>{t('common.language')}</span>
            <select value={locale} onChange={(event) => onLocaleChange(event.target.value as Locale)}>
              {LOCALES.map((value) => (
                <option key={value} value={value}>
                  {value === 'fr' ? 'Français' : 'English'}
                </option>
              ))}
            </select>
          </label>
          {signedIn && hasDevice && (
            <button type="button" className="portal-sign-out" onClick={() => void forgetDevice()}>
              {t('contracts.forgetDevice')}
            </button>
          )}
          {signedIn && (
            <button type="button" className="portal-sign-out" onClick={() => void signOut()}>
              {t('portal.signOut')}
            </button>
          )}
        </header>
        <main className="portal-main">
          {signedIn && deviceNotice && (
            <p role="status" className="portal-notice">
              {deviceNotice}
            </p>
          )}
          <Outlet />
        </main>
      </PortalContext>
    </ThemeProvider>
  );
}
