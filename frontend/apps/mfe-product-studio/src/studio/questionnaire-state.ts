import type {
  PricingModel,
  PricingVariable,
  Questionnaire,
  QuestionnaireCondition,
  QuestionnaireOption,
  QuestionnaireQuestion,
  QuestionnaireStep,
} from '@skyrocket/api-client';

export type QuestionnaireAction =
  | { type: 'reset'; questionnaire: Questionnaire }
  | { type: 'addStep'; step: QuestionnaireStep }
  | { type: 'updateStep'; index: number; changes: Partial<QuestionnaireStep> }
  | { type: 'removeStep'; index: number }
  | { type: 'moveStep'; index: number; delta: -1 | 1 }
  | { type: 'addQuestion'; question: QuestionnaireQuestion }
  | { type: 'updateQuestion'; index: number; changes: Partial<QuestionnaireQuestion> }
  | { type: 'replaceQuestion'; index: number; question: QuestionnaireQuestion }
  | { type: 'removeQuestion'; index: number }
  | { type: 'moveQuestion'; index: number; delta: -1 | 1 };

export const PURPOSES = ['NEED', 'RISK', 'SALE'] as const;
export const QUESTION_TYPES = ['TEXT', 'NUMBER', 'AMOUNT', 'DATE', 'LIST', 'BOOLEAN'] as const;

export function emptyQuestionnaire(): Questionnaire {
  return { steps: [], questions: [] };
}

export function emptyStep(): QuestionnaireStep {
  return { code: '', title: { fr: '' }, purpose: 'RISK' };
}

/** Nouvelle question : texte obligatoire dans l'étape donnée, sans portée contractuelle. */
export function emptyQuestion(step: string): QuestionnaireQuestion {
  return { code: '', step, type: 'TEXT', label: { fr: '' }, required: true, contractual: false };
}

export function emptyOption(): QuestionnaireOption {
  return { value: '', label: { fr: '' } };
}

/** Variables vendues plutôt que déclarées : remise (ajustement), durée et fractionnement. */
export function saleVariables(pricing: PricingModel | undefined): Set<string> {
  const codes = new Set<string>();
  for (const component of pricing?.coverages ?? []) {
    for (const step of component.steps) {
      if (step.type === 'ADJUSTMENT' && step.variable) {
        codes.add(step.variable);
      }
    }
  }
  if (pricing?.term?.variable) {
    codes.add(pricing.term.variable);
  }
  if (pricing?.instalments?.variable) {
    codes.add(pricing.instalments.variable);
  }
  return codes;
}

function boundQuestion(variable: PricingVariable, step: string, contractual: boolean): QuestionnaireQuestion {
  const values = variable.values ?? [];
  const list = variable.type === 'TEXT' && values.length > 0;
  return {
    code: variable.code,
    step,
    type: variable.type === 'NUMBER' ? 'NUMBER' : variable.type === 'BOOLEAN' ? 'BOOLEAN' : list ? 'LIST' : 'TEXT',
    label: { ...variable.label },
    required: true,
    contractual,
    variable: variable.code,
    ...(list ? { options: values.map((value) => ({ value, label: { fr: value, en: value } })) } : {}),
  };
}

/**
 * Questionnaire de départ : une question liée par variable tarifaire, dans l'ordre des variables ; l'étape RISQUE
 * (« Déclaration du risque », réponses contractuelles) pour les variables du risque, l'étape VENTE (« Conditions de
 * vente ») pour la remise, la durée et le fractionnement. Une étape sans question n'est pas créée.
 */
export function questionnaireFromVariables(pricing: PricingModel | undefined): Questionnaire {
  const sale = saleVariables(pricing);
  const variables = pricing?.variables ?? [];
  const risk = variables.filter((variable) => !sale.has(variable.code));
  const selling = variables.filter((variable) => sale.has(variable.code));
  const steps: QuestionnaireStep[] = [];
  if (risk.length > 0) {
    steps.push({ code: 'RISQUE', title: { fr: 'Déclaration du risque', en: 'Risk declaration' }, purpose: 'RISK' });
  }
  if (selling.length > 0) {
    steps.push({ code: 'VENTE', title: { fr: 'Conditions de vente', en: 'Sale terms' }, purpose: 'SALE' });
  }
  return {
    steps,
    questions: [
      ...risk.map((variable) => boundQuestion(variable, 'RISQUE', true)),
      ...selling.map((variable) => boundQuestion(variable, 'VENTE', false)),
    ],
  };
}

