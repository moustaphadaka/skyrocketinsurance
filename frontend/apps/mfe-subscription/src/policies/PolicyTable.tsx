import type { PolicySummary } from '@skyrocket/api-client';
import { MoneyText, StatusBadge } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { Link } from 'react-router';
import { day } from '../format';
import { policyTone } from '../quotes/labels';

/** Tableau de contrats : numéro (lien vers le contrat), client, produit, période, prime TTC et état du jour. */
export function PolicyTable({
  items,
  label,
  showParty = true,
}: {
  items: readonly PolicySummary[];
  label: string;
  showParty?: boolean;
}) {
  const { t, locale } = useTranslation();
  return (
    <table className="subscription-table" aria-label={label}>
      <thead>
        <tr>
          <th scope="col">{t('subscription.policies.columns.number')}</th>
          {showParty ? <th scope="col">{t('subscription.policies.columns.client')}</th> : null}
          <th scope="col">{t('subscription.policies.columns.product')}</th>
          <th scope="col">{t('subscription.policies.columns.period')}</th>
          <th scope="col">{t('subscription.policies.columns.total')}</th>
          <th scope="col">{t('subscription.policies.columns.status')}</th>
        </tr>
      </thead>
      <tbody>
        {items.map((policy) => (
          <tr key={policy.id}>
            <th scope="row">
              <Link to={`/contrats/${policy.id}`}>{policy.number}</Link>
            </th>
            {showParty ? (
              <td>
                <Link to={`/clients/${policy.party.id}`}>{policy.party.displayName}</Link>
              </td>
            ) : null}
            <td>
              {policy.product.name} ({policy.product.version})
            </td>
            <td>
              {t('subscription.policies.period', {
                from: day(policy.startsAt.slice(0, 10), locale),
                to: day(policy.endsOn, locale),
              })}
            </td>
            <td>
              <MoneyText money={policy.total} locale={locale} />
            </td>
            <td>
              <StatusBadge tone={policyTone(policy.status)}>{t(`subscription.policy.statuses.${policy.status}`)}</StatusBadge>
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}
