import type { Locale } from '@skyrocket/i18n';

/** Date ISO (AAAA-MM-JJ) écrite courte dans la langue de l'interface (« 01/01/2027 »). */
export function formatDay(isoDate: string, locale: Locale): string {
  return new Intl.DateTimeFormat(locale, { dateStyle: 'short', timeZone: 'UTC' }).format(new Date(`${isoDate}T00:00:00Z`));
}

/** Montant décimal de l'API (« 400000000 ») groupé par milliers, sans arrondi binaire. */
export function formatAmount(value: string, locale: Locale): string {
  return new Intl.NumberFormat(locale, { maximumFractionDigits: 2 }).format(value as `${number}`);
}

/** Aujourd'hui au format ISO, dans le fuseau du navigateur. */
export function today(): string {
  const now = new Date();
  const pad = (value: number) => String(value).padStart(2, '0');
  return `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}`;
}
