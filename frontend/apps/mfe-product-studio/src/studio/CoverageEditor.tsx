import type { Coverage, Currency, Deductible, Limit } from '@skyrocket/api-client';
import { Button } from '@skyrocket/design-system';
import type { Locale } from '@skyrocket/i18n';
import { useTranslation } from '@skyrocket/i18n/react';
import { useId } from 'react';
import { bilingual, freeChannels, type DefinitionAction } from './definition-state';
import { CheckboxField, SelectField, TextField } from './fields';
import { MoneyInput } from './MoneyInput';

const NATURES: Coverage['nature'][] = [
  'LIABILITY',
  'OWN_DAMAGE',
  'THEFT',
  'FIRE',
  'GLASS_BREAKAGE',
  'NATURAL_EVENTS',
  'ELECTRICAL_DAMAGE',
  'WATER_DAMAGE',
  'ASSISTANCE',
  'LEGAL_DEFENCE',
  'DRIVER_PERSONAL_ACCIDENT',
  'PASSENGERS',
];
const BASES: Limit['basis'][] = ['PER_CLAIM', 'PER_YEAR', 'PER_EVENT'];
const LIMIT_TYPES: Limit['type'][] = ['FIXED', 'PERCENT_OF_SUM_INSURED', 'UNLIMITED'];
const DEDUCTIBLE_TYPES: Deductible['type'][] = ['FIXED', 'PERCENT_OF_CLAIM'];

/** Pourcentage saisi : chiffres et un séparateur décimal. */
function cleanPercentage(input: string): string {
  const [whole = '', ...rest] = input.replace(/,/g, '.').replace(/[^\d.]/g, '').split('.');
  return rest.length === 0 ? whole : `${whole}.${rest.join('')}`;
}

/** Copie de `item` où `key` prend `value`, ou disparaît si `value` est vide. */
function withField<T extends object, K extends keyof T>(item: T, key: K, value: T[K] | undefined | ''): T {
  const copy = { ...item };
  if (value === undefined || value === '') {
    delete copy[key];
  } else {
    copy[key] = value;
  }
  return copy;
}

/** Plafond limité aux champs de son type. */
function limitOfType(limit: Limit, type: Limit['type']): Limit {
  const { amount, percentage } = limit;
  const next: Limit = { basis: limit.basis, type };
  if (type === 'FIXED' && amount) {
    next.amount = amount;
  }
  if (type === 'PERCENT_OF_SUM_INSURED' && percentage) {
    next.percentage = percentage;
  }
  return next;
}

/** Franchise limitée aux champs de son type. */
function deductibleOfType(deductible: Deductible, type: Deductible['type']): Deductible {
  const { amount, percentage, minimum, maximum } = deductible;
  const next: Deductible = { type };
  if (type === 'FIXED' && amount) {
    next.amount = amount;
  }
  if (type === 'PERCENT_OF_CLAIM') {
    Object.assign(next, percentage ? { percentage } : {}, minimum ? { minimum } : {}, maximum ? { maximum } : {});
  }
  return next;
}

interface CoverageEditorProps {
  coverage: Coverage;
  index: number;
  currency: Currency;
  locale: Locale;
  errors: Map<string, string>;
  dispatch: (action: DefinitionAction) => void;
}

