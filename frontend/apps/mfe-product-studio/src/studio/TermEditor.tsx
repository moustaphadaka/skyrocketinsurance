import type { PricingModel, PricingVariable } from '@skyrocket/api-client';
import { Button } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import type { Dispatch } from 'react';
import { SelectField, TextField } from './fields';
import { INSTALMENT_PERIODS, type PricingAction } from './pricing-state';

const OPTION_FIELDS = ['', '/value', '/months', '/loading'];

/** Pointeurs affichés par l'éditeur de la durée et du fractionnement (les autres vont dans l'alerte). */
export function termPointers(pricing: PricingModel): string[] {
  const pointers = ['/pricing/term', '/pricing/term/variable', '/pricing/instalments', '/pricing/instalments/variable'];
  pointers.push('/pricing/instalments/options');
  (pricing.instalments?.options ?? []).forEach((_, index) =>
    pointers.push(...OPTION_FIELDS.map((field) => `/pricing/instalments/options/${index}${field}`)),
  );
  return pointers;
}

/** Codes des variables d'un type, plus la valeur courante si elle n'en est pas, précédés du choix vide. */
function variableOptions(
  variables: readonly PricingVariable[],
  type: PricingVariable['type'],
  current: string,
  empty: string,
): { value: string; label: string }[] {
  const codes = variables.filter((variable) => variable.type === type && variable.code !== '').map((variable) => variable.code);
  return [...new Set(['', ...codes, current])].map((code) => ({ value: code, label: code === '' ? empty : code }));
}

interface TermEditorProps {
  pricing: PricingModel;
  errors: Map<string, string>;
  dispatch: Dispatch<PricingAction>;
}

/**
 * Durée et fractionnement du modèle tarifaire : variable NUMBER de durée (aucune : 12 mois), variable TEXT de
 * fractionnement et, pour chacune de ses valeurs proposées, la période en mois et la majoration en pourcentage.
 */
export function TermEditor({ pricing, errors, dispatch }: TermEditorProps) {
  const { t } = useTranslation();
  const variables = pricing.variables ?? [];
  const term = pricing.term?.variable ?? '';
  const instalments = pricing.instalments;
  const instalmentVariable = variables.find((variable) => variable.code === instalments?.variable);
  const general =
    errors.get('/pricing/term') ?? errors.get('/pricing/instalments') ?? errors.get('/pricing/instalments/options');

  return (
    <fieldset className="studio-fieldset">
      <legend>{t('studio.pricingEditor.term.title')}</legend>
      {general ? <p className="studio-field-error">{general}</p> : null}
      <div className="studio-grid">
        <SelectField
          label={t('studio.pricingEditor.term.variable')}
          value={term}
          error={errors.get('/pricing/term/variable')}
          options={variableOptions(variables, 'NUMBER', term, t('studio.pricingEditor.term.none'))}
          onChange={(variable) => dispatch({ type: 'setTerm', variable })}
        />
        <SelectField
          label={t('studio.pricingEditor.term.instalmentVariable')}
          value={instalments?.variable ?? ''}
          error={errors.get('/pricing/instalments/variable')}
          options={variableOptions(
            variables,
            'TEXT',
            instalments?.variable ?? '',
            t('studio.pricingEditor.term.noInstalments'),
          )}
          onChange={(variable) => dispatch({ type: 'setInstalmentVariable', variable })}
        />
      </div>
      {instalments ? (
        <>
          {instalments.options.map((option, index) => {
            const n = index + 1;
            const at = `/pricing/instalments/options/${index}`;
            const values = instalmentVariable?.values ?? [];
            const change = (changes: Partial<typeof option>) =>
              dispatch({ type: 'updateInstalmentOption', index, changes });
            return (
              <div key={index} className="studio-row">
                {values.length > 0 ? (
                  <SelectField
                    label={t('studio.pricingEditor.term.optionValue', { n })}
                    value={option.value}
                    error={errors.get(`${at}/value`) ?? errors.get(at)}
                    options={[...new Set(['', ...values, option.value])].map((value) => ({
                      value,
                      label: value === '' ? t('studio.pricingEditor.none') : value,
                    }))}
                    onChange={(value) => change({ value })}
                  />
                ) : (
                  <TextField
                    label={t('studio.pricingEditor.term.optionValue', { n })}
                    value={option.value}
                    error={errors.get(`${at}/value`) ?? errors.get(at)}
                    onChange={(value) => change({ value })}
                  />
                )}
                <SelectField
                  label={t('studio.pricingEditor.term.optionMonths', { n })}
                  value={String(option.months)}
                  error={errors.get(`${at}/months`)}
                  options={INSTALMENT_PERIODS.map((months) => ({
                    value: String(months),
                    label: t('studio.pricing.months', { count: months }),
                  }))}
                  onChange={(months) => change({ months: Number(months) as typeof option.months })}
                />
                <TextField
                  label={t('studio.pricingEditor.term.optionLoading', { n })}
                  value={option.loading}
                  error={errors.get(`${at}/loading`)}
                  inputMode="decimal"
                  onChange={(loading) => change({ loading })}
                />
                <Button variant="ghost" onClick={() => dispatch({ type: 'removeInstalmentOption', index })}>
                  {t('studio.pricingEditor.term.removeOption', { n })}
                </Button>
              </div>
            );
          })}
          <Button variant="secondary" onClick={() => dispatch({ type: 'addInstalmentOption' })}>
            {t('studio.pricingEditor.term.addOption')}
          </Button>
        </>
      ) : null}
    </fieldset>
  );
}
