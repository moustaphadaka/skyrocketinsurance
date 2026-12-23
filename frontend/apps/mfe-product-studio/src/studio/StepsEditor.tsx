import type { CoveragePricing, PricingStep, PricingVariable } from '@skyrocket/api-client';
import { Button } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useState, type Dispatch } from 'react';
import { SelectField, TextField } from './fields';
import type { PricingAction, StepType } from './pricing-state';

const STEP_TYPES = ['TABLE', 'FORMULA', 'COEFFICIENTS', 'ADJUSTMENT', 'FLOOR', 'DURATION'] as const;
const STEP_FIELDS = ['type', 'table', 'into', 'expression', 'minimum', 'source', 'factors', 'variable'];
const FLOOR_SOURCES = ['FIXED', 'JURISDICTION_PACK'] as const;

/** Pointeurs affichés par l'éditeur des étapes du composant `index` (les autres vont dans l'alerte). */
export function stepsPointers(component: CoveragePricing, index: number): string[] {
  const at = `/pricing/coverages/${index}`;
  const pointers = [at, `${at}/coverage`, `${at}/steps`];
  component.steps.forEach((step, stepIndex) => {
    const stepAt = `${at}/steps/${stepIndex}`;
    pointers.push(stepAt, ...STEP_FIELDS.map((field) => `${stepAt}/${field}`));
    (step.factors ?? []).forEach((_, factor) =>
      pointers.push(...['', '/code', '/when', '/factor'].map((field) => `${stepAt}/factors/${factor}${field}`)),
    );
  });
  return pointers;
}

interface StepEditorProps {
  coverage: string;
  step: PricingStep;
  index: number;
  count: number;
  tables: readonly string[];
  variables: readonly PricingVariable[];
  at: (path: string) => string | undefined;
  dispatch: Dispatch<PricingAction>;
}

function StepEditor({ coverage, step, index, count, tables, variables, at, dispatch }: StepEditorProps) {
  const { t } = useTranslation();
  const n = index + 1;
  const error = (field: string) => at(field === '' ? `steps/${index}` : `steps/${index}/${field}`);
  const update = (changes: Partial<PricingStep>) => dispatch({ type: 'updateStep', coverage, index, changes });
  const tableOptions = [...new Set(['', ...tables, step.table ?? ''])].map((code) => ({
    value: code,
    label: code === '' ? t('studio.pricingEditor.none') : code,
  }));
  const factors = step.factors ?? [];
  const numberOptions = [
    ...new Set([
      '',
      ...variables.filter((variable) => variable.type === 'NUMBER' && variable.code !== '').map((variable) => variable.code),
      step.variable ?? '',
    ]),
  ].map((code) => ({ value: code, label: code === '' ? t('studio.pricingEditor.none') : code }));

  return (
    <fieldset className="studio-fieldset">
      <legend>{t('studio.pricingEditor.step', { n, type: t(`studio.pricingEditor.stepType.${step.type}`) })}</legend>
      {error('') ?? error('type') ? <p className="studio-field-error">{error('') ?? error('type')}</p> : null}
      <div className="studio-grid">
        {step.type === 'TABLE' ? (
          <SelectField
            label={t('studio.pricingEditor.stepTable')}
            value={step.table ?? ''}
            error={error('table')}
            options={tableOptions}
            onChange={(table) => update({ table })}
          />
        ) : null}
        {step.type === 'FORMULA' ? (
          <TextField
            label={t('studio.pricingEditor.expression')}
            value={step.expression ?? ''}
            error={error('expression')}
            onChange={(expression) => update({ expression })}
          />
        ) : null}
        {step.type === 'TABLE' || step.type === 'FORMULA' ? (
          <TextField
            label={t('studio.pricingEditor.into')}
            value={step.into ?? ''}
            error={error('into')}
            onChange={(into) => update({ into })}
          />
        ) : null}
        {step.type === 'ADJUSTMENT' ? (
          <SelectField
            label={t('studio.pricingEditor.adjustmentVariable')}
            value={step.variable ?? ''}
            error={error('variable')}
            options={numberOptions}
            onChange={(variable) => update({ variable })}
          />
        ) : null}
        {step.type === 'DURATION' ? (
          <SelectField
            label={t('studio.pricingEditor.durationTable')}
            value={step.table ?? ''}
            error={error('table')}
            options={tableOptions.map((option) =>
              option.value === '' ? { value: '', label: t('studio.pricingEditor.prorata') } : option,
            )}
            onChange={(table) => update({ table })}
          />
        ) : null}
        {step.type === 'FLOOR' ? (
          <SelectField
            label={t('studio.pricingEditor.floorSource')}
            value={step.source ?? 'FIXED'}
            error={error('source')}
            options={FLOOR_SOURCES.map((source) => ({
              value: source,
              label: t(`studio.pricingEditor.floorSources.${source}`),
            }))}
            onChange={(source) => update(source === 'FIXED' ? { minimum: '' } : { source })}
          />
        ) : null}
        {step.type === 'FLOOR' && step.source === undefined ? (
          <TextField
            label={t('studio.pricingEditor.floor')}
            value={step.minimum ?? ''}
            error={error('minimum')}
            inputMode="decimal"
            onChange={(minimum) => update({ minimum })}
          />
        ) : null}
      </div>
      {step.type === 'COEFFICIENTS' ? (
        <>
          {error('factors') ? <p className="studio-field-error">{error('factors')}</p> : null}
          {factors.map((factor, factorIndex) => {
            const m = factorIndex + 1;
            const factorError = (field: string) =>
              error(`factors/${factorIndex}/${field}`) ?? (field === 'code' ? error(`factors/${factorIndex}`) : undefined);
            const change = (changes: Partial<typeof factor>) =>
              dispatch({ type: 'updateFactor', coverage, index, factorIndex, changes });
            return (
              <div key={factorIndex} className="studio-row">
                <TextField
                  label={t('studio.pricingEditor.factorCode', { n: m })}
                  value={factor.code}
                  error={factorError('code')}
                  onChange={(code) => change({ code })}
                />
                <TextField
                  label={t('studio.pricingEditor.factorWhen', { n: m })}
                  value={factor.when}
                  error={factorError('when')}
                  onChange={(when) => change({ when })}
                />
                <TextField
                  label={t('studio.pricingEditor.factorValue', { n: m })}
                  value={factor.factor}
                  error={factorError('factor')}
                  inputMode="decimal"
                  onChange={(value) => change({ factor: value })}
                />
                <Button variant="ghost" onClick={() => dispatch({ type: 'removeFactor', coverage, index, factorIndex })}>
                  {t('studio.pricingEditor.removeFactor', { n: m })}
                </Button>
              </div>
            );
          })}
          <Button variant="secondary" onClick={() => dispatch({ type: 'addFactor', coverage, index })}>
            {t('studio.pricingEditor.addFactor')}
          </Button>
        </>
      ) : null}
      <div className="studio-actions">
        <Button variant="ghost" disabled={index === 0} onClick={() => dispatch({ type: 'moveStep', coverage, index, delta: -1 })}>
          {t('studio.pricingEditor.moveUp', { n })}
        </Button>
        <Button
          variant="ghost"
          disabled={index === count - 1}
          onClick={() => dispatch({ type: 'moveStep', coverage, index, delta: 1 })}
        >
          {t('studio.pricingEditor.moveDown', { n })}
        </Button>
        <Button variant="ghost" onClick={() => dispatch({ type: 'removeStep', coverage, index })}>
          {t('studio.pricingEditor.removeStep', { n })}
        </Button>
      </div>
    </fieldset>
  );
}