/** Une garantie : identité, attributs réglementaires, plafonds, franchises et barème de commission par canal. */
export function CoverageEditor({ coverage, index, currency, locale, errors, dispatch }: CoverageEditorProps) {
  const { t } = useTranslation();
  const at = (path: string) => errors.get(`/coverages/${index}/${path}`);
  const update = (changes: Partial<Coverage>) => dispatch({ type: 'updateCoverage', index, changes });
  const limits = coverage.limits ?? [];
  const deductibles = coverage.deductibles ?? [];
  const money = (path: string) => at(path) ?? at(`${path}/amount`);
  const commissions = coverage.commissions ?? [];
  const distributionId = useId();
  const nextChannel = freeChannels(coverage)[0];

  return (
    <fieldset className="studio-fieldset">
      <legend>{t('studio.editor.coverage', { n: index + 1 })}</legend>
      <div className="studio-grid">
        <TextField label={t('studio.editor.code')} value={coverage.code} error={at('code')} onChange={(code) => update({ code })} />
        <TextField
          label={t('studio.editor.labelFr')}
          value={coverage.name.fr}
          error={at('name/fr') ?? at('name')}
          onChange={(fr) => update({ name: bilingual(fr, coverage.name.en) })}
        />
        <TextField
          label={t('studio.editor.labelEn')}
          value={coverage.name.en ?? ''}
          error={at('name/en')}
          onChange={(en) => update({ name: bilingual(coverage.name.fr, en) })}
        />
        <SelectField
          label={t('studio.editor.nature')}
          value={coverage.nature}
          error={at('nature')}
          options={NATURES.map((nature) => ({ value: nature, label: t(`studio.definition.nature.${nature}`) }))}
          onChange={(nature) => update({ nature })}
        />
        <TextField
          label={t('studio.editor.taxCategory')}
          value={coverage.taxCategory ?? ''}
          error={at('taxCategory')}
          onChange={(taxCategory) => update({ taxCategory })}
        />
        <TextField
          label={t('studio.editor.regulatoryCode')}
          value={coverage.regulatoryCode ?? ''}
          error={at('regulatoryCode')}
          onChange={(regulatoryCode) => update({ regulatoryCode })}
        />
        <CheckboxField
          label={t('studio.editor.mandatoryByLaw')}
          checked={coverage.mandatoryByLaw ?? false}
          error={at('mandatoryByLaw')}
          onChange={(mandatoryByLaw) => update({ mandatoryByLaw })}
        />
      </div>

      <h4>{t('studio.definition.columns.limits')}</h4>
      {limits.map((limit, limitIndex) => {
        const n = limitIndex + 1;
        const path = `limits/${limitIndex}`;
        const set = (next: Limit) => dispatch({ type: 'updateLimit', coverageIndex: index, limitIndex, limit: next });
        return (
          <div key={limitIndex} className="studio-row">
            <SelectField
              label={t('studio.editor.limitBasis', { n })}
              value={limit.basis}
              error={at(`${path}/basis`)}
              options={BASES.map((basis) => ({ value: basis, label: t(`studio.definition.basis.${basis}`) }))}
              onChange={(basis) => set({ ...limit, basis })}
            />
            <SelectField
              label={t('studio.editor.limitType', { n })}
              value={limit.type}
              error={at(`${path}/type`)}
              options={LIMIT_TYPES.map((type) => ({ value: type, label: t(`studio.editor.limitTypes.${type}`) }))}
              onChange={(type) => set(limitOfType(limit, type))}
            />
            {limit.type === 'FIXED' ? (
              <MoneyInput
                label={t('studio.editor.limitAmount', { n })}
                value={limit.amount}
                currency={currency}
                locale={locale}
                error={money(`${path}/amount`)}
                onChange={(amount) => set(withField(limit, 'amount', amount))}
              />
            ) : null}
            {limit.type === 'PERCENT_OF_SUM_INSURED' ? (
              <TextField
                label={t('studio.editor.limitPercentage', { n })}
                value={limit.percentage ?? ''}
                inputMode="decimal"
                error={at(`${path}/percentage`)}
                onChange={(percentage) => set(withField(limit, 'percentage', cleanPercentage(percentage)))}
              />
            ) : null}
            <Button variant="ghost" onClick={() => dispatch({ type: 'removeLimit', coverageIndex: index, limitIndex })}>
              {t('studio.editor.removeLimit', { n })}
            </Button>
          </div>
        );
      })}
      <Button
        variant="secondary"
        onClick={() => dispatch({ type: 'addLimit', coverageIndex: index, limit: { basis: 'PER_CLAIM', type: 'FIXED' } })}
      >
        {t('studio.editor.addLimit')}
      </Button>

      <h4>{t('studio.definition.columns.deductibles')}</h4>
      {deductibles.map((deductible, deductibleIndex) => {
        const n = deductibleIndex + 1;
        const path = `deductibles/${deductibleIndex}`;
        const set = (next: Deductible) =>
          dispatch({ type: 'updateDeductible', coverageIndex: index, deductibleIndex, deductible: next });
        return (
          <div key={deductibleIndex} className="studio-row">
            <SelectField
              label={t('studio.editor.deductibleType', { n })}
              value={deductible.type}
              error={at(`${path}/type`)}
              options={DEDUCTIBLE_TYPES.map((type) => ({ value: type, label: t(`studio.editor.deductibleTypes.${type}`) }))}
              onChange={(type) => set(deductibleOfType(deductible, type))}
            />
            {deductible.type === 'FIXED' ? (
              <MoneyInput
                label={t('studio.editor.deductibleAmount', { n })}
                value={deductible.amount}
                currency={currency}
                locale={locale}
                error={money(`${path}/amount`)}
                onChange={(amount) => set(withField(deductible, 'amount', amount))}
              />
            ) : (
              <>
                <TextField
                  label={t('studio.editor.deductiblePercentage', { n })}
                  value={deductible.percentage ?? ''}
                  inputMode="decimal"
                  error={at(`${path}/percentage`)}
                  onChange={(percentage) => set(withField(deductible, 'percentage', cleanPercentage(percentage)))}
                />
                <MoneyInput
                  label={t('studio.editor.deductibleMinimum', { n })}
                  value={deductible.minimum}
                  currency={currency}
                  locale={locale}
                  error={money(`${path}/minimum`)}
                  onChange={(minimum) => set(withField(deductible, 'minimum', minimum))}
                />
                <MoneyInput
                  label={t('studio.editor.deductibleMaximum', { n })}
                  value={deductible.maximum}
                  currency={currency}
                  locale={locale}
                  error={money(`${path}/maximum`)}
                  onChange={(maximum) => set(withField(deductible, 'maximum', maximum))}
                />
              </>
            )}
            <Button
              variant="ghost"
              onClick={() => dispatch({ type: 'removeDeductible', coverageIndex: index, deductibleIndex })}
            >
              {t('studio.editor.removeDeductible', { n })}
            </Button>
          </div>
        );
      })}
      <Button
        variant="secondary"
        onClick={() => dispatch({ type: 'addDeductible', coverageIndex: index, deductible: { type: 'FIXED' } })}
      >
        {t('studio.editor.addDeductible')}
      </Button>

      <div role="group" aria-labelledby={distributionId}>
        <h4 id={distributionId}>{t('studio.editor.distribution')}</h4>
        {commissions.map((rate, commissionIndex) => {
          const n = commissionIndex + 1;
          const path = `commissions/${commissionIndex}`;
          return (
            <div key={commissionIndex} className="studio-row">
              <SelectField
                label={t('studio.editor.commissionChannel', { n })}
                value={rate.channel}
                error={at(`${path}/channel`)}
                options={freeChannels(coverage, rate.channel).map((channel) => ({
                  value: channel,
                  label: t(`studio.definition.channel.${channel}`),
                }))}
                onChange={(channel) =>
                  dispatch({ type: 'updateCommission', coverageIndex: index, commissionIndex, rate: { ...rate, channel } })
                }
              />
              <TextField
                label={t('studio.editor.commissionPercent', { n })}
                value={rate.percent}
                inputMode="decimal"
                error={at(`${path}/percent`)}
                onChange={(percent) =>
                  dispatch({
                    type: 'updateCommission',
                    coverageIndex: index,
                    commissionIndex,
                    rate: { ...rate, percent: cleanPercentage(percent) },
                  })
                }
              />
              <Button
                variant="ghost"
                onClick={() => dispatch({ type: 'removeCommission', coverageIndex: index, commissionIndex })}
              >
                {t('studio.editor.removeCommission', { n })}
              </Button>
            </div>
          );
        })}
        {nextChannel ? (
          <Button
            variant="secondary"
            onClick={() =>
              dispatch({ type: 'addCommission', coverageIndex: index, rate: { channel: nextChannel, percent: '' } })
            }
          >
            {t('studio.editor.addCommission')}
          </Button>
        ) : null}
      </div>

      <div className="studio-row-end">
        <Button variant="ghost" onClick={() => dispatch({ type: 'removeCoverage', index })}>
          {t('studio.editor.removeCoverage', { n: index + 1 })}
        </Button>
      </div>
    </fieldset>
  );
}