function replaceAt<T>(items: readonly T[], index: number, item: T): T[] {
  return items.map((current, position) => (position === index ? item : current));
}

function swap<T>(items: readonly T[], from: number, to: number): T[] {
  const next = [...items];
  [next[from], next[to]] = [next[to]!, next[from]!];
  return next;
}

/** Retire les champs vides ou sans objet pour le type de la question. */
function cleanQuestion(question: QuestionnaireQuestion): QuestionnaireQuestion {
  const numeric = question.type === 'NUMBER' || question.type === 'AMOUNT';
  const { help, options, minimum, maximum, maxLength, showIf, variable, ...rest } = question;
  const conditions = (showIf ?? []).filter((condition) => condition.question !== '').map(cleanCondition);
  return {
    ...rest,
    ...(help && (help.fr !== '' || (help.en ?? '') !== '') ? { help } : {}),
    ...(variable ? { variable } : {}),
    ...(question.type === 'LIST' ? { options: options ?? [] } : {}),
    ...(numeric && minimum ? { minimum } : {}),
    ...(numeric && maximum ? { maximum } : {}),
    ...(question.type === 'TEXT' && maxLength !== undefined ? { maxLength } : {}),
    ...(conditions.length > 0 ? { showIf: conditions } : {}),
  };
}

function cleanCondition(condition: QuestionnaireCondition): QuestionnaireCondition {
  return {
    question: condition.question,
    ...(condition.values && condition.values.length > 0 ? { values: condition.values } : {}),
    ...(condition.minimum ? { minimum: condition.minimum } : {}),
    ...(condition.maximum ? { maximum: condition.maximum } : {}),
  };
}

/** Questionnaire tel qu'il s'enregistre : champs vides retirés. */
export function questionnaireForSave(questionnaire: Questionnaire): Questionnaire {
  return { steps: questionnaire.steps, questions: questionnaire.questions.map(cleanQuestion) };
}

/** Position de la voisine de même étape dans le sens donné, ou -1. */
function neighbour(questions: readonly QuestionnaireQuestion[], index: number, delta: -1 | 1): number {
  const step = questions[index]?.step;
  for (let position = index + delta; position >= 0 && position < questions.length; position += delta) {
    if (questions[position]!.step === step) {
      return position;
    }
  }
  return -1;
}

/**
 * Actions de l'éditeur. Renommer une étape renomme l'étape de ses questions ; monter ou descendre une question
 * l'échange avec sa voisine de la même étape (l'ordre d'affichage suit les étapes, puis les questions).
 */
export function questionnaireReducer(state: Questionnaire, action: QuestionnaireAction): Questionnaire {
  switch (action.type) {
    case 'reset':
      return action.questionnaire;
    case 'addStep':
      return { ...state, steps: [...state.steps, action.step] };
    case 'updateStep': {
      const current = state.steps[action.index];
      if (!current) {
        return state;
      }
      const step = { ...current, ...action.changes };
      const renamed = action.changes.code !== undefined && action.changes.code !== current.code;
      return {
        steps: replaceAt(state.steps, action.index, step),
        questions: renamed
          ? state.questions.map((question) => (question.step === current.code ? { ...question, step: step.code } : question))
          : state.questions,
      };
    }
    case 'removeStep':
      return { ...state, steps: state.steps.filter((_, index) => index !== action.index) };
    case 'moveStep': {
      const to = action.index + action.delta;
      return to < 0 || to >= state.steps.length ? state : { ...state, steps: swap(state.steps, action.index, to) };
    }
    case 'addQuestion':
      return { ...state, questions: [...state.questions, action.question] };
    case 'updateQuestion': {
      const current = state.questions[action.index];
      return current
        ? { ...state, questions: replaceAt(state.questions, action.index, { ...current, ...action.changes }) }
        : state;
    }
    case 'replaceQuestion':
      return state.questions[action.index]
        ? { ...state, questions: replaceAt(state.questions, action.index, action.question) }
        : state;
    case 'removeQuestion':
      return { ...state, questions: state.questions.filter((_, index) => index !== action.index) };
    case 'moveQuestion': {
      const to = neighbour(state.questions, action.index, action.delta);
      return to < 0 ? state : { ...state, questions: swap(state.questions, action.index, to) };
    }
  }
}