interface StepsEditorProps {
  coverage: string;
  name: string;
  /** Rang du composant de la garantie dans le modèle, -1 s'il n'en a pas encore. */
  componentIndex: number;
  steps: readonly PricingStep[];
  tables: readonly string[];
  variables: readonly PricingVariable[];
  errors: Map<string, string>;
  dispatch: Dispatch<PricingAction>;
}

/** Étapes de calcul d'une garantie, dans l'ordre d'exécution, et ajout d'une étape d'un type choisi. */
export function StepsEditor({
  coverage,
  name,
  componentIndex,
  steps,
  tables,
  variables,
  errors,
  dispatch,
}: StepsEditorProps) {
  const { t } = useTranslation();
  const [next, setNext] = useState<StepType>('TABLE');
  const base = `/pricing/coverages/${componentIndex}`;
  const at = (path: string) => (componentIndex < 0 ? undefined : errors.get(path === '' ? base : `${base}/${path}`));
  const general = at('') ?? at('coverage') ?? at('steps');

  return (
    <fieldset className="studio-fieldset">
      <legend>{t('studio.pricingEditor.steps', { coverage: name })}</legend>
      {general ? <p className="studio-field-error">{general}</p> : null}
      {steps.length === 0 ? <p>{t('studio.pricingEditor.noStep')}</p> : null}
      {steps.map((step, index) => (
        <StepEditor
          key={index}
          coverage={coverage}
          step={step}
          index={index}
          count={steps.length}
          tables={tables}
          variables={variables}
          at={at}
          dispatch={dispatch}
        />
      ))}
      <div className="studio-row">
        <SelectField
          label={t('studio.pricingEditor.newStep')}
          value={next}
          options={STEP_TYPES.map((type) => ({ value: type, label: t(`studio.pricingEditor.stepType.${type}`) }))}
          onChange={setNext}
        />
        <Button variant="secondary" onClick={() => dispatch({ type: 'addStep', coverage, step: next })}>
          {t('studio.pricingEditor.addStep')}
        </Button>
      </div>
    </fieldset>
  );
}