/** Pointeurs des champs qu'affiche l'éditeur d'une garantie : les autres erreurs vont dans le résumé. */
export function coveragePointers(coverage: Coverage, index: number): string[] {
  const base = `/coverages/${index}`;
  const pointers = ['code', 'name', 'name/fr', 'name/en', 'nature', 'mandatoryByLaw', 'taxCategory', 'regulatoryCode'].map(
    (path) => `${base}/${path}`,
  );
  (coverage.limits ?? []).forEach((limit, limitIndex) => {
    const shown = ['basis', 'type'];
    if (limit.type === 'FIXED') {
      shown.push('amount', 'amount/amount');
    }
    if (limit.type === 'PERCENT_OF_SUM_INSURED') {
      shown.push('percentage');
    }
    pointers.push(...shown.map((path) => `${base}/limits/${limitIndex}/${path}`));
  });
  (coverage.deductibles ?? []).forEach((deductible, deductibleIndex) => {
    const shown =
      deductible.type === 'FIXED'
        ? ['type', 'amount', 'amount/amount']
        : ['type', 'percentage', 'minimum', 'minimum/amount', 'maximum', 'maximum/amount'];
    pointers.push(...shown.map((path) => `${base}/deductibles/${deductibleIndex}/${path}`));
  });
  (coverage.commissions ?? []).forEach((_, commissionIndex) => {
    pointers.push(...['channel', 'percent'].map((path) => `${base}/commissions/${commissionIndex}/${path}`));
  });
  return pointers;
}
