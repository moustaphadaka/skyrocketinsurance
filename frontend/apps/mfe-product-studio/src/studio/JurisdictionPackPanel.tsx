import { ApiProblemError, type JurisdictionPack } from '@skyrocket/api-client';
import { MoneyText } from '@skyrocket/design-system';
import { formatMoney, type Locale } from '@skyrocket/i18n';
import type { TFunction } from 'i18next';
import { useTranslation } from '@skyrocket/i18n/react';
import { useQuery } from '@tanstack/react-query';
import { useId } from 'react';
import { useApi } from '../api';
import { formatDate, formatRate, localized } from './labels';
import { DecisionGrid } from './PricingView';
import { QueryError } from './QueryError';

type FeeSchedule = JurisdictionPack['policyFees'][number];

function linesOfBusiness(codes: string[], t: TFunction): string {
  return codes.map((code) => t(`studio.lineOfBusiness.${code}`, { defaultValue: code })).join(', ');
}

/** Tranche d'un barème : « jusqu'à 100 000 FG », « au-delà de 500 000 FG » pour la dernière, « toute prime » seule. */
function bandLabel(schedule: FeeSchedule, index: number, currency: string, locale: Locale, t: TFunction): string {
  const band = schedule.bands[index]!;
  if (band.upTo !== undefined) {
    return t('studio.pack.upTo', { amount: formatMoney({ amount: band.upTo, currency }, locale) });
  }
  const previous = index > 0 ? schedule.bands[index - 1]?.upTo : undefined;
  return previous === undefined
    ? t('studio.pack.any')
    : t('studio.pack.above', { amount: formatMoney({ amount: previous, currency }, locale) });
}

function PackDetails({ pack, locale }: { pack: JurisdictionPack; locale: Locale }) {
  const { t } = useTranslation();
  return (
    <>
      <dl className="studio-facts">
        <div>
          <dt>{t('studio.pack.version')}</dt>
          <dd>
            {pack.jurisdiction} {pack.version} — {localized(pack.label, locale)}
          </dd>
        </div>
        <div>
          <dt>{t('studio.pack.effectiveFrom')}</dt>
          <dd>{formatDate(pack.effectiveFrom, locale)}</dd>
        </div>
        <div>
          <dt>{t('studio.pack.currency')}</dt>
          <dd>{pack.currency}</dd>
        </div>
        <div>
          <dt>{t('studio.pack.rounding')}</dt>
          <dd>
            {pack.invoiceRounding
              ? t(`studio.pack.roundingMode.${pack.invoiceRounding.mode}`, { increment: pack.invoiceRounding.increment })
              : t('studio.pack.noRounding')}
          </dd>
        </div>
        <div>
          <dt>{t('studio.pack.nonPayment')}</dt>
          <dd>
            {pack.nonPayment
              ? t('studio.pack.nonPaymentSteps', {
                  notice: t('studio.pack.days', { count: pack.nonPayment.formalNoticeAfterDays }),
                  suspension: t('studio.pack.days', { count: pack.nonPayment.suspensionAfterDays }),
                  cancellation: t('studio.pack.days', { count: pack.nonPayment.cancellationAfterDays }),
                })
              : t('studio.pack.noNonPayment')}
          </dd>
        </div>
        <div>
          <dt>{t('studio.pack.commissionCaps')}</dt>
          <dd>
            {pack.commissionCaps.length > 0
              ? pack.commissionCaps
                  .map((cap) =>
                    t('studio.pack.commissionCap', { categories: cap.categories.join(', '), percent: cap.maxPercent }),
                  )
                  .join(' ; ')
              : t('studio.pack.noCommissionCaps')}
          </dd>
        </div>
      </dl>
      {pack.remark ? <p>{t('studio.pack.remark', { text: localized(pack.remark, locale) })}</p> : null}
      <table className="studio-table">
        <caption>{t('studio.pack.categories')}</caption>
        <thead>
          <tr>
            <th scope="col">{t('studio.pack.columns.code')}</th>
            <th scope="col">{t('studio.pack.columns.label')}</th>
          </tr>
        </thead>
        <tbody>
          {pack.taxCategories.map((category) => (
            <tr key={category.code}>
              <th scope="row">
                <code>{category.code}</code>
              </th>
              <td>{localized(category.label, locale)}</td>
            </tr>
          ))}
        </tbody>
      </table>
      <table className="studio-table">
        <caption>{t('studio.pack.taxes')}</caption>
        <thead>
          <tr>
            <th scope="col">{t('studio.pack.columns.tax')}</th>
            <th scope="col">{t('studio.pack.columns.rate')}</th>
            <th scope="col">{t('studio.pack.columns.base')}</th>
          </tr>
        </thead>
        <tbody>
          {pack.taxes.map((tax) => (
            <tr key={tax.code}>
              <th scope="row">{localized(tax.label, locale)}</th>
              <td>{formatRate(tax.rate, locale)}</td>
              <td>
                {tax.categories.join(', ')}
                {tax.includeFees ? ` ; ${t('studio.pack.feesIncluded')}` : ''}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
      <h4>{t('studio.pack.fees')}</h4>
      {pack.policyFees.map((schedule) => (
        <table key={schedule.linesOfBusiness.join()} className="studio-table">
          <caption>{t('studio.pack.feeSchedule', { linesOfBusiness: linesOfBusiness(schedule.linesOfBusiness, t) })}</caption>
          <thead>
            <tr>
              <th scope="col">{t('studio.pack.columns.premium')}</th>
              <th scope="col">{t('studio.pack.columns.fee')}</th>
            </tr>
          </thead>
          <tbody>
            {schedule.bands.map((band, index) => (
              <tr key={index}>
                <th scope="row">{bandLabel(schedule, index, pack.currency, locale, t)}</th>
                <td>
                  <MoneyText money={{ amount: band.amount, currency: pack.currency }} locale={locale} />
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      ))}
      <h4>{t('studio.pack.minimums')}</h4>
      {pack.motorLiabilityMinimums.map((minimum) => (
        <DecisionGrid
          key={minimum.table.code}
          table={minimum.table}
          locale={locale}
          note={linesOfBusiness(minimum.linesOfBusiness, t)}
        />
      ))}
    </>
  );
}

/**
 * Pack juridictionnel en vigueur pour le pays du produit, à la date de commercialisation de la version
 * (aujourd'hui à défaut) : taxes, coût de police et tarifs minimums RC que la quittance et les
 * contrôles appliquent.
 */
export function JurisdictionPackPanel({
  jurisdiction,
  date,
  locale,
}: {
  jurisdiction: string;
  date: string | undefined;
  locale: Locale;
}) {
  const { t } = useTranslation();
  const api = useApi();
  const id = useId();
  const query = useQuery({
    queryKey: ['studio', 'jurisdiction-pack', jurisdiction, date ?? null, locale],
    queryFn: () => api.getJurisdictionPack(jurisdiction, date),
  });

  let content;
  if (query.isPending) {
    content = <p role="status">{t('common.loading')}</p>;
  } else if (query.isError) {
    content =
      query.error instanceof ApiProblemError && query.error.problem.status === 404 ? (
        <p>{t('studio.pack.none', { jurisdiction })}</p>
      ) : (
        <QueryError error={query.error} onRetry={() => void query.refetch()} />
      );
  } else {
    content = <PackDetails pack={query.data} locale={locale} />;
  }
  return (
    <section className="studio-pack" aria-labelledby={id}>
      <h3 id={id}>{t('studio.pack.title')}</h3>
      {content}
    </section>
  );
}
