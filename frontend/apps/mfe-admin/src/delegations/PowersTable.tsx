import type { TFunction } from 'i18next';
import type { CommissionTerms, DelegationPowers } from '@skyrocket/api-client';
import type { Locale } from '@skyrocket/i18n';
import { useTranslation } from '@skyrocket/i18n/react';
import { formatAmount } from './format';

/**
 * Pouvoirs d'une délégation ; un plafond absent se lit « Sans limite ». La règle d'acquisition des commissions d'une
 * organisation intermédiaire s'affiche quand la délégation en porte une.
 */
export function PowersTable({
  powers,
  commission,
  products,
  locale,
}: {
  powers: DelegationPowers;
  commission?: CommissionTerms | undefined;
  products: ReadonlyMap<string, string>;
  locale: Locale;
}) {
  const { t } = useTranslation();
  const amount = (value: string | undefined) => (value ? formatAmount(value, locale) : t('admin.powers.unlimited'));
  const yes = (value: boolean) => (value ? t('admin.powers.yes') : t('admin.powers.no'));
  const rows: [string, string][] = [
    [
      t('admin.powers.products'),
      powers.products.length > 0
        ? powers.products.map((code) => products.get(code) ?? code).join(', ')
        : t('admin.powers.noProduct'),
    ],
    [t('admin.powers.maxSumInsured'), amount(powers.maxSumInsured)],
    [
      t('admin.powers.maxDiscountPercent'),
      powers.maxDiscountPercent
        ? t('admin.powers.percent', { value: formatAmount(powers.maxDiscountPercent, locale) })
        : t('admin.powers.unlimited'),
    ],
    [t('admin.powers.referralLevel'), String(powers.referralLevel)],
    [t('admin.powers.canIssue'), yes(powers.canIssue)],
    [t('admin.powers.canCancel'), yes(powers.canCancel)],
    [t('admin.powers.maxClaimPayment'), amount(powers.maxClaimPayment)],
    ...(commission
      ? [[t('admin.powers.acquisition'), t(`admin.powers.acquisitions.${commission.acquisition}`)] as [string, string]]
      : []),
  ];
  return (
    <dl className="admin-powers">
      {rows.map(([label, value]) => (
        <div key={label}>
          <dt>{label}</dt>
          <dd>{value}</dd>
        </div>
      ))}
    </dl>
  );
}

/** Résumé d'une ligne pour l'historique. */
export function powersSummary(powers: DelegationPowers, locale: Locale, t: TFunction): string {
  const unlimited = t('admin.powers.unlimited');
  return [
    `${t('admin.powers.short.sum')} ${powers.maxSumInsured ? formatAmount(powers.maxSumInsured, locale) : unlimited}`,
    `${t('admin.powers.short.discount')} ${
      powers.maxDiscountPercent ? t('admin.powers.percent', { value: formatAmount(powers.maxDiscountPercent, locale) }) : unlimited
    }`,
    `${t('admin.powers.short.referral')} ${powers.referralLevel}`,
  ].join(' · ');
}
