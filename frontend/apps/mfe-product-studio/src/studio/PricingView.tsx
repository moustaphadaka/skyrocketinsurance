import type { PricingStep, PricingVariable, ProductDefinition } from '@skyrocket/api-client';
import type { Locale } from '@skyrocket/i18n';
import type { TFunction } from 'i18next';
import { useTranslation } from '@skyrocket/i18n/react';
import { useId } from 'react';
import { coverageName, localized } from './labels';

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
  const factors = (step.factors ?? [])
    .map((factor) => t('studio.pricing.factor', { code: factor.code, factor: factor.factor, when: factor.when }))
    .join(' ; ');
  return t(`studio.pricing.step.${step.type}`, {
    table: step.table ?? '',
    into: step.into ?? '',
    expression: step.expression ?? '',
    minimum: step.minimum ?? '',
    factors,
  });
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

/** Modèle tarifaire en lecture : variables, grille de chaque table de décision, étapes par garantie. */
export function PricingView({ definition, locale }: { definition: ProductDefinition; locale: Locale }) {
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
        <div key={table.code} className="studio-decision-table">
          <table className="studio-table">
            <caption>
              {table.code}
              {table.label ? ` — ${localized(table.label, locale)}` : ''} · {t(`studio.pricing.hitPolicy.${table.hitPolicy}`)}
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
    </>
  );
}
