import type { Locale } from '@skyrocket/i18n';
import { PageHeader } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useQuery } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { Link, useParams } from 'react-router';
import { useApi } from '../api';
import { DecisionActions, type Decision } from './DecisionActions';
import { formatAmount, formatDay } from './format';
import { PowersTable } from './PowersTable';

/** Convention de délégation porteur–distributeur : conditions, plafonds en vigueur et propositions (§3.4). */
export function AgreementPage({ locale }: { locale: Locale }) {
  const { t } = useTranslation();
  const api = useApi();
  const { code = '' } = useParams();
  const agreement = useQuery({ queryKey: ['agreement', code], queryFn: () => api.getDelegationAgreement(code) });
  const products = useQuery({ queryKey: ['catalog-products'], queryFn: () => api.listCatalogProducts({ limit: 200 }) });
  const me = useQuery({ queryKey: ['me'], queryFn: () => api.getMe() });
  const [message, setMessage] = useState<string | null>(null);
  const termsId = useId();
  const effectiveId = useId();
  const pendingId = useId();

  if (agreement.isPending) {
    return <p role="status">{t('admin.loading')}</p>;
  }
  if (agreement.isError) {
    return <p role="alert">{agreement.error.message}</p>;
  }
  const data = agreement.data;
  const names = new Map((products.data?.items ?? []).map((product) => [product.code, product.name]));
  const terms: [string, string][] = [
    [t('admin.agreement.carrier'), data.carrier],
    [t('admin.agreement.distributor'), data.distributor],
    [t('admin.agreement.signedOn'), formatDay(data.signedOn, locale)],
    [t('admin.agreement.commission'), t('admin.powers.percent', { value: formatAmount(data.commissionPercent, locale) })],
    [t('admin.agreement.remittance'), t('admin.agreement.days', { count: data.remittanceDays })],
    [t('admin.agreement.bordereaux'), t(`admin.agreement.frequency.${data.bordereauFrequency}`)],
  ];
  const decided = (decision: Decision) =>
    setMessage(decision === 'approved' ? t('admin.delegations.approved') : t('admin.delegations.rejected'));

  return (
    <section>
      <PageHeader title={t('admin.agreement.title', { reference: data.reference })} subtitle={data.code} />
      <section aria-labelledby={termsId} className="admin-entity">
        <h2 id={termsId}>{t('admin.agreement.terms')}</h2>
        <dl className="admin-powers">
          {terms.map(([label, value]) => (
            <div key={label}>
              <dt>{label}</dt>
              <dd>{value}</dd>
            </div>
          ))}
        </dl>
      </section>
      <section aria-labelledby={effectiveId} className="admin-entity">
        <h2 id={effectiveId}>{t('admin.delegations.effective')}</h2>
        {data.effective ? (
          <>
            <p className="admin-hint">{t('admin.delegations.since', { date: formatDay(data.effective.validFrom, locale) })}</p>
            <PowersTable powers={data.effective.powers} products={names} locale={locale} />
          </>
        ) : (
          <p>{t('admin.agreement.noCeiling')}</p>
        )}
      </section>
      {message ? <p role="status">{message}</p> : null}
      <section aria-labelledby={pendingId} className="admin-entity">
        <h2 id={pendingId}>{t('admin.agreement.pending')}</h2>
        {(data.pending ?? []).length === 0 ? (
          <p>{t('admin.agreement.noPending')}</p>
        ) : (
          <ul className="admin-pending">
            {(data.pending ?? []).map((delegation) => (
              <li key={delegation.id}>
                <p>
                  {t('admin.agreement.proposal', {
                    date: formatDay(delegation.validFrom, locale),
                    author: delegation.proposedBy,
                  })}
                </p>
                <PowersTable powers={delegation.powers} products={names} locale={locale} />
                <DecisionActions delegation={delegation} me={me.data?.username} locale={locale} onDecided={decided} />
              </li>
            ))}
          </ul>
        )}
      </section>
      <p>
        <Link to={`/delegations?type=AGREEMENT&holder=${encodeURIComponent(data.code)}`}>{t('admin.agreement.history')}</Link>
      </p>
    </section>
  );
}
