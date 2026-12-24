import type {
  CoveragePricing,
  DecisionTable,
  InstalmentOption,
  PricingModel,
  PricingProperty,
  PricingRule,
  PricingStep,
  PricingTest,
  PricingVariable,
} from '@skyrocket/api-client';

export type StepType = PricingStep['type'];
export type Factor = NonNullable<PricingStep['factors']>[number];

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
  | { type: 'setTableInputs'; tableIndex: number; inputs: string[] }
  | { type: 'addStep'; coverage: string; step: StepType }
  | { type: 'updateStep'; coverage: string; index: number; changes: Partial<PricingStep> }
  | { type: 'moveStep'; coverage: string; index: number; delta: -1 | 1 }
  | { type: 'removeStep'; coverage: string; index: number }
  | { type: 'addFactor'; coverage: string; index: number }
  | { type: 'updateFactor'; coverage: string; index: number; factorIndex: number; changes: Partial<Factor> }
  | { type: 'removeFactor'; coverage: string; index: number; factorIndex: number }
  | { type: 'addTest'; test: PricingTest }
  | { type: 'updateTest'; index: number; changes: Partial<PricingTest> }
  | { type: 'setTestInput'; index: number; variable: PricingVariable; value: string | boolean }
  | { type: 'setExpected'; index: number; coverage: string | 'total' | 'invoiceTotal'; amount: string }
  | { type: 'removeTest'; index: number }
  | { type: 'addProperty'; property: PricingProperty }
  | { type: 'updateProperty'; index: number; changes: Partial<PricingProperty> }
  | { type: 'removeProperty'; index: number }
  | { type: 'addRule'; rule: PricingRule }
  | { type: 'updateRule'; index: number; changes: Partial<PricingRule> }
  | { type: 'removeRule'; index: number }
  | { type: 'setTerm'; variable: string }
  | { type: 'setInstalmentVariable'; variable: string }
  | { type: 'addInstalmentOption' }
  | { type: 'updateInstalmentOption'; index: number; changes: Partial<InstalmentOption> }
  | { type: 'removeInstalmentOption'; index: number };

/** Périodes de fractionnement admises, en mois : les diviseurs de 12. */
export const INSTALMENT_PERIODS = [1, 2, 3, 4, 6, 12] as const;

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

/** Étape neuve d'un type : la prime pour destination, les autres champs à saisir. */
export function emptyStep(type: StepType): PricingStep {
  switch (type) {
    case 'TABLE':
      return { type, table: '', into: 'premium' };
    case 'FORMULA':
      return { type, expression: '', into: 'premium' };
    case 'COEFFICIENTS':
      return { type, factors: [] };
    case 'ADJUSTMENT':
      return { type, variable: '' };
    case 'FLOOR':
      return { type, minimum: '' };
    case 'DURATION':
      return { type };
  }
}

/** Propriété neuve : premier jeu de test et première variable numérique, prime totale qui ne diminue pas. */
export function emptyProperty(test: string, variable: string): PricingProperty {
  return { code: '', test, variable, values: [], target: 'TOTAL', direction: 'NON_DECREASING' };
}

const PROPERTY_VALUE = /^-?\d+([.,]\d+)?$/;

/**
 * Valeurs d'une propriété saisies séparées par « ; » (virgule décimale admise) : la liste de nombres, ou
 * undefined si une valeur n'est pas un nombre. Les valeurs vides sont ignorées.
 */
export function propertyValues(text: string): number[] | undefined {
  const parts = text
    .split(';')
    .map((part) => part.trim())
    .filter((part) => part !== '');
  if (parts.some((part) => !PROPERTY_VALUE.test(part))) {
    return undefined;
  }
  return parts.map((part) => Number(part.replace(',', '.')));
}

/** Règle neuve : un renvoi de niveau 1, code, condition et message à saisir. */
export function emptyRule(): PricingRule {
  return { code: '', effect: 'REFERRAL', condition: '', message: { fr: '' }, level: 1 };
}

export function emptyTest(plan: string): PricingTest {
  return { code: '', plan, options: [], inputs: {}, expected: { coverages: {}, total: '' } };
}

const DECIMAL = /^-?\d+(\.\d+)?$/;

/**
 * Valeur d'un jeu de test typée selon sa variable : nombre JSON pour NUMBER (virgule décimale
 * admise), texte pour TEXT, booléen pour BOOLEAN ; undefined pour un champ vide. Une saisie qui
 * n'est pas un nombre reste du texte, que le serveur refuse au bon pointeur.
 */
