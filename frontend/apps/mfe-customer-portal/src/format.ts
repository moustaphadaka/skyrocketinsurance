import { formatMoney, type Locale } from '@skyrocket/i18n';

/** Date courte (« 15 janv. 2027 ») d'un instant ou d'un jour AAAA-MM-JJ, lue en UTC (heure de Conakry, Dakar, Abidjan). */
export function formatDate(value: string, locale: Locale): string {
  const date = /^\d{4}-\d{2}-\d{2}$/.test(value) ? new Date(`${value}T00:00:00Z`) : new Date(value);
  return new Intl.DateTimeFormat(locale, { day: 'numeric', month: 'short', year: 'numeric', timeZone: 'UTC' }).format(date);
}

/** Montant décimal et devise, au format de la langue (« 162 000 FG »). */
export function formatAmount(amount: string, currency: string, locale: Locale): string {
  try {
    return formatMoney({ amount, currency }, locale);
  } catch {
    return `${amount} ${currency}`;
  }
}

/** Jour en cours (AAAA-MM-JJ), lu en UTC comme les dates du contrat, pour le comparer à elles. */
export function todayIso(now: Date = new Date()): string {
  return now.toISOString().slice(0, 10);
}
