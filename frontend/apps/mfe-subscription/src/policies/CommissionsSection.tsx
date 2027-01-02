import type { CommissionLine, Policy } from '@skyrocket/api-client';
import { MoneyText } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useQuery } from '@tanstack/react-query';
import { useApi } from '../api';
import { day, messageOf } from '../format';
import { Section } from '../sections';

/** Taux effectif (texte décimal en pour cent) à la manière de la langue : « 12 % », « 11,25 % ». */
export function useRate() {
  const { locale } = useTranslation();
  const format = new Intl.NumberFormat(locale, { style: 'percent', maximumFractionDigits: 4 });
  return (rate: string): string => format.format(Number(rate) / 100);
}

/** Une ligne négative (reprise d'une commission ou remboursement) se lit comme une reprise. */
export function isReversal(line: CommissionLine): boolean {
  return line.reverses !== undefined || line.amount.amount.startsWith('-');
}

/**
 * Section « Commissions » de la page Contrat (§5.8) : lignes de commission du contrat visibles de l'appelant (toutes
 * pour l'administrateur, celles de son organisation pour un agent ou un courtier), masquée sans ligne.
 */
export function CommissionsSection({ policy }: { policy: Policy }) {
  const { t } = useTranslation();
  const api = useApi();
  const lines = useQuery({
    queryKey: ['policy', policy.id, 'commissions'],
    queryFn: () => api.getPolicyCommissions(policy.id),
  });
  if (lines.isError) {
    return (
      <Section title={t('subscription.commissions.section')}>
        <p role="alert" className="subscription-error">
          {t('subscription.loadFailed', { message: messageOf(lines.error) })}
        </p>
      </Section>
    );
  }
  const items = (lines.data?.items ?? []) as CommissionLine[];
  if (items.length === 0) {
    return null;
  }
  return (
    <Section title={t('subscription.commissions.section')}>
      <PolicyCommissionTable items={items} />
    </Section>
  );
}

function PolicyCommissionTable({ items }: { items: readonly CommissionLine[] }) {
  const { t, locale } = useTranslation();
  const rate = useRate();
  const status = (line: CommissionLine) =>
    line.status === 'ACQUIRED' && line.acquiredOn
      ? t('subscription.commissions.acquiredOn', { date: day(line.acquiredOn, locale) })
      : t(`subscription.commissions.statuses.${line.status}`);
  return (
    <table className="subscription-table" aria-label={t('subscription.commissions.section')}>
      <thead>
        <tr>
          <th scope="col">{t('subscription.commissions.columns.invoice')}</th>
          <th scope="col">{t('subscription.commissions.columns.intermediary')}</th>
          <th scope="col">{t('subscription.commissions.columns.base')}</th>
          <th scope="col">{t('subscription.commissions.columns.rate')}</th>
          <th scope="col">{t('subscription.commissions.columns.amount')}</th>
          <th scope="col">{t('subscription.commissions.columns.acquisition')}</th>
          <th scope="col">{t('subscription.commissions.columns.status')}</th>
        </tr>
      </thead>
      <tbody>
        {items.map((line) => (
          <tr key={line.id}>
            <th scope="row">{line.invoice.number}</th>
            <td>
              {t('subscription.commissions.intermediaryOf', {
                name: line.intermediary.name,
                channel: t(`subscription.commissions.channels.${line.channel}`),
              })}
            </td>
            <td>
              <MoneyText money={line.base} locale={locale} />
            </td>
            <td>{rate(line.rate)}</td>
            <td>
              <MoneyText money={line.amount} locale={locale} />
            </td>
            <td>
              {isReversal(line)
                ? t('subscription.commissions.reversal')
                : t(`subscription.commissions.acquisitions.${line.acquisition}`)}
            </td>
            <td>{status(line)}</td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}
