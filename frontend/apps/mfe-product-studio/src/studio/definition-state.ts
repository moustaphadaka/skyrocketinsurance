import type { Coverage, Deductible, Limit, LocalizedText, Plan, ProductDefinition } from '@skyrocket/api-client';

export type Inclusion = Plan['coverages'][number]['inclusion'];

/** Champs facultatifs d'une garantie : une valeur vide les retire de la définition. */
const OPTIONAL_COVERAGE_FIELDS = ['taxCategory', 'regulatoryCode'] as const;

export type DefinitionAction =
  | { type: 'reset'; definition: ProductDefinition }
  | { type: 'setName'; name: LocalizedText }
  | { type: 'setDescription'; description: LocalizedText | undefined }
  | { type: 'addCoverage'; coverage: Coverage }
  | { type: 'updateCoverage'; index: number; changes: Partial<Coverage> }
  | { type: 'removeCoverage'; index: number }
  | { type: 'addLimit'; coverageIndex: number; limit: Limit }
  | { type: 'updateLimit'; coverageIndex: number; limitIndex: number; limit: Limit }
  | { type: 'removeLimit'; coverageIndex: number; limitIndex: number }
  | { type: 'addDeductible'; coverageIndex: number; deductible: Deductible }
  | { type: 'updateDeductible'; coverageIndex: number; deductibleIndex: number; deductible: Deductible }
  | { type: 'removeDeductible'; coverageIndex: number; deductibleIndex: number }
  | { type: 'addPlan'; plan: Plan }
  | { type: 'updatePlan'; index: number; changes: Partial<Plan> }
  | { type: 'removePlan'; index: number }
  | { type: 'setPlanCoverage'; planIndex: number; coverageCode: string; inclusion: Inclusion | null };

export function emptyCoverage(): Coverage {
  return { code: '', name: { fr: '' }, nature: 'LIABILITY', mandatoryByLaw: false, limits: [], deductibles: [] };
}

export function emptyPlan(): Plan {
  return { code: '', name: { fr: '' }, coverages: [] };
}

/** Texte bilingue sans traduction anglaise vide. */
export function bilingual(fr: string, en: string | undefined): LocalizedText {
  return en ? { fr, en } : { fr };
}

function replaceAt<T>(items: readonly T[], index: number, item: T): T[] {
  return items.map((current, position) => (position === index ? item : current));
}

function removeAt<T>(items: readonly T[], index: number): T[] {
  return items.filter((_, position) => position !== index);
}

function mergeCoverage(coverage: Coverage, changes: Partial<Coverage>): Coverage {
  const merged: Coverage = { ...coverage, ...changes };
  for (const field of OPTIONAL_COVERAGE_FIELDS) {
    if (merged[field] === '' || merged[field] === undefined) {
      delete merged[field];
    }
  }
  return merged;
}

function withCoverage(state: ProductDefinition, index: number, update: (coverage: Coverage) => Coverage): ProductDefinition {
  const coverage = state.coverages[index];
  return coverage ? { ...state, coverages: replaceAt(state.coverages, index, update(coverage)) } : state;
}

/**
 * Modifications de la définition éditée, sans effet de bord : la définition reçue n'est jamais
 * modifiée. Retirer ou renommer une garantie met à jour les formules qui la citent.
 */
export function definitionReducer(state: ProductDefinition, action: DefinitionAction): ProductDefinition {
  switch (action.type) {
    case 'reset':
      return action.definition;
    case 'setName':
      return { ...state, name: action.name };
    case 'setDescription': {
      const { description: _omitted, ...rest } = state;
      return action.description ? { ...rest, description: action.description } : rest;
    }
    case 'addCoverage':
      return { ...state, coverages: [...state.coverages, action.coverage] };
    case 'updateCoverage': {
      const previous = state.coverages[action.index];
      if (!previous) {
        return state;
      }
      const next = mergeCoverage(previous, action.changes);
      const renamed = next.code !== previous.code;
      return {
        ...state,
        coverages: replaceAt(state.coverages, action.index, next),
        plans: renamed
          ? state.plans.map((plan) => ({
              ...plan,
              coverages: plan.coverages.map((item) =>
                item.coverageCode === previous.code ? { ...item, coverageCode: next.code } : item,
              ),
            }))
          : state.plans,
      };
    }
    case 'removeCoverage': {
      const removed = state.coverages[action.index];
      if (!removed) {
        return state;
      }
      return {
        ...state,
        coverages: removeAt(state.coverages, action.index),
        plans: state.plans.map((plan) => ({
          ...plan,
          coverages: plan.coverages.filter((item) => item.coverageCode !== removed.code),
        })),
      };
    }
    case 'addLimit':
      return withCoverage(state, action.coverageIndex, (coverage) => ({
        ...coverage,
        limits: [...(coverage.limits ?? []), action.limit],
      }));
    case 'updateLimit':
      return withCoverage(state, action.coverageIndex, (coverage) => ({
        ...coverage,
        limits: replaceAt(coverage.limits ?? [], action.limitIndex, action.limit),
      }));
    case 'removeLimit':
      return withCoverage(state, action.coverageIndex, (coverage) => ({
        ...coverage,
        limits: removeAt(coverage.limits ?? [], action.limitIndex),
      }));
    case 'addDeductible':
      return withCoverage(state, action.coverageIndex, (coverage) => ({
        ...coverage,
        deductibles: [...(coverage.deductibles ?? []), action.deductible],
      }));
    case 'updateDeductible':
      return withCoverage(state, action.coverageIndex, (coverage) => ({
        ...coverage,
        deductibles: replaceAt(coverage.deductibles ?? [], action.deductibleIndex, action.deductible),
      }));
    case 'removeDeductible':
      return withCoverage(state, action.coverageIndex, (coverage) => ({
        ...coverage,
        deductibles: removeAt(coverage.deductibles ?? [], action.deductibleIndex),
      }));
    case 'addPlan':
      return { ...state, plans: [...state.plans, action.plan] };
    case 'updatePlan': {
      const plan = state.plans[action.index];
      return plan ? { ...state, plans: replaceAt(state.plans, action.index, { ...plan, ...action.changes }) } : state;
    }
    case 'removePlan':
      return { ...state, plans: removeAt(state.plans, action.index) };
    case 'setPlanCoverage': {
      const plan = state.plans[action.planIndex];
      if (!plan) {
        return state;
      }
      const others = plan.coverages.filter((item) => item.coverageCode !== action.coverageCode);
      const position = plan.coverages.findIndex((item) => item.coverageCode === action.coverageCode);
      let coverages = others;
      if (action.inclusion !== null) {
        const entry = { coverageCode: action.coverageCode, inclusion: action.inclusion };
        coverages = position === -1 ? [...plan.coverages, entry] : replaceAt(plan.coverages, position, entry);
      }
      return { ...state, plans: replaceAt(state.plans, action.planIndex, { ...plan, coverages }) };
    }
  }
}
