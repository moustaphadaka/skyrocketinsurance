import type { Currency, PricingFinding, PropertyResult, TestOutcome } from '@skyrocket/api-client';
import { MoneyText, StatusBadge } from '@skyrocket/design-system';
import type { Locale } from '@skyrocket/i18n';
import { useTranslation } from '@skyrocket/i18n/react';
import { useQuery } from '@tanstack/react-query';
import { useId, type ReactNode } from 'react';
import { useApi } from '../api';
import { PackLegend } from './InvoiceTable';
import { decimalDifference } from './labels';
import { QueryError } from './QueryError';

function Findings({ findings }: { findings: PricingFinding[] }) {
  if (findings.length === 0) {
    return null;
  }
  return (
    <ul className="studio-findings">
      {findings.map((finding) => (
        <li key={`${finding.pointer} ${finding.message}`}>
          {finding.message} <code>{finding.pointer}</code>
        </li>
      ))}
    </ul>
  );
}

function Amount({ amount, currency, locale }: { amount: string | undefined; currency: Currency; locale: Locale }) {
  return amount === undefined ? <>—</> : <MoneyText money={{ amount, currency }} locale={locale} />;
}

function OutcomeTable({ outcome, currency, locale }: { outcome: TestOutcome; currency: Currency; locale: Locale }) {
  const { t } = useTranslation();
  const title = outcome.label ? `${outcome.code} — ${outcome.label}` : outcome.code;
  const coverages = [
    ...new Set([...Object.keys(outcome.expected.coverages), ...Object.keys(outcome.actual?.coverages ?? {})]),
  ];
  const rows: [string, string | undefined, string | undefined][] = [
    ...coverages.map(
      (coverage): [string, string | undefined, string | undefined] => [
        coverage,
        outcome.expected.coverages[coverage],
        outcome.actual?.coverages[coverage],
      ],
    ),
    [t('studio.tests.total'), outcome.expected.total, outcome.actual?.total],
  ];
  if (outcome.expected.invoiceTotal !== undefined) {
    rows.push([t('studio.tests.invoiceTotal'), outcome.expected.invoiceTotal, outcome.actual?.invoiceTotal]);
  }
  return (
    <section className="studio-test">
      <h4>
        {title}{' '}
        <StatusBadge tone={outcome.passed ? 'success' : 'danger'}>
          {t(`studio.tests.result.${outcome.passed ? 'PASSED' : 'FAILED'}`)}
        </StatusBadge>
      </h4>
      <table className="studio-table" aria-label={title}>
        <thead>
          <tr>
            <th scope="col">{t('studio.tests.columns.coverage')}</th>
            <th scope="col">{t('studio.tests.columns.expected')}</th>
            <th scope="col">{t('studio.tests.columns.actual')}</th>
            <th scope="col">{t('studio.tests.columns.gap')}</th>
          </tr>
        </thead>
        <tbody>
          {rows.map(([name, expected, actual]) => (
            <tr key={name}>
              <th scope="row">{name}</th>
              <td>
                <Amount amount={expected} currency={currency} locale={locale} />
              </td>
              <td>
                <Amount amount={actual} currency={currency} locale={locale} />
              </td>
              <td>
                <Amount
                  amount={expected !== undefined && actual !== undefined ? decimalDifference(actual, expected) : undefined}
                  currency={currency}
                  locale={locale}
                />
              </td>
            </tr>
          ))}
        </tbody>
      </table>
      <Findings findings={outcome.findings} />
    </section>
  );
}

/** Tests de propriétés : bilan, puis chaque propriété avec son résultat et les paires en défaut. */
function PropertiesSection({ properties }: { properties: PropertyResult[] }) {
  const { t } = useTranslation();
  const heading = useId();
  if (properties.length === 0) {
    return null;
  }
  const passed = properties.filter((property) => property.passed).length;
  return (
    <section aria-labelledby={heading} className="studio-properties">
      <h4 id={heading}>{t('studio.tests.properties')}</h4>
      <p>{t('studio.tests.propertiesSummary', { count: passed, total: properties.length })}</p>
      {properties.map((property) => (
        <div key={property.code} className="studio-test">
          <h5>
            {property.label ? `${property.code} — ${property.label}` : property.code}{' '}
            <StatusBadge tone={property.passed ? 'success' : 'danger'}>
              {t(`studio.tests.result.${property.passed ? 'PASSED' : 'FAILED'}`)}
            </StatusBadge>
          </h5>
          <Findings findings={property.findings} />
        </div>
      ))}
    </section>
  );
}

/**
 * Jeux de tests du modèle tarifaire : actions sur les devis de référence, bilan, attendu et obtenu par garantie,
 * propriétés et éléments non couverts.
 */
export function TestResultsPanel({
  code,
  number,
  currency,
  locale,
  actions,
}: {
  code: string;
  number: string;
  currency: Currency;
  locale: Locale;
  /** Actions affichées en tête quel que soit le résultat (export et import des devis de référence). */
  actions?: ReactNode;
}) {
  return (
    <>
      {actions}
      <TestResultsBody code={code} number={number} currency={currency} locale={locale} />
    </>
  );
}

function TestResultsBody({ code, number, currency, locale }: { code: string; number: string; currency: Currency; locale: Locale }) {
  const { t } = useTranslation();
  const api = useApi();
  const results = useQuery({
    queryKey: ['studio', 'test-results', code, number, locale],
    queryFn: () => api.getProductVersionTestResults(code, number),
  });

  if (results.isPending) {
    return <p role="status">{t('common.loading')}</p>;
  }
  if (results.isError) {
    return <QueryError error={results.error} onRetry={() => void results.refetch()} />;
  }
  const report = results.data;
  if (report.status === 'NOT_RUNNABLE') {
    return (
      <>
        <p>{t('studio.tests.notRunnable')}</p>
        <Findings findings={report.findings} />
      </>
    );
  }
  const passed = report.outcomes.filter((outcome) => outcome.passed).length;
  return (
    <>
      <p>
        {report.outcomes.length === 0
          ? t('studio.tests.none')
          : t('studio.tests.summary', { count: passed, total: report.outcomes.length })}
      </p>
      {report.pack ? <PackLegend pack={report.pack} locale={locale} /> : null}
      <Findings findings={report.findings} />
      {report.outcomes.map((outcome) => (
        <OutcomeTable key={outcome.code} outcome={outcome} currency={currency} locale={locale} />
      ))}
      <PropertiesSection properties={report.properties} />
      {report.uncovered.length > 0 ? (
        <>
          <h4>{t('studio.tests.uncovered')}</h4>
          <Findings findings={report.uncovered} />
        </>
      ) : null}
    </>
  );
}
