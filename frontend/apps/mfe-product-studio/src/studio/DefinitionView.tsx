import type { Deductible, Limit, Money, ProductDefinition } from '@skyrocket/api-client';
import { StatusBadge } from '@skyrocket/design-system';
import { formatMoney, type Locale } from '@skyrocket/i18n';
import { useTranslation } from '@skyrocket/i18n/react';
import { useId } from 'react';
import { localized } from './labels';

type T = ReturnType<typeof useTranslation>['t'];

/** Montant formaté ; un montant illisible d'un brouillon est montré tel quel (le contrôle AMOUNTS le signale). */
function money(value: Money, locale: Locale): string {
  try {
    return formatMoney(value, locale);
  } catch {
    return `${value.amount} ${value.currency}`;
  }
}

function limitText(limit: Limit, t: T, locale: Locale): string {
  const value =
    limit.type === 'UNLIMITED'
      ? t('studio.definition.unlimited')
      : limit.type === 'FIXED' && limit.amount
        ? money(limit.amount, locale)
        : limit.percentage
          ? t('studio.definition.percentOfSumInsured', { percentage: limit.percentage })
          : '—';
  return `${value} ${t(`studio.definition.basis.${limit.basis}`)}`;
}

function deductibleText(deductible: Deductible, t: T, locale: Locale): string {
  const value =
    deductible.type === 'FIXED' && deductible.amount
      ? money(deductible.amount, locale)
      : deductible.percentage
        ? t('studio.definition.percentOfClaim', { percentage: deductible.percentage })
        : '—';
  const bounds = [
    deductible.minimum ? t('studio.definition.minimum', { amount: money(deductible.minimum, locale) }) : undefined,
    deductible.maximum ? t('studio.definition.maximum', { amount: money(deductible.maximum, locale) }) : undefined,
  ].filter(Boolean);
  return bounds.length > 0 ? `${value} (${bounds.join(', ')})` : value;
}

/** Définition d'une version en lecture : garanties, plafonds, franchises, barème de commission, et composition des formules. */
export function DefinitionView({ definition, locale }: { definition: ProductDefinition; locale: Locale }) {
  const { t } = useTranslation();
  const coveragesId = useId();
  const plansId = useId();
  const description = localized(definition.description, locale);

  return (
    <>
      {description ? <p className="studio-description">{description}</p> : null}
      <h2 id={coveragesId}>{t('studio.definition.coverages')}</h2>
      {definition.coverages.length === 0 ? (
        <p>{t('studio.definition.noCoverage')}</p>
      ) : (
        <table className="studio-table" aria-labelledby={coveragesId}>
          <thead>
            <tr>
              <th scope="col">{t('studio.definition.columns.code')}</th>
              <th scope="col">{t('studio.definition.columns.name')}</th>
              <th scope="col">{t('studio.definition.columns.nature')}</th>
              <th scope="col">{t('studio.definition.columns.limits')}</th>
              <th scope="col">{t('studio.definition.columns.deductibles')}</th>
              <th scope="col">{t('studio.definition.columns.commissions')}</th>
            </tr>
          </thead>
          <tbody>
            {definition.coverages.map((coverage) => (
              <tr key={coverage.code}>
                <td>
                  <code>{coverage.code}</code>
                </td>
                <td>
                  {localized(coverage.name, locale)}{' '}
                  {coverage.mandatoryByLaw ? <StatusBadge tone="info">{t('studio.definition.mandatory')}</StatusBadge> : null}
                </td>
                <td>{t(`studio.definition.nature.${coverage.nature}`, { defaultValue: coverage.nature })}</td>
                <td>{(coverage.limits ?? []).map((limit) => limitText(limit, t, locale)).join(' ; ')}</td>
                <td>{(coverage.deductibles ?? []).map((deductible) => deductibleText(deductible, t, locale)).join(' ; ')}</td>
                <td>
                  {(coverage.commissions ?? [])
                    .map((rate) =>
                      t('studio.definition.commission', {
                        channel: t(`studio.definition.channel.${rate.channel}`),
                        percent: rate.percent,
                      }),
                    )
                    .join(' ; ')}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      <h2 id={plansId}>{t('studio.definition.plans')}</h2>
      {definition.plans.length === 0 ? (
        <p>{t('studio.definition.noPlan')}</p>
      ) : (
        <table className="studio-table" aria-labelledby={plansId}>
          <thead>
            <tr>
              <th scope="col">{t('studio.definition.columns.name')}</th>
              {definition.plans.map((plan) => (
                <th scope="col" key={plan.code}>
                  {localized(plan.name, locale)}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {definition.coverages.map((coverage) => (
              <tr key={coverage.code}>
                <th scope="row">{localized(coverage.name, locale)}</th>
                {definition.plans.map((plan) => {
                  const inclusion = plan.coverages.find((item) => item.coverageCode === coverage.code)?.inclusion ?? 'NONE';
                  return <td key={plan.code}>{t(`studio.definition.inclusion.${inclusion}`)}</td>;
                })}
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </>
  );
}
