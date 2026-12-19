import type { DecisionTable, PricingModel, PricingTest, PricingVariable } from '@skyrocket/api-client';

export type PricingAction =
  | { type: 'reset'; pricing: PricingModel }
  | { type: 'addVariable'; variable: PricingVariable }
  | { type: 'updateVariable'; index: number; changes: Partial<PricingVariable> }
  | { type: 'removeVariable'; index: number }
  | { type: 'addTable'; table: DecisionTable }
  | { type: 'updateTable'; index: number; changes: Partial<DecisionTable> }
  | { type: 'removeTable'; index: number }
  | { type: 'addRow'; tableIndex: number }
  | { type: 'updateCell'; tableIndex: number; rowIndex: number; column: number; text: string }
  | { type: 'updateRowResult'; tableIndex: number; rowIndex: number; result: string }
  | { type: 'removeRow'; tableIndex: number; rowIndex: number }
  | { type: 'setTableInputs'; tableIndex: number; inputs: string[] };

/** Condition qui accepte toute valeur, celle d'une cellule ajoutée. */
export const ANY = '-';

export function emptyPricing(): PricingModel {
  return { variables: [], tables: [], coverages: [], tests: [] };
}

export function emptyVariable(): PricingVariable {
  return { code: '', label: { fr: '' }, type: 'NUMBER' };
}

export function emptyTable(): DecisionTable {
  return { code: '', hitPolicy: 'UNIQUE', inputs: [], rows: [] };
}

function replaceAt<T>(items: readonly T[], index: number, item: T): T[] {
  return items.map((current, position) => (position === index ? item : current));
}

function removeAt<T>(items: readonly T[], index: number): T[] {
  return items.filter((_, position) => position !== index);
}

/** Champs d'une variable qui ne valent que pour certains types. */
const TYPE_FIELDS: Record<PricingVariable['type'], readonly ('values' | 'minimum' | 'maximum')[]> = {
  NUMBER: ['minimum', 'maximum'],
  TEXT: ['values'],
  BOOLEAN: [],
};

/** Variable fusionnée : champs vides ou étrangers à son type retirés. */
function mergeVariable(variable: PricingVariable, changes: Partial<PricingVariable>): PricingVariable {
  const merged: PricingVariable = { ...variable, ...changes };
  for (const field of ['values', 'minimum', 'maximum'] as const) {
    const value = merged[field];
    const empty = value === undefined || value === '' || (Array.isArray(value) && value.length === 0);
    if (empty || !TYPE_FIELDS[merged.type].includes(field)) {
      delete merged[field];
    }
  }
  return merged;
}

function mergeTable(table: DecisionTable, changes: Partial<DecisionTable>): DecisionTable {
  const merged: DecisionTable = { ...table, ...changes };
  if (merged.default === undefined || merged.default === '') {
    delete merged.default;
  }
  if (merged.label === undefined || (merged.label.fr === '' && !merged.label.en)) {
    delete merged.label;
  }
  return merged;
}

function renameTestInput(test: PricingTest, from: string, to: string): PricingTest {
  if (!test.inputs || !(from in test.inputs)) {
    return test;
  }
  return {
    ...test,
    inputs: Object.fromEntries(Object.entries(test.inputs).map(([key, value]) => [key === from ? to : key, value])),
  };
}

function withTable(state: PricingModel, index: number, update: (table: DecisionTable) => DecisionTable): PricingModel {
  const tables = state.tables ?? [];
  const table = tables[index];
  return table ? { ...state, tables: replaceAt(tables, index, update(table)) } : state;
}

function withRow(
  state: PricingModel,
  tableIndex: number,
  rowIndex: number,
  update: (row: NonNullable<DecisionTable['rows']>[number]) => NonNullable<DecisionTable['rows']>[number],
): PricingModel {
  return withTable(state, tableIndex, (table) => {
    const rows = table.rows ?? [];
    const row = rows[rowIndex];
    return row ? { ...table, rows: replaceAt(rows, rowIndex, update(row)) } : table;
  });
}

/**
 * Modifications du modèle tarifaire édité, sans effet de bord. Renommer une variable renomme ses
 * entrées de tables et de jeux de tests ; renommer une table renomme les étapes qui la lisent ;
 * changer les entrées d'une table garde les cellules des colonnes conservées et met « - » ailleurs.
 */
export function pricingReducer(state: PricingModel, action: PricingAction): PricingModel {
  switch (action.type) {
    case 'reset':
      return action.pricing;
    case 'addVariable':
      return { ...state, variables: [...(state.variables ?? []), action.variable] };
    case 'updateVariable': {
      const variables = state.variables ?? [];
      const previous = variables[action.index];
      if (!previous) {
        return state;
      }
      const next = mergeVariable(previous, action.changes);
      const renamedVariable = { ...state, variables: replaceAt(variables, action.index, next) };
      if (next.code === previous.code) {
        return renamedVariable;
      }
      return {
        ...renamedVariable,
        tables: (state.tables ?? []).map((table) => ({
          ...table,
          inputs: (table.inputs ?? []).map((input) => (input === previous.code ? next.code : input)),
        })),
        tests: (state.tests ?? []).map((test) => renameTestInput(test, previous.code, next.code)),
      };
    }
    case 'removeVariable':
      return { ...state, variables: removeAt(state.variables ?? [], action.index) };
    case 'addTable':
      return { ...state, tables: [...(state.tables ?? []), action.table] };
    case 'updateTable': {
      const previous = state.tables?.[action.index];
      if (!previous) {
        return state;
      }
      const next = mergeTable(previous, action.changes);
      const updated = withTable(state, action.index, () => next);
      if (next.code === previous.code) {
        return updated;
      }
      return {
        ...updated,
        coverages: (state.coverages ?? []).map((component) => ({
          ...component,
          steps: component.steps.map((step) =>
            step.type === 'TABLE' && step.table === previous.code ? { ...step, table: next.code } : step,
          ),
        })),
      };
    }
    case 'removeTable':
      return { ...state, tables: removeAt(state.tables ?? [], action.index) };
    case 'addRow':
      return withTable(state, action.tableIndex, (table) => ({
        ...table,
        rows: [...(table.rows ?? []), { when: (table.inputs ?? []).map(() => ANY), result: '' }],
      }));
    case 'updateCell':
      return withRow(state, action.tableIndex, action.rowIndex, (row) => ({
        ...row,
        when: replaceAt(row.when, action.column, action.text),
      }));
    case 'updateRowResult':
      return withRow(state, action.tableIndex, action.rowIndex, (row) => ({ ...row, result: action.result }));
    case 'removeRow':
      return withTable(state, action.tableIndex, (table) => ({
        ...table,
        rows: removeAt(table.rows ?? [], action.rowIndex),
      }));
    case 'setTableInputs':
      return withTable(state, action.tableIndex, (table) => {
        const previous = table.inputs ?? [];
        return {
          ...table,
          inputs: action.inputs,
          rows: (table.rows ?? []).map((row) => ({
            ...row,
            when: action.inputs.map((input) => {
              const column = previous.indexOf(input);
              return column >= 0 ? (row.when[column] ?? ANY) : ANY;
            }),
          })),
        };
      });
  }
}
