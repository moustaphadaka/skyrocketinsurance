import type { Locale } from './locale';

/** Montant tel que le renvoient les API : décimal en chaîne (aucune perte de précision) et devise ISO 4217. */
export interface Money {
  amount: string;
  currency: string;
}

const DECIMAL = /^-?\d+(\.\d+)?$/;

/**
 * Écrit un montant pour l'interface : « 1 685 000 FG » en français, « FG 1,685,000 » en anglais. Les
 * décimales suivent la devise (aucune pour GNF et XOF). Le montant est formaté sans passer par un
 * nombre flottant.
 */
export function formatMoney(money: Money, locale: Locale): string {
  if (!DECIMAL.test(money.amount)) {
    throw new RangeError(`Montant invalide : « ${money.amount} » n'est pas un nombre décimal.`);
  }
  const format = new Intl.NumberFormat(locale, {
    style: 'currency',
    currency: money.currency,
    currencyDisplay: 'narrowSymbol',
  });
  // Intl.NumberFormat accepte une chaîne décimale et la formate sans arrondi binaire.
  return format.format(money.amount as `${number}`);
}
