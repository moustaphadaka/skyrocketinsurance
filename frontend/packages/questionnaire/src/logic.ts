import type { AnswerError, AnswerValue, ConditionModel, QuestionModel, QuestionnaireModel } from './model';

/** Longueur maximale d'une réponse texte sans maxLength (comme le serveur). */
export const DEFAULT_MAX_LENGTH = 200;

/** Questions dans l'ordre d'affichage : étape par étape, puis dans l'ordre de la liste ; étape inconnue en dernier. */
export function displayOrder(model: QuestionnaireModel): QuestionModel[] {
  const rank = new Map(model.steps.map((step, index) => [step.code, index]));
  return model.questions
    .map((question, index) => ({ question, index }))
    .sort((a, b) =>
      (rank.get(a.question.step) ?? model.steps.length) - (rank.get(b.question.step) ?? model.steps.length)
      || a.index - b.index)
    .map(({ question }) => question);
}

/** Nombre tapé à la main : espaces de milliers ignorés, virgule ou point décimal ; undefined s'il est illisible. */
export function parseDecimal(text: string): number | undefined {
  const compact = text.replace(/[\s\u00a0\u202f]/g, '').replace(',', '.');
  return /^-?\d+(\.\d+)?$/.test(compact) ? Number(compact) : undefined;
}

function answered(value: AnswerValue | undefined): value is AnswerValue {
  return typeof value === 'boolean' || (typeof value === 'string' && value.trim() !== '');
}

function holds(condition: ConditionModel, shown: Set<string>, values: Record<string, AnswerValue>): boolean {
  const value = values[condition.question];
  if (!shown.has(condition.question) || !answered(value)) {
    return false;
  }
  if (condition.values !== undefined) {
    return condition.values.some((candidate) =>
      typeof candidate === 'boolean' ? candidate === value : typeof value === 'string' && candidate === value.trim());
  }
  const number = typeof value === 'string' ? parseDecimal(value) : undefined;
  if (number === undefined) {
    return false;
  }
  return (condition.minimum === undefined || number >= Number(condition.minimum))
    && (condition.maximum === undefined || number <= Number(condition.maximum));
}

/**
 * Codes des questions posées au vu des réponses, dans l'ordre d'affichage. Une condition porte sur une question
 * posée avant ; elle est fausse si cette question est masquée ou sans réponse.
 */
export function visibleCodes(model: QuestionnaireModel, values: Record<string, AnswerValue>): Set<string> {
  const shown = new Set<string>();
  for (const question of displayOrder(model)) {
    if ((question.showIf ?? []).every((condition) => holds(condition, shown, values))) {
      shown.add(question.code);
    }
  }
  return shown;
}

/** Une réponse vide par question. */
export function emptyValues(model: QuestionnaireModel): Record<string, AnswerValue> {
  return Object.fromEntries(model.questions.map((question) => [question.code, '']));
}

function bounds(question: QuestionModel): AnswerError {
  const { minimum, maximum } = question;
  if (minimum !== undefined && maximum !== undefined) {
    return { key: 'between', params: { minimum, maximum } };
  }
  return minimum !== undefined ? { key: 'atLeast', params: { minimum } } : { key: 'atMost', params: { maximum: maximum! } };
}

function isDate(text: string): boolean {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(text)) {
    return false;
  }
  const date = new Date(`${text}T00:00:00Z`);
  return !Number.isNaN(date.getTime()) && date.toISOString().slice(0, 10) === text;
}

/** Erreur d'une réponse non vide selon le type de sa question (comme le serveur) ; undefined si elle convient. */
export function answerError(question: QuestionModel, value: AnswerValue | undefined): AnswerError | undefined {
  if (typeof value !== 'string' || value.trim() === '') {
    return undefined;
  }
  const text = value.trim();
  switch (question.type) {
    case 'NUMBER':
    case 'AMOUNT': {
      const number = parseDecimal(text);
      if (number === undefined) {
        return { key: 'number', params: {} };
      }
      const low = question.minimum !== undefined && number < Number(question.minimum);
      const high = question.maximum !== undefined && number > Number(question.maximum);
      return low || high ? bounds(question) : undefined;
    }
    case 'DATE':
      return isDate(text) ? undefined : { key: 'date', params: {} };
    case 'TEXT': {
      const max = question.maxLength ?? DEFAULT_MAX_LENGTH;
      return text.length > max ? { key: 'tooLong', params: { max } } : undefined;
    }
    default:
      return undefined;
  }
}

/**
 * Réponses à envoyer : questions posées seulement, réponses vides omises, nombres convertis, textes nettoyés ;
 * les réponses fautives sont signalées sous /answers/<code> et omises.
 */
export function answersPayload(
  model: QuestionnaireModel,
  values: Record<string, AnswerValue>,
): { answers: Record<string, unknown>; errors: Map<string, AnswerError> } {
  const visible = visibleCodes(model, values);
  const answers: Record<string, unknown> = {};
  const errors = new Map<string, AnswerError>();
  for (const question of displayOrder(model)) {
    const value = values[question.code];
    if (!visible.has(question.code) || !answered(value)) {
      continue;
    }
    if (typeof value === 'boolean') {
      answers[question.code] = value;
      continue;
    }
    const error = answerError(question, value);
    if (error) {
      errors.set(`/answers/${question.code}`, error);
    } else if (question.type === 'NUMBER' || question.type === 'AMOUNT') {
      answers[question.code] = parseDecimal(value);
    } else {
      answers[question.code] = value.trim();
    }
  }
  return { answers, errors };
}

/** Valeurs d'écran tirées de réponses enregistrées : booléens gardés, le reste en texte. */
export function valuesFromAnswers(
  model: QuestionnaireModel,
  answers: Record<string, unknown> | undefined,
): Record<string, AnswerValue> {
  const values = emptyValues(model);
  for (const [code, answer] of Object.entries(answers ?? {})) {
    if (code in values && answer !== null && answer !== undefined) {
      values[code] = typeof answer === 'boolean' ? answer : String(answer);
    }
  }
  return values;
}
