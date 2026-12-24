import type {
  InstalmentPlan,
  LocalizedText,
  PricingRule,
  PricingStep,
  PricingVariable,
  ProductDefinition,
} from '@skyrocket/api-client';
import type { Locale } from '@skyrocket/i18n';
import type { TFunction } from 'i18next';
import { useTranslation } from '@skyrocket/i18n/react';
import { Fragment, useId, type ReactNode } from 'react';
import { coverageName, formatRate, localized } from './labels';

function Domain({ variable }: { variable: PricingVariable }) {
  const { t } = useTranslation();
  if (variable.values && variable.values.length > 0) {
    return <>{variable.values.join(', ')}</>;
  }
  if (variable.minimum !== undefined && variable.maximum !== undefined) {
    return <>{t('studio.pricing.range', { min: variable.minimum, max: variable.maximum })}</>;
  }
  if (variable.minimum !== undefined) {
    return <>{t('studio.pricing.from', { min: variable.minimum })}</>;
  }
  if (variable.maximum !== undefined) {
    return <>{t('studio.pricing.upTo', { max: variable.maximum })}</>;
  }
  return <>{t('studio.pricing.anyValue')}</>;
}

function stepText(step: PricingStep, t: TFunction): string {
  if (step.type === 'FLOOR' && step.source === 'JURISDICTION_PACK') {
    return t('studio.pricing.step.FLOOR_PACK');
  }
  if (step.type === 'DURATION' && !step.table) {
    return t('studio.pricing.step.DURATION_PRORATA');
  }
  const factors = (step.factors ?? [])
    .map((factor) => t('studio.pricing.factor', { code: factor.code, factor: factor.factor, when: factor.when }))
    .join(' ; ');
  return t(`studio.pricing.step.${step.type}`, {
    table: step.table ?? '',
    into: step.into ?? '',
    expression: step.expression ?? '',
    minimum: step.minimum ?? '',
    variable: step.variable ?? '',
    factors,
  });
}

/** Majoration en pourcentage (« 3 ») écrite dans la langue de l'interface (« 3 % », « 3% »). */
function loadingText(loading: string, locale: Locale): string {
  return formatRate(String(Number(loading) / 100), locale);
}

