import {
  ApiProblemError,
  newIdempotencyKey,
  type CoveragePremium,
  type PricingVariable,
  type ProductDefinition,
  type SimulationRequest,
  type SimulationRule,
  type TraceStep,
} from '@skyrocket/api-client';
import { Button, MoneyText } from '@skyrocket/design-system';
import type { Locale } from '@skyrocket/i18n';
import type { TFunction } from 'i18next';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { useApi } from '../api';
import { CheckboxField, fieldErrors, SelectField, TextField } from './fields';
import { InvoiceTable, PackLegend } from './InvoiceTable';
import { ScheduleTable } from './ScheduleTable';
import { coverageName, localized } from './labels';
import { testInputValue } from './pricing-state';

/** Règles de souscription déclenchées par la simulation ; rien si le modèle n'en a aucune. */
function TriggeredRules({ rules, modelHasRules }: { rules: readonly SimulationRule[]; modelHasRules: boolean }) {
  const { t } = useTranslation();
  if (rules.length === 0) {
    return modelHasRules ? <p>{t('studio.simulator.noRule')}</p> : null;
  }
  return (
    <table className="studio-table" aria-label={t('studio.simulator.rules')}>
      <thead>
        <tr>
          <th scope="col">{t('studio.pricing.rules.columns.code')}</th>
          <th scope="col">{t('studio.pricing.rules.columns.effect')}</th>
          <th scope="col">{t('studio.pricing.rules.columns.message')}</th>
        </tr>
      </thead>
      <tbody>
        {rules.map((rule) => (
          <tr key={rule.code}>
            <td>
              <code>{rule.code}</code>
            </td>
            <td>{t(`studio.pricing.rules.triggered.${rule.effect}`, { level: rule.level })}</td>
            <td>{rule.message}</td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}

type Entry = string | boolean;

/** Valeur saisie par défaut : première valeur de la liste, case décochée, champ vide. */
function initial(variable: PricingVariable): Entry {
  if (variable.type === 'BOOLEAN') {
    return false;
  }
  return variable.values?.[0] ?? '';
}

function traceText(step: TraceStep, t: TFunction): string {
  if (step.type === 'TABLE') {
    return step.rows.length === 0
      ? t('studio.simulator.traceStep.TABLE_DEFAULT', { table: step.table, into: step.into, value: step.value })
      : t('studio.simulator.traceStep.TABLE', {
          table: step.table,
          into: step.into,
          value: step.value,
          rows: step.rows.map((row) => row + 1).join(', '),
          count: step.rows.length,
        });
  }
  if (step.type === 'FLOOR' && step.source === 'JURISDICTION_PACK') {
    return t('studio.simulator.traceStep.FLOOR_PACK', { table: step.table, value: step.value });
  }
  if (step.type === 'DURATION') {
    if (step.source === 'PRORATA') {
      return t('studio.simulator.traceStep.DURATION_PRORATA', { coefficient: step.coefficient, value: step.value });
    }
    return step.rows.length === 0
      ? t('studio.simulator.traceStep.DURATION_DEFAULT', {
          table: step.table,
          coefficient: step.coefficient,
          value: step.value,
        })
      : t('studio.simulator.traceStep.DURATION', {
          table: step.table,
          rows: step.rows.map((row) => row + 1).join(', '),
          count: step.rows.length,
          coefficient: step.coefficient,
          value: step.value,
        });
  }
  if (step.type === 'ADJUSTMENT' || step.type === 'INSTALMENT') {
    return t(`studio.simulator.traceStep.${step.type}`, {
      factors: step.factors.join(', '),
      coefficient: step.coefficient,
      value: step.value,
    });
  }
  if (step.type === 'COEFFICIENTS') {
    return t('studio.simulator.traceStep.COEFFICIENTS', {
      factors: step.factors.length > 0 ? step.factors.join(', ') : t('studio.simulator.noFactor'),
      value: step.value,
    });
  }
  return t(`studio.simulator.traceStep.${step.type}`, { into: step.into, value: step.value });
}

function PremiumRow({
  premium,
  definition,
  locale,
}: {
  premium: CoveragePremium;
  definition: ProductDefinition;
  locale: Locale;
}) {
  const { t } = useTranslation();
  return (
    <tr>
      <th scope="row">{coverageName(definition.coverages, premium.coverage, locale)}</th>
      <td>
        <MoneyText money={premium.premium} locale={locale} />
      </td>
      <td>
        <details>
          <summary>{t('studio.simulator.trace')}</summary>
          <ol>
            {premium.trace.map((step) => (
              <li key={step.index}>{traceText(step, t)}</li>
            ))}
          </ol>
        </details>
      </td>
    </tr>
  );
}

/**
 * Simulateur : formule, options, une saisie typée par variable, puis primes par garantie et total
 * avec la trace de chaque calcul. Chaque clic sur « Calculer » porte sa propre clé d'idempotence.
 */
export function SimulatorPanel({
  code,
  number,
  definition,
  locale,
}: {
  code: string;
  number: string;
  definition: ProductDefinition;
  locale: Locale;
}) {
  const { t } = useTranslation();
  const api = useApi();
  const variables = definition.pricing?.variables ?? [];
  const [plan, setPlan] = useState(definition.plans[0]?.code ?? '');
  const [options, setOptions] = useState<string[]>([]);
  const [entries, setEntries] = useState<Record<string, Entry>>(() =>
    Object.fromEntries(variables.map((variable) => [variable.code, initial(variable)])),
  );
  const [date, setDate] = useState('');
  const simulate = useMutation({
    mutationFn: (request: SimulationRequest) =>
      api.simulateProductVersionPremium(code, number, request, { idempotencyKey: newIdempotencyKey() }),
  });

  if (!definition.pricing) {
    return <p>{t('studio.pricing.none')}</p>;
  }

  const optional = (definition.plans.find((candidate) => candidate.code === plan)?.coverages ?? []).filter(
    (coverage) => coverage.inclusion === 'OPTIONAL',
  );
  const problem = simulate.error instanceof ApiProblemError ? simulate.error.problem : undefined;
  const errors = problem?.status === 400 ? fieldErrors(problem) : new Map<string, string>();
  const shown = new Set(['/plan', '/date', ...variables.map((variable) => `/inputs/${variable.code}`)]);
  const unshown = [...errors].filter(([pointer]) => !shown.has(pointer)).map(([, message]) => message);
  const alert = simulate.isError && (problem?.status !== 400 || unshown.length > 0);

  function submit(event: FormEvent) {
    event.preventDefault();
    const inputs: Record<string, number | string | boolean> = {};
    for (const variable of variables) {
      const value = testInputValue(variable, entries[variable.code] ?? initial(variable));
      if (value !== undefined) {
        inputs[variable.code] = value;
      }
    }
    simulate.mutate({ plan, options, inputs, ...(date ? { date } : {}) });
  }

  return (
    <>
      <form className="studio-editor" noValidate onSubmit={submit}>
        <SelectField
          label={t('studio.simulator.plan')}
          value={plan}
          error={errors.get('/plan')}
          options={definition.plans.map((candidate) => ({
            value: candidate.code,
            label: localized(candidate.name, locale) || candidate.code,
          }))}
          onChange={(value) => {
            setPlan(value);
            setOptions([]);
          }}
        />
        {optional.length > 0 ? (
          <fieldset className="studio-fieldset">
            <legend>{t('studio.simulator.options')}</legend>
            {optional.map((coverage) => (
              <CheckboxField
                key={coverage.coverageCode}
                label={coverageName(definition.coverages, coverage.coverageCode, locale)}
                checked={options.includes(coverage.coverageCode)}
                onChange={(checked) =>
                  setOptions((current) =>
                    checked
                      ? [...current, coverage.coverageCode]
                      : current.filter((option) => option !== coverage.coverageCode),
                  )
                }
              />
            ))}
          </fieldset>
        ) : null}
        {variables.length > 0 ? (
          <fieldset className="studio-fieldset">
            <legend>{t('studio.simulator.variables')}</legend>
            {variables.map((variable) => {
              const label = localized(variable.label, locale) || variable.code;
              const error = errors.get(`/inputs/${variable.code}`);
              const entry = entries[variable.code] ?? initial(variable);
              const set = (value: Entry) => setEntries((current) => ({ ...current, [variable.code]: value }));
              if (typeof entry === 'boolean') {
                return <CheckboxField key={variable.code} label={label} error={error} checked={entry} onChange={set} />;
              }
              if (variable.values && variable.values.length > 0) {
                return (
                  <SelectField
                    key={variable.code}
                    label={label}
                    error={error}
                    value={entry}
                    options={variable.values.map((value) => ({ value, label: value }))}
                    onChange={set}
                  />
                );
              }
              return (
                <TextField
                  key={variable.code}
                  label={label}
                  error={error}
                  value={entry}
                  {...(variable.type === 'NUMBER' ? { inputMode: 'decimal' as const } : {})}
                  onChange={set}
                />
              );
            })}
          </fieldset>
        ) : null}
        <TextField
          label={t('studio.simulator.date')}
          type="date"
          value={date}
          error={errors.get('/date')}
          onChange={setDate}
        />
        <div className="studio-actions">
          <Button type="submit" disabled={simulate.isPending}>
            {t('studio.simulator.calculate')}
          </Button>
        </div>
      </form>
      {alert ? (
        <div role="alert" className="sr-remote-error">
          <strong>{problem?.title ?? simulate.error?.message}</strong>
          {problem?.detail ? <p>{problem.detail}</p> : null}
          {unshown.length > 0 ? (
            <ul>
              {unshown.map((message) => (
                <li key={message}>{message}</li>
              ))}
            </ul>
          ) : null}
        </div>
      ) : null}
      {simulate.data ? (
        <table className="studio-table" aria-label={t('studio.simulator.result')}>
          <thead>
            <tr>
              <th scope="col">{t('studio.simulator.coverage')}</th>
              <th scope="col">{t('studio.simulator.premium')}</th>
              <th scope="col">{t('studio.simulator.details')}</th>
            </tr>
          </thead>
          <tbody>
            {simulate.data.coverages.map((premium) => (
              <PremiumRow key={premium.coverage} premium={premium} definition={definition} locale={locale} />
            ))}
            <tr>
              <th scope="row">{t('studio.simulator.total')}</th>
              <td>
                <MoneyText money={simulate.data.total} locale={locale} />
              </td>
              <td />
            </tr>
          </tbody>
        </table>
      ) : null}
      {simulate.data ? <TriggeredRules rules={simulate.data.rules} modelHasRules={(definition.pricing?.rules ?? []).length > 0} /> : null}
      {simulate.data?.invoice && simulate.data.pack ? (
        <InvoiceTable invoice={simulate.data.invoice} pack={simulate.data.pack} locale={locale} />
      ) : null}
      {simulate.data?.invoice && definition.pricing?.instalments && simulate.data.schedule.length > 0 ? (
        <ScheduleTable
          schedule={simulate.data.schedule}
          termMonths={simulate.data.termMonths}
          total={simulate.data.invoice.total}
          locale={locale}
        />
      ) : null}
      {simulate.data && !simulate.data.invoice ? (
        simulate.data.pack ? (
          <>
            <PackLegend pack={simulate.data.pack} locale={locale} />
            <p>
              {t('studio.invoice.unavailable', {
                jurisdiction: simulate.data.pack.jurisdiction,
                version: simulate.data.pack.version,
              })}
            </p>
          </>
        ) : (
          <p>{t('studio.invoice.none')}</p>
        )
      ) : null}
    </>
  );
}