export function testInputValue(variable: PricingVariable, value: string | boolean): number | string | boolean | undefined {
  if (typeof value === 'boolean') {
    return value;
  }
  if (value.trim() === '') {
    return undefined;
  }
  if (variable.type === 'NUMBER') {
    const decimal = value.trim().replace(',', '.');
    return DECIMAL.test(decimal) ? Number(decimal) : value;
  }
  return value;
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

/** Applique `update` aux étapes d'une garantie ; crée son composant au besoin, le retire s'il n'a plus d'étape. */
function withSteps(state: PricingModel, coverage: string, update: (steps: PricingStep[]) => PricingStep[]): PricingModel {
  const components = state.coverages ?? [];
  const index = components.findIndex((component) => component.coverage === coverage);
  const steps = update(index >= 0 ? components[index]!.steps : []);
  if (index >= 0 && steps === components[index]!.steps) {
    return state;
  }
  const component: CoveragePricing = { coverage, steps };
  if (index < 0) {
    return steps.length > 0 ? { ...state, coverages: [...components, component] } : state;
  }
  return {
    ...state,
    coverages: steps.length > 0 ? replaceAt(components, index, component) : removeAt(components, index),
  };
}

function withStep(state: PricingModel, coverage: string, index: number, update: (step: PricingStep) => PricingStep): PricingModel {
  return withSteps(state, coverage, (steps) => {
    const step = steps[index];
    return step ? replaceAt(steps, index, update(step)) : steps;
  });
}

/**
 * Un plancher a soit un montant fixe, soit la source JURISDICTION_PACK : choisir l'un retire l'autre. Une durée
 * sans table est au prorata.
 */
function mergeStep(step: PricingStep, changes: Partial<PricingStep>): PricingStep {
  const merged: PricingStep = { ...step, ...changes };
  if (merged.type === 'DURATION' && !merged.table) {
    delete merged.table;
  }
  if (changes.source !== undefined) {
    delete merged.minimum;
  } else if (changes.minimum !== undefined) {
    delete merged.source;
  }
  return merged;
}

function withTest(state: PricingModel, index: number, update: (test: PricingTest) => PricingTest): PricingModel {
  const tests = state.tests ?? [];
  const test = tests[index];
  return test ? { ...state, tests: replaceAt(tests, index, update(test)) } : state;
}

/** Propriété fusionnée : un libellé vide est retiré. */
function mergeProperty(property: PricingProperty, changes: Partial<PricingProperty>): PricingProperty {
  const merged: PricingProperty = { ...property, ...changes };
  if (merged.label === undefined || (merged.label.fr === '' && !merged.label.en)) {
    delete merged.label;
  }
  return merged;
}

/** Règle fusionnée : le niveau ne vaut que pour un renvoi (niveau 1 par défaut). */
function mergeRule(rule: PricingRule, changes: Partial<PricingRule>): PricingRule {
  const merged: PricingRule = { ...rule, ...changes };
  if (merged.effect !== 'REFERRAL') {
    delete merged.level;
  } else if (merged.level === undefined) {
    merged.level = 1;
  }
  return merged;
}

function mergeTest(test: PricingTest, changes: Partial<PricingTest>): PricingTest {
  const merged: PricingTest = { ...test, ...changes };
  if (changes.plan !== undefined && changes.plan !== test.plan && changes.options === undefined) {
    merged.options = [];
  }
  if (merged.tolerance === undefined || merged.tolerance === '') {
    delete merged.tolerance;
  }
  if (merged.label === undefined || (merged.label.fr === '' && !merged.label.en)) {
    delete merged.label;
  }
  return merged;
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
        ...(state.properties
          ? {
              properties: state.properties.map((property) =>
                property.variable === previous.code ? { ...property, variable: next.code } : property,
              ),
            }
          : {}),
        coverages: (state.coverages ?? []).map((component) => ({
          ...component,
          steps: component.steps.map((step) =>
            step.variable === previous.code ? { ...step, variable: next.code } : step,
          ),
        })),
        ...(state.term?.variable === previous.code ? { term: { variable: next.code } } : {}),
        ...(state.instalments?.variable === previous.code
          ? { instalments: { ...state.instalments, variable: next.code } }
          : {}),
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
    case 'addStep':
      return withSteps(state, action.coverage, (steps) => [...steps, emptyStep(action.step)]);
    case 'updateStep':
      return withStep(state, action.coverage, action.index, (step) => mergeStep(step, action.changes));
    case 'moveStep':
      return withSteps(state, action.coverage, (steps) => {
        const target = action.index + action.delta;
        const moved = steps[action.index];
        const other = steps[target];
        if (!moved || !other) {
          return steps;
        }
        return replaceAt(replaceAt(steps, action.index, other), target, moved);
      });
    case 'removeStep':
      return withSteps(state, action.coverage, (steps) => removeAt(steps, action.index));
    case 'addFactor':
      return withStep(state, action.coverage, action.index, (step) => ({
        ...step,
        factors: [...(step.factors ?? []), { code: '', when: '', factor: '' }],
      }));
    case 'updateFactor':
      return withStep(state, action.coverage, action.index, (step) => {
        const factors = step.factors ?? [];
        const factor = factors[action.factorIndex];
        return factor ? { ...step, factors: replaceAt(factors, action.factorIndex, { ...factor, ...action.changes }) } : step;
      });
    case 'removeFactor':
      return withStep(state, action.coverage, action.index, (step) => ({
        ...step,
        factors: removeAt(step.factors ?? [], action.factorIndex),
      }));
    case 'addTest':
      return { ...state, tests: [...(state.tests ?? []), action.test] };
    case 'updateTest':
      return withTest(state, action.index, (test) => mergeTest(test, action.changes));
    case 'setTestInput':
      return withTest(state, action.index, (test) => {
        const { [action.variable.code]: _previous, ...others } = test.inputs ?? {};
        const value = testInputValue(action.variable, action.value);
        return { ...test, inputs: value === undefined ? others : { ...others, [action.variable.code]: value } };
      });
    case 'setExpected':
      return withTest(state, action.index, (test) => {
        if (action.coverage === 'total') {
          return { ...test, expected: { ...test.expected, total: action.amount } };
        }
        if (action.coverage === 'invoiceTotal') {
          const { invoiceTotal: _previous, ...expected } = test.expected;
          return { ...test, expected: action.amount === '' ? expected : { ...expected, invoiceTotal: action.amount } };
        }
        const { [action.coverage]: _previous, ...others } = test.expected.coverages ?? {};
        return {
          ...test,
          expected: {
            ...test.expected,
            coverages: action.amount === '' ? others : { ...others, [action.coverage]: action.amount },
          },
        };
      });
    case 'setTerm': {
      const { term: _term, ...rest } = state;
      return action.variable === '' ? rest : { ...state, term: { variable: action.variable } };
    }
    case 'setInstalmentVariable': {
      const { instalments, ...rest } = state;
      return action.variable === ''
        ? rest
        : { ...state, instalments: { variable: action.variable, options: instalments?.options ?? [] } };
    }
    case 'addInstalmentOption':
      return state.instalments
        ? {
            ...state,
            instalments: {
              ...state.instalments,
              options: [...state.instalments.options, { value: '', months: 12, loading: '0' }],
            },
          }
        : state;
    case 'updateInstalmentOption': {
      const option = state.instalments?.options[action.index];
      return state.instalments && option
        ? {
            ...state,
            instalments: {
              ...state.instalments,
              options: replaceAt(state.instalments.options, action.index, { ...option, ...action.changes }),
            },
          }
        : state;
    }
    case 'removeInstalmentOption':
      return state.instalments
        ? { ...state, instalments: { ...state.instalments, options: removeAt(state.instalments.options, action.index) } }
        : state;
    case 'removeTest':
      return { ...state, tests: removeAt(state.tests ?? [], action.index) };
    case 'addProperty':
      return { ...state, properties: [...(state.properties ?? []), action.property] };
    case 'updateProperty': {
      const properties = state.properties ?? [];
      const property = properties[action.index];
      return property
        ? { ...state, properties: replaceAt(properties, action.index, mergeProperty(property, action.changes)) }
        : state;
    }
    case 'removeProperty': {
      const properties = removeAt(state.properties ?? [], action.index);
      if (properties.length > 0) {
        return { ...state, properties };
      }
      const { properties: _removed, ...rest } = state;
      return rest;
    }
    case 'addRule':
      return { ...state, rules: [...(state.rules ?? []), action.rule] };
    case 'updateRule': {
      const rules = state.rules ?? [];
      const rule = rules[action.index];
      return rule ? { ...state, rules: replaceAt(rules, action.index, mergeRule(rule, action.changes)) } : state;
    }
    case 'removeRule': {
      const rules = removeAt(state.rules ?? [], action.index);
      if (rules.length > 0) {
        return { ...state, rules };
      }
      const { rules: _removed, ...rest } = state;
      return rest;
    }
  }
}
