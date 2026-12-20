import type { LocalizedText, ProductVersionStatus } from '@skyrocket/api-client';
import type { StatusTone } from '@skyrocket/design-system';
import type { Locale } from '@skyrocket/i18n';

/** Teinte de la pastille d'un statut : présentation seulement, aucune règle du cycle de vie. */
export const STATUS_TONE: Record<ProductVersionStatus, StatusTone> = {
  DRAFT: 'neutral',
  TECH_REVIEW: 'info',
  SUBMITTED: 'info',
  CHANGES_REQUESTED: 'warning',
  LEGALLY_APPROVED: 'info',
  REJECTED: 'danger',
  CARRIER_APPROVED: 'info',
  SCHEDULED: 'info',
  PUBLISHED: 'success',
  SUSPENDED: 'warning',
  RETIRED: 'neutral',
  ARCHIVED: 'neutral',
};

/** Texte dans la langue demandée, en français à défaut. */
export function localized(text: LocalizedText | undefined, locale: Locale): string {
  if (!text) {
    return '';
  }
  return (locale === 'en' ? text.en : undefined) ?? text.fr;
}

/** Date et heure d'un instant ISO, dans la langue de l'interface. */
export function formatInstant(instant: string, locale: Locale): string {
  return new Intl.DateTimeFormat(locale, { dateStyle: 'medium', timeStyle: 'short' }).format(new Date(instant));
}

/** Date du calendrier (AAAA-MM-JJ) écrite sans conversion de fuseau horaire. */
export function formatDate(isoDate: string, locale: Locale): string {
  return new Intl.DateTimeFormat(locale, { dateStyle: 'medium', timeZone: 'UTC' }).format(new Date(`${isoDate}T00:00:00Z`));
}

/** Taux décimal (« 0.025 ») écrit en pourcentage dans la langue de l'interface (« 2,5 % », « 2.5% »), sans arrondi binaire. */
export function formatRate(rate: string, locale: string): string {
  return new Intl.NumberFormat(locale, { style: 'percent', maximumFractionDigits: 6 }).format(rate as `${number}`);
}

/** Écart relatif (« 0.0889 ») en pourcentage signé à deux décimales au plus (« +8,89 % », « −2,5 % », « 0 % »). */
export function formatSignedRate(rate: string, locale: string): string {
  return new Intl.NumberFormat(locale, { style: 'percent', maximumFractionDigits: 2, signDisplay: 'exceptZero' }).format(
    rate as `${number}`,
  );
}

/** Chemin, relatif à l'atelier, de la page d'une version. */
export function versionRoute(code: string, number: string): string {
  return `/atelier/${encodeURIComponent(code)}/${encodeURIComponent(number)}`;
}

/** Différence a − b de deux chaînes décimales, sans arrondi binaire (« 120000 » − « 125000 » : « -5000 »). */
export function decimalDifference(a: string, b: string): string {
  const scale = Math.max(decimals(a), decimals(b));
  const difference = scaled(a, scale) - scaled(b, scale);
  const digits = (difference < 0n ? -difference : difference).toString().padStart(scale + 1, '0');
  const magnitude = scale === 0 ? digits : `${digits.slice(0, -scale)}.${digits.slice(-scale)}`;
  return difference < 0n ? `-${magnitude}` : magnitude;
}

function decimals(value: string): number {
  const point = value.indexOf('.');
  return point < 0 ? 0 : value.length - point - 1;
}

function scaled(value: string, scale: number): bigint {
  const [whole = '0', fraction = ''] = value.replace('-', '').split('.');
  const magnitude = BigInt(whole + fraction.padEnd(scale, '0'));
  return value.startsWith('-') ? -magnitude : magnitude;
}

/** Nom d'une garantie de la définition dans la langue demandée, à défaut son code. */
export function coverageName(
  coverages: readonly { code: string; name: LocalizedText }[],
  code: string,
  locale: Locale,
): string {
  const coverage = coverages.find((candidate) => candidate.code === code);
  return coverage ? localized(coverage.name, locale) : code;
}
