import { ApiProblemError, type PortalSignInChallenge } from '@skyrocket/api-client';
import { useTranslation } from '@skyrocket/i18n/react';
import type { TFunction } from 'i18next';
import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { Navigate, useLocation, useNavigate } from 'react-router';
import { usePortal } from './portal';

/** Message d'une erreur de la demande de code, affiché sous le champ du téléphone. */
function requestError(error: unknown, t: TFunction): string {
  if (error instanceof ApiProblemError) {
    if (error.status === 429) {
      const seconds = error.retryAfterSeconds ?? 60;
      return seconds < 60
        ? t('signIn.errors.tooManySeconds', { count: seconds })
        : t('signIn.errors.tooManyMinutes', { count: Math.ceil(seconds / 60) });
    }
    if (error.status === 400) {
      return t('signIn.errors.phone');
    }
    if (error.status === 503) {
      return t('signIn.errors.unavailable');
    }
  }
  return t('signIn.errors.failed');
}

/** Message d'une erreur de la vérification du code, affiché sous le champ du code. */
function verifyError(error: unknown, t: TFunction): string {
  if (error instanceof ApiProblemError) {
    if (error.status === 400) {
      return t('signIn.errors.code');
    }
    if (error.status === 409) {
      return t('signIn.errors.expired');
    }
    if (error.status === 503) {
      return t('signIn.errors.unavailable');
    }
  }
  return t('signIn.errors.failed');
}

/**
 * Connexion par code (§5.12) : le téléphone, puis le code reçu par SMS ou WhatsApp, et le choix de faire confiance à
 * l'appareil. Un appareil de confiance rouvre la session sans code ; s'il n'est plus reconnu, il est oublié et le client
 * se connecte avec un code. Les erreurs s'affichent sous le champ en cause.
 */
export function SignInPage() {
  const { t } = useTranslation();
  const { tenant, client, session, signedIn, refreshSession } = usePortal();
  const navigate = useNavigate();
  const location = useLocation();
  const from = (location.state as { from?: string } | null)?.from;
  const target = from?.startsWith(`/${tenant}/contrats`) ? from : `/${tenant}/contrats`;

  const [reopening, setReopening] = useState(() => !signedIn && session.deviceToken() !== undefined);
  const [deviceRefused, setDeviceRefused] = useState(false);
  const [phone, setPhone] = useState('');
  const [challenge, setChallenge] = useState<PortalSignInChallenge | null>(null);
  const [code, setCode] = useState('');
  const [trust, setTrust] = useState(false);
  const [busy, setBusy] = useState(false);
  const [phoneError, setPhoneError] = useState<string | null>(null);
  const [codeError, setCodeError] = useState<string | null>(null);
  const [now, setNow] = useState(() => Date.now());
  const started = useRef(false);
  const ids = { phone: useId(), phoneError: useId(), code: useId(), codeError: useId(), trustHint: useId() };

  useEffect(() => {
    const deviceToken = session.deviceToken();
    if (signedIn || !deviceToken || started.current) {
      return;
    }
    started.current = true;
    client.openDeviceSession(deviceToken).then(
      (opened) => {
        session.save(opened);
        refreshSession();
        navigate(target, { replace: true });
      },
      (error: unknown) => {
        if (error instanceof ApiProblemError && error.status === 401) {
          session.forgetDevice();
          setDeviceRefused(true);
        }
        setReopening(false);
      },
    );
  }, [client, session, signedIn, refreshSession, navigate, target]);

  const resendAt = challenge ? Date.parse(challenge.resendAt) : 0;
  useEffect(() => {
    if (!challenge || resendAt <= Date.now()) {
      return;
    }
    const timer = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(timer);
  }, [challenge, resendAt]);

  if (signedIn) {
    return <Navigate to={target} replace />;
  }
  if (reopening) {
    return <p className="portal-status">{t('signIn.reopening')}</p>;
  }

  async function requestCode(event?: FormEvent) {
    event?.preventDefault();
    setBusy(true);
    setPhoneError(null);
    try {
      const started = await client.startSignIn(phone.trim());
      setChallenge(started);
      setNow(Date.now());
      setCode('');
      setCodeError(null);
    } catch (error) {
      setPhoneError(requestError(error, t));
      setChallenge(null);
    } finally {
      setBusy(false);
    }
  }

  async function verify(event: FormEvent) {
    event.preventDefault();
    if (!challenge) {
      return;
    }
    setBusy(true);
    setCodeError(null);
    try {
      const opened = await client.verifySignIn(challenge.challengeId, code.trim(), trust);
      session.save(opened);
      refreshSession();
      navigate(target, { replace: true });
    } catch (error) {
      setCodeError(verifyError(error, t));
      setBusy(false);
    }
  }

  const waitSeconds = Math.max(0, Math.ceil((resendAt - now) / 1000));

  return (
    <section className="portal-card" aria-labelledby={`${ids.phone}-title`}>
      <h1 id={`${ids.phone}-title`}>{t('signIn.title')}</h1>
      {deviceRefused && (
        <p role="status" className="portal-notice">
          {t('signIn.deviceRefused')}
        </p>
      )}
      {!challenge ? (
        <form onSubmit={(event) => void requestCode(event)} noValidate>
          <p>{t('signIn.intro')}</p>
          <label htmlFor={ids.phone}>{t('signIn.phone')}</label>
          <input
            id={ids.phone}
            type="tel"
            inputMode="tel"
            autoComplete="tel"
            placeholder={t('signIn.phoneHint')}
            value={phone}
            onChange={(event) => setPhone(event.target.value)}
            aria-invalid={phoneError ? true : undefined}
            aria-describedby={phoneError ? ids.phoneError : undefined}
            required
          />
          {phoneError && (
            <p id={ids.phoneError} className="portal-error" role="alert">
              {phoneError}
            </p>
          )}
          <button type="submit" disabled={busy || phone.trim() === ''}>
            {busy ? t('signIn.requesting') : t('signIn.request')}
          </button>
        </form>
      ) : (
        <form onSubmit={(event) => void verify(event)} noValidate>
          <p role="status">{t('signIn.sent')}</p>
          <label htmlFor={ids.code}>{t('signIn.code')}</label>
          <input
            id={ids.code}
            type="text"
            inputMode="numeric"
            autoComplete="one-time-code"
            maxLength={6}
            value={code}
            onChange={(event) => setCode(event.target.value.replace(/\D/g, ''))}
            aria-invalid={codeError ? true : undefined}
            aria-describedby={codeError ? ids.codeError : undefined}
            required
          />
          {codeError && (
            <p id={ids.codeError} className="portal-error" role="alert">
              {codeError}
            </p>
          )}
          <label className="portal-checkbox">
            <input type="checkbox" checked={trust} onChange={(event) => setTrust(event.target.checked)} aria-describedby={ids.trustHint} />
            {t('signIn.trust')}
          </label>
          <p id={ids.trustHint} className="portal-hint">
            {t('signIn.trustHint')}
          </p>
          <button type="submit" disabled={busy || code.length !== 6}>
            {busy ? t('signIn.submitting') : t('signIn.submit')}
          </button>
          <div className="portal-actions">
            <button type="button" className="portal-link" disabled={busy || waitSeconds > 0} onClick={() => void requestCode()}>
              {waitSeconds > 0 ? t('signIn.resendIn', { seconds: waitSeconds }) : t('signIn.resend')}
            </button>
            <button type="button" className="portal-link" onClick={() => setChallenge(null)}>
              {t('signIn.changePhone')}
            </button>
          </div>
        </form>
      )}
    </section>
  );
}
