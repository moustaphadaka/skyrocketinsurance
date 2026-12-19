import type { PricingTest, PricingVariable, ProductDefinition } from '@skyrocket/api-client';
import { Button } from '@skyrocket/design-system';
import type { Locale } from '@skyrocket/i18n';
import { useTranslation } from '@skyrocket/i18n/react';
import type { Dispatch } from 'react';
import { bilingual } from './definition-state';
import { CheckboxField, SelectField, TextField } from './fields';
import { coverageName, localized } from './labels';
import type { PricingAction } from './pricing-state';

const TEST_FIELDS = ['code', 'label', 'label/fr', 'label/en', 'plan', 'options', 'inputs', 'expected', 'expected/coverages', 'expected/total', 'expected/invoiceTotal', 'tolerance'];

/** Garanties dont le jeu de test attend une prime : celles que la formule tarife, et celles déjà saisies. */
export function expectedCoverages(test: PricingTest, definition: ProductDefinition): string[] {
  const plan = definition.plans.find((candidate) => candidate.code === test.plan);
  const priced = (plan?.coverages ?? [])
    .filter((item) => item.inclusion === 'INCLUDED' || (test.options ?? []).includes(item.coverageCode))
    .map((item) => item.coverageCode);
  return [...new Set([...priced, ...Object.keys(test.expected.coverages ?? {})])];
}

/** Pointeurs affichés par l'éditeur du jeu de test `index` (les autres vont dans l'alerte). */
export function testPointers(
  test: PricingTest,
  index: number,
  variables: readonly PricingVariable[],
  definition: ProductDefinition,
): string[] {
  const at = `/pricing/tests/${index}`;
  return [
    at,
    ...TEST_FIELDS.map((field) => `${at}/${field}`),
    ...(test.options ?? []).map((_, option) => `${at}/options/${option}`),
    ...variables.map((variable) => `${at}/inputs/${variable.code}`),
    ...expectedCoverages(test, definition).map((coverage) => `${at}/expected/coverages/${coverage}`),
  ];
}

interface TestEditorProps {
  test: PricingTest;
  index: number;
  definition: ProductDefinition;
  variables: readonly PricingVariable[];
  locale: Locale;
  errors: Map<string, string>;
  dispatch: Dispatch<PricingAction>;
}

/** Valeur affichée d'une entrée de test : le nombre ou le texte saisi, vide à défaut. */
function shown(value: number | string | boolean | undefined): string {
  return value === undefined || typeof value === 'boolean' ? '' : String(value);
}

/**
 * Jeu de test : code, libellé, formule et ses options, une saisie typée par variable, une prime
 * attendue par garantie tarifée et pour le total, tolérance facultative.
 */
