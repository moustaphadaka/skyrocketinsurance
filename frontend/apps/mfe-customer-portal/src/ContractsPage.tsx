import type { PortalPolicy, PortalPolicyStatus } from '@skyrocket/api-client';
import { useTranslation } from '@skyrocket/i18n/react';
import { useEffect, useState } from 'react';
import { Link } from 'react-router';
import { formatDate } from './format';
import { usePortal } from './portal';

/** Teinte de la pastille d'état d'un contrat. */
const BADGES: Record<PortalPolicyStatus, string> = {
  IN_FORCE: 'success',
  SUSPENDED: 'warning',
  CANCELLED: 'danger',
  EXPIRED: 'muted',
  VOID: 'danger',
};

type State = { kind: 'loading' } | { kind: 'ready'; items: PortalPolicy[]; next: string | null } | { kind: 'failed' };

/** Contrats du client connecté : numéro, produit, immatriculation, période, état et attestation, les plus récents d'abord. */
export function ContractsPage() {
  const { t, locale } = useTranslation();
  const { tenant, client, expireOn } = usePortal();
  const [state, setState] = useState<State>({ kind: 'loading' });
  const [loadingMore, setLoadingMore] = useState(false);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let active = true;
    setState({ kind: 'loading' });
    client.listPolicies().then(
      (page) => active && setState({ kind: 'ready', items: page.items, next: page.nextCursor ?? null }),
      (error: unknown) => active && !expireOn(error) && setState({ kind: 'failed' }),
    );
    return () => {
      active = false;
    };
    // Relu à l'ouverture, pour une autre langue (nom du produit) ou un nouvel essai.
  }, [client, attempt]);

  async function more() {
    if (state.kind !== 'ready' || !state.next) {
      return;
    }
    setLoadingMore(true);
    try {
      const page = await client.listPolicies({ cursor: state.next });
      setState({ kind: 'ready', items: [...state.items, ...page.items], next: page.nextCursor ?? null });
    } catch (error) {
      if (!expireOn(error)) {
        setState({ kind: 'failed' });
      }
    } finally {
      setLoadingMore(false);
    }
  }

  return (
    <section aria-labelledby="contracts-title">
      <h1 id="contracts-title">{t('contracts.title')}</h1>
      {state.kind === 'loading' && <p className="portal-status">{t('common.loading')}</p>}
      {state.kind === 'failed' && (
        <div role="alert">
          <p>{t('contracts.loadFailed')}</p>
          <button type="button" className="portal-link" onClick={() => setAttempt((value) => value + 1)}>
            {t('common.retry')}
          </button>
        </div>
      )}
      {state.kind === 'ready' && state.items.length === 0 && <p>{t('contracts.empty')}</p>}
      {state.kind === 'ready' && state.items.length > 0 && (
        <ul className="portal-list">
          {state.items.map((policy) => (
            <li key={policy.id} className="portal-card portal-policy">
              <Link to={`/${tenant}/contrats/${policy.id}`} className="portal-policy-number">
                {policy.number}
              </Link>
              <span className={`portal-badge portal-badge-${BADGES[policy.status]}`}>
                {t(`contracts.statuses.${policy.status}`)}
              </span>
              <p className="portal-policy-product">
                {policy.product}
                {policy.plate ? ` · ${policy.plate}` : ''}
              </p>
              <p className="portal-hint">
                {t('contracts.period', { start: formatDate(policy.startsAt, locale), end: formatDate(policy.endsOn, locale) })}
              </p>
              <p className="portal-hint">
                {policy.attestation
                  ? t('contracts.attestation', {
                      number: policy.attestation.number,
                      status: t(`contracts.attestationStatuses.${policy.attestation.status}`),
                    })
                  : t('contracts.noAttestation')}
              </p>
            </li>
          ))}
        </ul>
      )}
      {state.kind === 'ready' && state.next && (
        <button type="button" className="portal-link" disabled={loadingMore} onClick={() => void more()}>
          {t('contracts.more')}
        </button>
      )}
    </section>
  );
}
