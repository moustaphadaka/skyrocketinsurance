import type { PricingProperty, PricingTest, PricingVariable, ProductDefinition } from '@skyrocket/api-client';
import { Button } from '@skyrocket/design-system';
import type { Locale } from '@skyrocket/i18n';
import { useTranslation } from '@skyrocket/i18n/react';
import { useState, type Dispatch } from 'react';
import { bilingual } from './definition-state';
import { SelectField, TextField } from './fields';
import { coverageName, localized } from './labels';
import { propertyValues, type PricingAction } from './pricing-state';

const PROPERTY_FIELDS = ['code', 'label', 'label/fr', 'label/en', 'test', 'variable', 'values', 'target', 'direction'];
const DIRECTIONS = ['NON_DECREASING', 'NON_INCREASING'] as const;

/** Pointeurs affichés par l'éditeur de la propriété `index` (les autres vont dans l'alerte). */
export function propertyPointers(property: PricingProperty, index: number): string[] {
  const at = `/pricing/properties/${index}`;
  return [at, ...PROPERTY_FIELDS.map((field) => `${at}/${field}`), ...property.values.map((_, value) => `${at}/values/${value}`)];
}

/** Texte affiché des valeurs : séparées par « ; », virgule décimale en français. */
function valuesText(values: readonly number[], locale: Locale): string {
  return values.map((value) => (locale === 'fr' ? String(value).replace('.', ',') : String(value))).join(' ; ');
}

interface PropertyEditorProps {
  property: PricingProperty;
  index: number;
  definition: ProductDefinition;
  tests: readonly PricingTest[];
  variables: readonly PricingVariable[];
  locale: Locale;
  errors: Map<string, string>;
  dispatch: Dispatch<PricingAction>;
}

/**
 * Propriété : code, libellé, jeu de test de base, variable numérique qui prend les valeurs saisies dans l'ordre,
 * prime contrôlée (total ou une garantie) et sens attendu. Une saisie de valeurs qui n'est pas une liste de
 * nombres reste affichée en erreur et n'est pas reportée dans le modèle.
 */
function PropertyEditor({ property, index, definition, tests, variables, locale, errors, dispatch }: PropertyEditorProps) {
  const { t } = useTranslation();
  // Texte saisi, avec la liste de valeurs du modèle qu'il accompagne : dès que la liste change ailleurs
  // (rechargement, retrait d'une propriété qui décale les suivantes), le texte est relu dans le modèle.
  const [draft, setDraft] = useState<{ text: string; values: readonly number[] } | null>(null);
  const current = draft?.values === property.values ? draft : null;
  const text = current ? current.text : valuesText(property.values, locale);
  const invalid = current !== null && propertyValues(current.text) === undefined;
  const at = (path: string) => errors.get(`/pricing/properties/${index}/${path}`);
  const update = (changes: Partial<PricingProperty>) => dispatch({ type: 'updateProperty', index, changes });
  const general = errors.get(`/pricing/properties/${index}`);
  const valueError = property.values.map((_, value) => at(`values/${value}`)).find((message) => message !== undefined);

  const testCodes = [...new Set([...tests.map((test) => test.code).filter((code) => code !== ''), property.test])];
  const numeric = variables.filter((variable) => variable.type === 'NUMBER' && variable.code !== '');
  const variableOptions = [...new Set([...numeric.map((variable) => variable.code), property.variable])].map((code) => {
    const known = numeric.find((variable) => variable.code === code);
    return { value: code, label: known ? localized(known.label, locale) || code : code || t('studio.pricingEditor.none') };
  });
  const targets = [
    ...new Set(['TOTAL', ...definition.coverages.map((coverage) => coverage.code).filter((code) => code !== ''), property.target]),
  ];

  function changeValues(entry: string) {
    const values = propertyValues(entry);
    setDraft({ text: entry, values: values ?? property.values });
    if (values !== undefined) {
      update({ values });
    }
  }

  return (
    <fieldset className="studio-fieldset">
      <legend>{t('studio.pricingEditor.property', { n: index + 1 })}</legend>
      {general ? <p className="studio-field-error">{general}</p> : null}
      <div className="studio-grid">
        <TextField label={t('studio.editor.code')} value={property.code} error={at('code')} onChange={(code) => update({ code })} />
        <TextField
          label={t('studio.editor.labelFr')}
          value={property.label?.fr ?? ''}
          error={at('label/fr') ?? at('label')}
          onChange={(fr) => update({ label: bilingual(fr, property.label?.en) })}
        />
        <TextField
          label={t('studio.editor.labelEn')}
          value={property.label?.en ?? ''}
          error={at('label/en')}
          onChange={(en) => update({ label: bilingual(property.label?.fr ?? '', en) })}
        />
        <SelectField
          label={t('studio.pricingEditor.propertyTest')}
          value={property.test}
          error={at('test')}
          options={testCodes.map((code) => ({ value: code, label: code || t('studio.pricingEditor.none') }))}
          onChange={(test) => update({ test })}
        />
        <SelectField
          label={t('studio.pricingEditor.propertyVariable')}
          value={property.variable}
          error={at('variable')}
          options={variableOptions}
          onChange={(variable) => update({ variable })}
        />
        <TextField
          label={t('studio.pricingEditor.propertyValues')}
          value={text}
          error={invalid ? t('studio.pricingEditor.propertyValuesInvalid') : (at('values') ?? valueError)}
          inputMode="decimal"
          onChange={changeValues}
        />
        <SelectField
          label={t('studio.pricingEditor.propertyTarget')}
          value={property.target}
          error={at('target')}
          options={targets.map((code) => ({
            value: code,
            label: code === 'TOTAL' ? t('studio.pricingEditor.propertyTotal') : coverageName(definition.coverages, code, locale),
          }))}
          onChange={(target) => update({ target })}
        />
        <SelectField
          label={t('studio.pricingEditor.propertyDirection')}
          value={property.direction}
          error={at('direction')}
          options={DIRECTIONS.map((direction) => ({ value: direction, label: t(`studio.pricingEditor.directions.${direction}`) }))}
          onChange={(direction) => update({ direction: direction as PricingProperty['direction'] })}
        />
      </div>
      <Button variant="ghost" onClick={() => dispatch({ type: 'removeProperty', index })}>
        {t('studio.pricingEditor.removeProperty', { n: index + 1 })}
      </Button>
    </fieldset>
  );
}

interface PropertiesEditorProps {
  properties: readonly PricingProperty[];
  definition: ProductDefinition;
  tests: readonly PricingTest[];
  variables: readonly PricingVariable[];
  locale: Locale;
  errors: Map<string, string>;
  dispatch: Dispatch<PricingAction>;
  onAdd: () => void;
}

/** Tests de propriétés du modèle tarifaire (§4.3) : chaque propriété, puis « Ajouter une propriété ». */
export function PropertiesEditor({ properties, definition, tests, variables, locale, errors, dispatch, onAdd }: PropertiesEditorProps) {
  const { t } = useTranslation();
  return (
    <>
      <h3>{t('studio.pricingEditor.properties')}</h3>
      <p>{t('studio.pricingEditor.propertiesHint')}</p>
      {properties.map((property, index) => (
        <PropertyEditor
          key={index}
          property={property}
          index={index}
          definition={definition}
          tests={tests}
          variables={variables}
          locale={locale}
          errors={errors}
          dispatch={dispatch}
        />
      ))}
      <Button variant="secondary" onClick={onAdd}>
        {t('studio.pricingEditor.addProperty')}
      </Button>
    </>
  );
}