export function TestEditor({ test, index, definition, variables, locale, errors, dispatch }: TestEditorProps) {
  const { t } = useTranslation();
  const at = (path: string) => errors.get(`/pricing/tests/${index}/${path}`);
  const update = (changes: Partial<PricingTest>) => dispatch({ type: 'updateTest', index, changes });
  const plan = definition.plans.find((candidate) => candidate.code === test.plan);
  const optional = (plan?.coverages ?? []).filter((item) => item.inclusion === 'OPTIONAL');
  const options = test.options ?? [];
  const inputs = test.inputs ?? {};
  const planOptions = [...new Set([...definition.plans.map((candidate) => candidate.code), test.plan])].map((code) => {
    const known = definition.plans.find((candidate) => candidate.code === code);
    return { value: code, label: known ? localized(known.name, locale) || code : code || t('studio.pricingEditor.none') };
  });
  const general = errors.get(`/pricing/tests/${index}`);

  return (
    <fieldset className="studio-fieldset">
      <legend>{t('studio.pricingEditor.test', { n: index + 1 })}</legend>
      {general ? <p className="studio-field-error">{general}</p> : null}
      <div className="studio-grid">
        <TextField label={t('studio.editor.code')} value={test.code} error={at('code')} onChange={(code) => update({ code })} />
        <TextField
          label={t('studio.editor.labelFr')}
          value={test.label?.fr ?? ''}
          error={at('label/fr') ?? at('label')}
          onChange={(fr) => update({ label: bilingual(fr, test.label?.en) })}
        />
        <TextField
          label={t('studio.editor.labelEn')}
          value={test.label?.en ?? ''}
          error={at('label/en')}
          onChange={(en) => update({ label: bilingual(test.label?.fr ?? '', en) })}
        />
        <SelectField
          label={t('studio.pricingEditor.plan')}
          value={test.plan}
          error={at('plan')}
          options={planOptions}
          onChange={(value) => update({ plan: value })}
        />
        <TextField
          label={t('studio.pricingEditor.tolerance')}
          value={test.tolerance ?? ''}
          error={at('tolerance')}
          inputMode="decimal"
          onChange={(tolerance) => update({ tolerance })}
        />
      </div>
      {optional.length > 0 ? (
        <fieldset className="studio-fieldset">
          <legend>{t('studio.pricingEditor.options')}</legend>
          {optional.map((item) => (
            <CheckboxField
              key={item.coverageCode}
              label={coverageName(definition.coverages, item.coverageCode, locale)}
              checked={options.includes(item.coverageCode)}
              onChange={(checked) =>
                update({
                  options: checked ? [...options, item.coverageCode] : options.filter((code) => code !== item.coverageCode),
                })
              }
            />
          ))}
          {at('options') ? <p className="studio-field-error">{at('options')}</p> : null}
        </fieldset>
      ) : null}
      {variables.length > 0 ? (
        <fieldset className="studio-fieldset">
          <legend>{t('studio.pricingEditor.testInputs')}</legend>
          <div className="studio-grid">
            {variables
              .filter((variable) => variable.code !== '')
              .map((variable) => {
                const label = localized(variable.label, locale) || variable.code;
                const error = at(`inputs/${variable.code}`);
                const value = inputs[variable.code];
                const set = (entry: string | boolean) => dispatch({ type: 'setTestInput', index, variable, value: entry });
                if (variable.type === 'BOOLEAN') {
                  return <CheckboxField key={variable.code} label={label} error={error} checked={value === true} onChange={set} />;
                }
                if (variable.type === 'TEXT' && variable.values && variable.values.length > 0) {
                  return (
                    <SelectField
                      key={variable.code}
                      label={label}
                      error={error}
                      value={shown(value)}
                      options={[...new Set(['', ...variable.values, shown(value)])].map((option) => ({
                        value: option,
                        label: option === '' ? t('studio.pricingEditor.none') : option,
                      }))}
                      onChange={set}
                    />
                  );
                }
                return (
                  <TextField
                    key={variable.code}
                    label={label}
                    error={error}
                    value={shown(value)}
                    {...(variable.type === 'NUMBER' ? { inputMode: 'decimal' as const } : {})}
                    onChange={set}
                  />
                );
              })}
          </div>
        </fieldset>
      ) : null}
      <fieldset className="studio-fieldset">
        <legend>{t('studio.pricingEditor.expected')}</legend>
        <div className="studio-grid">
          {expectedCoverages(test, definition).map((coverage) => (
            <TextField
              key={coverage}
              label={t('studio.pricingEditor.expectedCoverage', {
                coverage: coverageName(definition.coverages, coverage, locale),
              })}
              value={test.expected.coverages?.[coverage] ?? ''}
              error={at(`expected/coverages/${coverage}`)}
              inputMode="decimal"
              onChange={(amount) => dispatch({ type: 'setExpected', index, coverage, amount })}
            />
          ))}
          <TextField
            label={t('studio.pricingEditor.expectedTotal')}
            value={test.expected.total}
            error={at('expected/total') ?? at('expected')}
            inputMode="decimal"
            onChange={(amount) => dispatch({ type: 'setExpected', index, coverage: 'total', amount })}
          />
          <TextField
            label={t('studio.pricingEditor.expectedInvoiceTotal')}
            value={test.expected.invoiceTotal ?? ''}
            error={at('expected/invoiceTotal')}
            inputMode="decimal"
            onChange={(amount) => dispatch({ type: 'setExpected', index, coverage: 'invoiceTotal', amount })}
          />
        </div>
      </fieldset>
      <Button variant="ghost" onClick={() => dispatch({ type: 'removeTest', index })}>
        {t('studio.pricingEditor.removeTest', { n: index + 1 })}
      </Button>
    </fieldset>
  );
}
