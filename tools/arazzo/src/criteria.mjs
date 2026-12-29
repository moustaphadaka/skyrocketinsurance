// Critères Arazzo 1.0 (§4.6.11) de type simple : comparaisons ==, !=, <, <=, >, >= entre une expression
// d'exécution et un littéral (nombre, 'chaîne', true, false, null), combinées par && puis ||. Les chaînes se
// comparent sans tenir compte de la casse, comme le veut la spécification ; une valeur absente vaut null.
import { evaluate } from './expressions.mjs';

const COMPARISON = /^(.+?)\s*(==|!=|<=|>=|<|>)\s*(.+)$/;

function operand(text, context) {
  const value = text.trim();
  if (value.startsWith('$')) return evaluate(value, context) ?? null;
  if (value.startsWith("'") && value.endsWith("'") && value.length >= 2) return value.slice(1, -1);
  if (value === 'true') return true;
  if (value === 'false') return false;
  if (value === 'null') return null;
  if (value !== '' && !Number.isNaN(Number(value))) return Number(value);
  throw new Error(`littéral non reconnu dans un critère : ${value}`);
}

function normalized(value) {
  return typeof value === 'string' ? value.toLowerCase() : value;
}

function compare(left, operator, right) {
  const [a, b] = [normalized(left), normalized(right)];
  switch (operator) {
    case '==':
      return a === b || (typeof a === 'number' && typeof b === 'string' && String(a) === b) ||
        (typeof b === 'number' && typeof a === 'string' && String(b) === a);
    case '!=':
      return !compare(left, '==', right);
    case '<':
      return a !== null && b !== null && a < b;
    case '<=':
      return a !== null && b !== null && a <= b;
    case '>':
      return a !== null && b !== null && a > b;
    case '>=':
      return a !== null && b !== null && a >= b;
    default:
      throw new Error(`opérateur non pris en charge : ${operator}`);
  }
}

function term(text, context) {
  const match = COMPARISON.exec(text.trim());
  if (!match) return Boolean(operand(text, context));
  return compare(operand(match[1], context), match[2], operand(match[3], context));
}

/** Vrai si le critère est tenu dans le contexte de l'étape (statut, en-têtes, corps, entrées, étapes). */
export function meets(criterion, context) {
  const type = typeof criterion.type === 'object' ? criterion.type?.type : criterion.type;
  if (type !== undefined && type !== 'simple') {
    throw new Error(`critère de type ${type} non pris en charge (seul le type simple l'est)`);
  }
  return criterion.condition
    .split('||')
    .some((alternative) => alternative.split('&&').every((part) => term(part, context)));
}
