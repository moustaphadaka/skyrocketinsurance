import type { QuoteSummary } from '@skyrocket/api-client';
import { MoneyText, StatusBadge } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { Link } from 'react-router';
import { day } from '../format';
import { quoteTone } from './labels';

/**
 * Tableau de devis : référence (lien vers le devis), client, produit, état du jour, prime TTC et validité.
 * `label` nomme le tableau ; `current` marque la révision affichée.
 */
export function QuoteTable({
  items,
  label,
  showParty = true,
  current,
}: {
  items: readonly QuoteSummary[];
  label: string;
  showParty?: boolean;
  current?: string;
}) {
  const { t, locale } = useTranslation();
  return (
    <table className="subscription-table" aria-label={label}>
      <thead>
        <tr>
          <th scope="col">{t('subscription.quotes.columns.reference')}</th>
          {showParty ? <th scope="col">{t('subscription.quotes.columns.client')}</th> : null}
          <th scope="col">{t('subscription.quotes.columns.product')}</th>
          <th scope="col">{t('subscription.quotes.columns.status')}</th>
          <th scope="col">{t('subscription.quotes.columns.total')}</th>
          <th scope="col">{t('subscription.quotes.columns.validity')}</th>
        </tr>
      </thead>
      <tbody>
        {items.map((quote) => (
          <tr key={quote.id}>
            <th scope="row">
              {quote.id === current ? (
                <>
                  {quote.reference} <StatusBadge tone="info">{t('subscription.quotes.current')}</StatusBadge>
                </>
              ) : (
                <Link to={`/devis/${quote.id}`}>{quote.reference}</Link>
              )}
            </th>
            {showParty ? (
              <td>
                <Link to={`/clients/${quote.party.id}`}>{quote.party.displayName}</Link>
              </td>
            ) : null}
            <td>
              {quote.product.name} ({quote.product.version})
            </td>
            <td>
              <StatusBadge tone={quoteTone(quote.status)}>{t(`subscription.quote.statuses.${quote.status}`)}</StatusBadge>
              {quote.complementRequested ? (
                <>
                  {' '}
                  <StatusBadge tone="warning">{t('subscription.quotes.complementRequested')}</StatusBadge>
                </>
              ) : null}
            </td>
            <td>{quote.total ? <MoneyText money={quote.total} locale={locale} /> : t('subscription.none')}</td>
            <td>{quote.validUntil ? day(quote.validUntil, locale) : t('subscription.none')}</td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}
