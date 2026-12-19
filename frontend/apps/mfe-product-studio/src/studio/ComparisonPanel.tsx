import type { Currency, RegressionCase, StudioVersionSummary } from '@skyrocket/api-client';
import { MoneyText, StatusBadge, type StatusTone } from '@skyrocket/design-system';
import type { Locale } from '@skyrocket/i18n';
import { useTranslation } from '@skyrocket/i18n/react';
import { useQuery } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useApi } from '../api';
import { SelectField } from './fields';
import { formatDate, formatSignedRate } from './labels';
import { QueryError } from './QueryError';

const STATUS_TONE: Record<RegressionCase['status'], StatusTone> = {
  UNCHANGED: 'success',
  INCREASED: 'warning',
  DECREASED: 'info',
  CHANGED: 'warning',
  NOT_COMPARABLE: 'danger',
};

/** Montant signé : « +13 335 FG » pour une hausse, tel quel pour une baisse ou un écart nul. */
function Gap({ amount, currency, locale }: { amount: string | undefined; currency: Currency; locale: Locale }) {
  if (amount === undefined) {
    return <>—</>;
  }
  const positive = !amount.startsWith('-') && /[1-9]/.test(amount);
  return (
    <>
      {positive ? '+' : ''}
      <MoneyText money={{ amount, currency }} locale={locale} />
    </>
  );
}

function Amount({ amount, currency, locale }: { amount: string | undefined; currency: Currency; locale: Locale }) {
  return amount === undefined ? <>—</> : <MoneyText money={{ amount, currency }} locale={locale} />;
}

/** Version de référence proposée d'abord : la plus récente publiée, à défaut la première de la liste. */
function defaultReference(others: StudioVersionSummary[]): string | undefined {
  return (others.find((candidate) => candidate.status === 'PUBLISHED') ?? others[0])?.number;
}

/**
 * Onglet Comparaison : non-régression de la version contre une autre version du même produit (§4.3) — chaque
 * jeu de test des deux versions tarifé sur les deux modèles, écarts par cas et répartition.
 */
export function ComparisonPanel({
  code,
  number,
  currency,
  locale,
}: {
  code: string;
  number: string;
  currency: Currency;
  locale: Locale;
}) {
  const { t } = useTranslation();
  const api = useApi();
  const headingId = useId();
  const tableId = useId();
  const [chosen, setChosen] = useState<string | undefined>(undefined);
  const versions = useQuery({
    queryKey: ['studio', 'versions', 'product', code, locale],
    queryFn: () => api.listProductVersions({ product: code, limit: 200 }),
  });
  const others = (versions.data?.items ?? []).filter((candidate) => candidate.number !== number);
  const against = chosen ?? defaultReference(others);
  const report = useQuery({
    queryKey: ['studio', 'regression', code, number, against, locale],
    queryFn: () => api.compareProductVersions(code, number, against ?? ''),
    enabled: against !== undefined,
  });

  if (versions.isPending) {
    return <p role="status">{t('common.loading')}</p>;
  }
  if (versions.isError) {
    return <QueryError error={versions.error} onRetry={() => void versions.refetch()} />;
  }
  if (against === undefined) {
    return <p>{t('studio.comparison.nothing')}</p>;
  }

  const data = report.data;
  return (
    <section className="studio-comparison" aria-labelledby={headingId}>
      <h3 id={headingId}>{t('studio.comparison.title')}</h3>
      <SelectField
        label={t('studio.comparison.reference')}
        value={against}
        options={others.map((candidate) => ({
          value: candidate.number,
          label: `${candidate.number} — ${t(`studio.status.${candidate.status}`)}`,
        }))}
        onChange={setChosen}
      />
      {report.isPending ? <p role="status">{t('common.loading')}</p> : null}
      {report.isError ? <QueryError error={report.error} onRetry={() => void report.refetch()} /> : null}
      {data ? (
        <>
          <p>
            {t('studio.comparison.subtitle', {
              version: data.version,
              against: data.against,
              date: formatDate(data.date, locale),
            })}
            {data.pack ? ` ${t('studio.comparison.pack', { jurisdiction: data.pack.jurisdiction, version: data.pack.version })}` : ''}
          </p>
          <p className="studio-comparison-summary">{t('studio.comparison.summary', data.summary)}</p>
          {data.summary.largestIncrease ? (
            <p>{t('studio.comparison.largestIncrease', { rate: formatSignedRate(data.summary.largestIncrease, locale) })}</p>
          ) : null}
          {data.summary.largestDecrease ? (
            <p>{t('studio.comparison.largestDecrease', { rate: formatSignedRate(data.summary.largestDecrease, locale) })}</p>
          ) : null}
          {data.findings.length > 0 ? (
            <ul className="studio-findings">
              {data.findings.map((finding) => (
                <li key={`${finding.pointer} ${finding.message}`}>{finding.message}</li>
              ))}
            </ul>
          ) : null}
          <table className="studio-table" aria-labelledby={tableId}>
            <caption id={tableId}>{t('studio.comparison.cases')}</caption>
            <thead>
              <tr>
                <th scope="col">{t('studio.comparison.columns.case')}</th>
                <th scope="col">{t('studio.comparison.columns.status')}</th>
                <th scope="col">{t('studio.comparison.columns.against', { version: data.against })}</th>
                <th scope="col">{t('studio.comparison.columns.version', { version: data.version })}</th>
                <th scope="col">{t('studio.comparison.columns.gap')}</th>
                <th scope="col">{t('studio.comparison.columns.rate')}</th>
                <th scope="col">{t('studio.comparison.columns.againstInvoice')}</th>
                <th scope="col">{t('studio.comparison.columns.versionInvoice')}</th>
              </tr>
            </thead>
            <tbody>
              {data.cases.map((item) => (
                <tr key={item.code}>
                  <th scope="row">
                    <code>{item.code}</code>
                    {item.label ? ` — ${item.label}` : ''}
                  </th>
                  <td>
                    <StatusBadge tone={STATUS_TONE[item.status]}>{t(`studio.comparison.status.${item.status}`)}</StatusBadge>
                    {item.findings.length > 0 ? (
                      <ul className="studio-findings">
                        {item.findings.map((finding) => (
                          <li key={`${finding.pointer} ${finding.message}`}>{finding.message}</li>
                        ))}
                      </ul>
                    ) : null}
                  </td>
                  <td>
                    <Amount amount={item.against?.total} currency={currency} locale={locale} />
                  </td>
                  <td>
                    <Amount amount={item.version?.total} currency={currency} locale={locale} />
                  </td>
                  <td>
                    <Gap amount={item.gap?.total} currency={currency} locale={locale} />
                  </td>
                  <td>{item.gap?.rate !== undefined ? formatSignedRate(item.gap.rate, locale) : '—'}</td>
                  <td>
                    <Amount amount={item.against?.invoiceTotal} currency={currency} locale={locale} />
                  </td>
                  <td>
                    <Amount amount={item.version?.invoiceTotal} currency={currency} locale={locale} />
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </>
      ) : null}
    </section>
  );
}
