import type { PricingVariable } from '@skyrocket/api-client';
import { Button } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import type { Dispatch } from 'react';
import { bilingual } from './definition-state';
import { CommaListField, SelectField, TextField } from './fields';
import type { PricingAction } from './pricing-state';

const TYPES = ['NUMBER', 'TEXT', 'BOOLEAN'] as const;
const FIELDS = ['code', 'label', 'label/fr', 'label/en', 'type', 'values', 'minimum', 'maximum'];

/** Pointeurs affichés par l'éditeur d'une variable (les autres vont dans l'alerte). */
export function variablePointers(variable: PricingVariable, index: number): string[] {
  const at = `/pricing/variables/${index}`;
  return [at, ...FIELDS.map((field) => `${at}/${field}`), ...(variable.values ?? []).map((_, value) => `${at}/values/${value}`)];
}

/** Premier message parmi ceux d'une liste de pointeurs. */
function firstError(errors: Map<string, string>, pointers: string[]): string | undefined {
  return pointers.map((pointer) => errors.get(pointer)).find((message) => message !== undefined);
}

interface VariableEditorProps {
  variable: PricingVariable;
  index: number;
  errors: Map<string, string>;
  dispatch: Dispatch<PricingAction>;
}

/** Variable tarifaire : code, libellé bilingue, type et domaine (bornes d'un nombre, valeurs d'un texte). */
export function VariableEditor({ variable, index, errors, dispatch }: VariableEditorProps) {
  const { t } = useTranslation();
  const at = (path: string) => errors.get(`/pricing/variables/${index}/${path}`);
  const update = (changes: Partial<PricingVariable>) => dispatch({ type: 'updateVariable', index, changes });

  return (
    <fieldset className="studio-fieldset">
      <legend>{t('studio.pricingEditor.variable', { n: index + 1 })}</legend>
      {errors.get(`/pricing/variables/${index}`) ? (
        <p className="studio-field-error">{errors.get(`/pricing/variables/${index}`)}</p>
      ) : null}
      <div className="studio-grid">
        <TextField label={t('studio.editor.code')} value={variable.code} error={at('code')} onChange={(code) => update({ code })} />
        <TextField
          label={t('studio.editor.labelFr')}
          value={variable.label.fr}
          error={at('label/fr') ?? at('label')}
          onChange={(fr) => update({ label: bilingual(fr, variable.label.en) })}
        />
        <TextField
          label={t('studio.editor.labelEn')}
          value={variable.label.en ?? ''}
          error={at('label/en')}
          onChange={(en) => update({ label: bilingual(variable.label.fr, en) })}
        />
        <SelectField
          label={t('studio.pricingEditor.type')}
          value={variable.type}
          error={at('type')}
          options={TYPES.map((type) => ({ value: type, label: t(`studio.pricing.type.${type}`) }))}
          onChange={(type) => update({ type })}
        />
        {variable.type === 'NUMBER' ? (
          <>
            <TextField
              label={t('studio.pricingEditor.minimum')}
              value={variable.minimum ?? ''}
              error={at('minimum')}
              inputMode="decimal"
              onChange={(minimum) => update({ minimum })}
            />
            <TextField
              label={t('studio.pricingEditor.maximum')}
              value={variable.maximum ?? ''}
              error={at('maximum')}
              inputMode="decimal"
              onChange={(maximum) => update({ maximum })}
            />
          </>
        ) : null}
        {variable.type === 'TEXT' ? (
          <CommaListField
            label={t('studio.pricingEditor.values')}
            values={variable.values ?? []}
            error={firstError(errors, variablePointers(variable, index).filter((pointer) => pointer.includes('/values')))}
            onChange={(values) => update({ values })}
          />
        ) : null}
      </div>
      <Button variant="ghost" onClick={() => dispatch({ type: 'removeVariable', index })}>
        {t('studio.pricingEditor.removeVariable', { n: index + 1 })}
      </Button>
    </fieldset>
  );
}
