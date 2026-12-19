import type { DecisionTable, PricingVariable } from '@skyrocket/api-client';
import { Button } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import type { Dispatch } from 'react';
import { bilingual } from './definition-state';
import { CellField, CheckboxField, SelectField, TextField } from './fields';
import type { PricingAction } from './pricing-state';

const POLICIES = ['UNIQUE', 'FIRST', 'SUM'] as const;

/** Pointeurs affichés par l'éditeur d'une table (les autres vont dans l'alerte). */
export function tablePointers(table: DecisionTable, index: number): string[] {
  const at = `/pricing/tables/${index}`;
  const pointers = [at, `${at}/code`, `${at}/label`, `${at}/label/fr`, `${at}/label/en`, `${at}/hitPolicy`, `${at}/default`];
  pointers.push(`${at}/inputs`, ...(table.inputs ?? []).map((_, column) => `${at}/inputs/${column}`));
  (table.rows ?? []).forEach((row, rowIndex) => {
    pointers.push(`${at}/rows/${rowIndex}/result`);
    row.when.forEach((_, column) => pointers.push(`${at}/rows/${rowIndex}/when/${column}`));
  });
  return pointers;
}

interface TableEditorProps {
  table: DecisionTable;
  index: number;
  variables: readonly PricingVariable[];
  errors: Map<string, string>;
  dispatch: Dispatch<PricingAction>;
}

/**
 * Table de décision : code, libellé, règle de sélection, valeur par défaut, entrées cochées parmi
 * les variables, puis une grille d'une ligne par condition (une cellule par entrée, un résultat).
 */
export function TableEditor({ table, index, variables, errors, dispatch }: TableEditorProps) {
  const { t } = useTranslation();
  const at = (path: string) => errors.get(`/pricing/tables/${index}/${path}`);
  const update = (changes: Partial<DecisionTable>) => dispatch({ type: 'updateTable', index, changes });
  const inputs = table.inputs ?? [];
  const rows = table.rows ?? [];
  const candidates = [...new Set([...variables.map((variable) => variable.code), ...inputs])].filter((code) => code !== '');
  const inputsError =
    at('inputs') ?? inputs.map((_, column) => at(`inputs/${column}`)).find((message) => message !== undefined);

  function toggle(code: string, checked: boolean) {
    dispatch({
      type: 'setTableInputs',
      tableIndex: index,
      inputs: candidates.filter((candidate) => (candidate === code ? checked : inputs.includes(candidate))),
    });
  }

  return (
    <fieldset className="studio-fieldset">
      <legend>{t('studio.pricingEditor.table', { n: index + 1 })}</legend>
      {errors.get(`/pricing/tables/${index}`) ? (
        <p className="studio-field-error">{errors.get(`/pricing/tables/${index}`)}</p>
      ) : null}
      <div className="studio-grid">
        <TextField label={t('studio.editor.code')} value={table.code} error={at('code')} onChange={(code) => update({ code })} />
        <TextField
          label={t('studio.editor.labelFr')}
          value={table.label?.fr ?? ''}
          error={at('label/fr') ?? at('label')}
          onChange={(fr) => update({ label: bilingual(fr, table.label?.en) })}
        />
        <TextField
          label={t('studio.editor.labelEn')}
          value={table.label?.en ?? ''}
          error={at('label/en')}
          onChange={(en) => update({ label: bilingual(table.label?.fr ?? '', en) })}
        />
        <SelectField
          label={t('studio.pricingEditor.hitPolicy')}
          value={table.hitPolicy}
          error={at('hitPolicy')}
          options={POLICIES.map((policy) => ({ value: policy, label: `${policy} (${t(`studio.pricing.hitPolicy.${policy}`)})` }))}
          onChange={(hitPolicy) => update({ hitPolicy })}
        />
        <TextField
          label={t('studio.pricingEditor.default')}
          value={table.default ?? ''}
          error={at('default')}
          inputMode="decimal"
          onChange={(value) => update({ default: value })}
        />
      </div>
      <fieldset className="studio-fieldset">
        <legend>{t('studio.pricingEditor.inputs')}</legend>
        {candidates.length === 0 ? <p>{t('studio.pricingEditor.noVariable')}</p> : null}
        {candidates.map((code) => (
          <CheckboxField key={code} label={code} checked={inputs.includes(code)} onChange={(checked) => toggle(code, checked)} />
        ))}
        {inputsError ? <p className="studio-field-error">{inputsError}</p> : null}
      </fieldset>
      <table className="studio-table" aria-label={t('studio.pricingEditor.rows', { n: index + 1 })}>
        <thead>
          <tr>
            {inputs.map((input) => (
              <th key={input} scope="col">
                {input}
              </th>
            ))}
            <th scope="col">{t('studio.pricing.result')}</th>
            <th scope="col" />
          </tr>
        </thead>
        <tbody>
          {rows.map((row, rowIndex) => (
            <tr key={rowIndex}>
              {row.when.map((cell, column) => (
                <td key={column}>
                  <CellField
                    label={t('studio.pricingEditor.cell', { row: rowIndex + 1, column: inputs[column] ?? column + 1 })}
                    value={cell}
                    error={at(`rows/${rowIndex}/when/${column}`) ?? (column === 0 ? at(`rows/${rowIndex}/when`) : undefined)}
                    onChange={(text) => dispatch({ type: 'updateCell', tableIndex: index, rowIndex, column, text })}
                  />
                </td>
              ))}
              <td>
                <CellField
                  label={t('studio.pricingEditor.cell', { row: rowIndex + 1, column: t('studio.pricing.result') })}
                  value={row.result}
                  error={at(`rows/${rowIndex}/result`)}
                  inputMode="decimal"
                  onChange={(result) => dispatch({ type: 'updateRowResult', tableIndex: index, rowIndex, result })}
                />
              </td>
              <td>
                <Button variant="ghost" onClick={() => dispatch({ type: 'removeRow', tableIndex: index, rowIndex })}>
                  {t('studio.pricingEditor.removeRow', { n: rowIndex + 1 })}
                </Button>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
      <div className="studio-actions">
        <Button variant="secondary" onClick={() => dispatch({ type: 'addRow', tableIndex: index })}>
          {t('studio.pricingEditor.addRow')}
        </Button>
        <Button variant="ghost" onClick={() => dispatch({ type: 'removeTable', index })}>
          {t('studio.pricingEditor.removeTable', { n: index + 1 })}
        </Button>
      </div>
    </fieldset>
  );
}