/** Options de fractionnement : valeur de la variable, période en mois et majoration. */
function InstalmentOptions({ plan, locale }: { plan: InstalmentPlan; locale: Locale }) {
  const { t } = useTranslation();
  const id = useId();
  return (
    <>
      <h4 id={id}>{t('studio.pricing.instalments', { variable: plan.variable })}</h4>
      <table className="studio-table" aria-labelledby={id}>
        <thead>
          <tr>
            <th scope="col">{t('studio.pricing.instalmentColumns.option')}</th>
            <th scope="col">{t('studio.pricing.instalmentColumns.period')}</th>
            <th scope="col">{t('studio.pricing.instalmentColumns.loading')}</th>
          </tr>
        </thead>
        <tbody>
          {plan.options.map((option) => (
            <tr key={option.value}>
              <th scope="row">{option.value}</th>
              <td>{t('studio.pricing.months', { count: option.months })}</td>
              <td>{loadingText(option.loading, locale)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </>
  );
}

function CoverageSteps({
  definition,
  coverage,
  steps,
  locale,
}: {
  definition: ProductDefinition;
  coverage: string;
  steps: PricingStep[];
  locale: Locale;
}) {
  const { t } = useTranslation();
  const id = useId();
  return (
    <div>
      <h4 id={id}>{coverageName(definition.coverages, coverage, locale)}</h4>
      <ol aria-labelledby={id}>
        {steps.map((step, index) => (
          <li key={index}>{stepText(step, t)}</li>
        ))}
      </ol>
    </div>
  );
}

/** Table de décision du produit ou du pack, en grille : une colonne par entrée, le résultat en dernier. */
export interface DecisionTable {
  code: string;
  label?: LocalizedText;
  hitPolicy: 'UNIQUE' | 'FIRST' | 'SUM';
  inputs?: string[];
  rows?: { when: string[]; result: string }[];
  default?: string;
}

/** Grille d'une table de décision, avec en légende son code, son libellé, sa règle et une précision facultative. */
export function DecisionGrid({ table, locale, note }: { table: DecisionTable; locale: Locale; note?: string }) {
  const { t } = useTranslation();
  return (
    <div className="studio-decision-table">
      <table className="studio-table">
        <caption>
          {table.code}
          {table.label ? ` — ${localized(table.label, locale)}` : ''} · {t(`studio.pricing.hitPolicy.${table.hitPolicy}`)}
          {note ? ` · ${note}` : ''}
        </caption>
        <thead>
          <tr>
            {(table.inputs ?? []).map((input) => (
              <th key={input} scope="col">
                {input}
              </th>
            ))}
            <th scope="col">{t('studio.pricing.result')}</th>
          </tr>
        </thead>
        <tbody>
          {(table.rows ?? []).map((row, index) => (
            <tr key={index}>
              {row.when.map((cell, column) => (
                <td key={column}>
                  <code>{cell}</code>
                </td>
              ))}
              <td>{row.result}</td>
            </tr>
          ))}
        </tbody>
      </table>
      {table.default !== undefined ? <p>{t('studio.pricing.default', { value: table.default })}</p> : null}
    </div>
  );
}

/** Règles de souscription du modèle : code, effet, condition CEL, message et niveau d'un renvoi. */
function RulesTable({ rules, locale }: { rules: readonly PricingRule[]; locale: Locale }) {
  const { t } = useTranslation();
  const id = useId();
  return (
    <>
      <h3 id={id}>{t('studio.pricing.rules.title')}</h3>
      <table className="studio-table" aria-labelledby={id}>
        <thead>
          <tr>
            <th scope="col">{t('studio.pricing.rules.columns.code')}</th>
            <th scope="col">{t('studio.pricing.rules.columns.effect')}</th>
            <th scope="col">{t('studio.pricing.rules.columns.condition')}</th>
            <th scope="col">{t('studio.pricing.rules.columns.message')}</th>
            <th scope="col">{t('studio.pricing.rules.columns.level')}</th>
          </tr>
        </thead>
        <tbody>
          {rules.map((rule) => (
            <tr key={rule.code}>
              <td>
                <code>{rule.code}</code>
              </td>
              <td>{t(`studio.pricing.rules.effects.${rule.effect}`)}</td>
              <td>
                <code>{rule.condition}</code>
              </td>
              <td>{localized(rule.message, locale)}</td>
              <td>{rule.level ?? '—'}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </>
  );
}

/**
 * Modèle tarifaire en lecture : variables, grille de chaque table de décision (suivie de {@code tableActions},
 * l'export et l'import Excel par exemple), étapes par garantie, durée et options de fractionnement, puis règles
 * de souscription.
 */
export function PricingView({
  definition,
  locale,
  tableActions,
}: {
  definition: ProductDefinition;
  locale: Locale;
  tableActions?: (table: DecisionTable) => ReactNode;
}) {
  const { t } = useTranslation();
  const variablesId = useId();
  const pricing = definition.pricing;
  if (!pricing) {
    return <p>{t('studio.pricing.none')}</p>;
  }
  return (
    <>
      <h3 id={variablesId}>{t('studio.pricing.variables')}</h3>
      <table className="studio-table" aria-labelledby={variablesId}>
        <thead>
          <tr>
            <th scope="col">{t('studio.pricing.columns.code')}</th>
            <th scope="col">{t('studio.pricing.columns.label')}</th>
            <th scope="col">{t('studio.pricing.columns.type')}</th>
            <th scope="col">{t('studio.pricing.columns.domain')}</th>
          </tr>
        </thead>
        <tbody>
          {(pricing.variables ?? []).map((variable) => (
            <tr key={variable.code}>
              <td>
                <code>{variable.code}</code>
              </td>
              <td>{localized(variable.label, locale)}</td>
              <td>{t(`studio.pricing.type.${variable.type}`)}</td>
              <td>
                <Domain variable={variable} />
              </td>
            </tr>
          ))}
        </tbody>
      </table>
      <h3>{t('studio.pricing.tables')}</h3>
      {(pricing.tables ?? []).map((table) => (
        <Fragment key={table.code}>
          <DecisionGrid table={table} locale={locale} />
          {tableActions?.(table)}
        </Fragment>
      ))}
      <h3>{t('studio.pricing.components')}</h3>
      {(pricing.coverages ?? []).map((component) => (
        <CoverageSteps
          key={component.coverage}
          definition={definition}
          coverage={component.coverage}
          steps={component.steps}
          locale={locale}
        />
      ))}
      {pricing.term || pricing.instalments ? (
        <>
          <h3>{t('studio.pricing.termTitle')}</h3>
          {pricing.term ? <p>{t('studio.pricing.term', { variable: pricing.term.variable })}</p> : null}
          {pricing.instalments ? <InstalmentOptions plan={pricing.instalments} locale={locale} /> : null}
        </>
      ) : null}
      {pricing.rules && pricing.rules.length > 0 ? <RulesTable rules={pricing.rules} locale={locale} /> : null}
    </>
  );
}
