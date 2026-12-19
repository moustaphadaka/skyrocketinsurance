import { useAuth } from '@skyrocket/auth';
import { useEffect, useRef, useState } from 'react';
import { useShellLocation } from '../router';
import { useTranslation } from '@skyrocket/i18n/react';

/** Route de rappel OIDC : échange le code contre les jetons, puis rouvre la page demandée. */
export function AuthCallback({ completeLogin }: { completeLogin: () => Promise<string> }) {
  const { t } = useTranslation();
  const { login } = useAuth();
  const { navigate } = useShellLocation();
  const [failed, setFailed] = useState(false);
  const started = useRef(false);

  useEffect(() => {
    // Le code d'autorisation ne s'échange qu'une fois (double rendu en mode strict).
    if (started.current) {
      return;
    }
    started.current = true;
    completeLogin().then(
      (returnTo) => navigate(returnTo, { replace: true }),
      (error: unknown) => {
        console.error('Échec du retour de connexion', error);
        setFailed(true);
      },
    );
  }, [completeLogin, navigate]);

  return failed ? (
    <div role="alert">
      <p>{t('shell.callbackFailed')}</p>
      <button type="button" className="sr-button" data-variant="primary" onClick={() => void login('/')}>
        {t('common.signIn')}
      </button>
    </div>
  ) : (
    <p role="status">{t('shell.callback')}</p>
  );
}
