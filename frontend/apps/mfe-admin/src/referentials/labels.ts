import type { Locale } from '@skyrocket/i18n';
import type { TFunction } from 'i18next';

/** Juridictions proposées même sans éléments saisis : celles du plan directeur (P0 puis extensions) et « toutes ». */
export const KNOWN_JURISDICTIONS = ['GN', 'SN', 'CI', '*'] as const;

/** « GN — Guinée », « * — Toutes les juridictions » ; un code inconnu est affiché tel quel. */
export function jurisdictionLabel(jurisdiction: string, t: TFunction): string {
  if (jurisdiction === '*') {
    return t('admin.jurisdictions.all');
  }
  const name = t(`admin.jurisdictions.${jurisdiction}`, { defaultValue: '' });
  return name ? `${jurisdiction} — ${name}` : jurisdiction;
}

export function formatDate(isoDate: string, locale: Locale): string {
  return new Intl.DateTimeFormat(locale, { dateStyle: 'medium', timeZone: 'UTC' }).format(new Date(`${isoDate}T00:00:00Z`));
}

/** Valeur d'un attribut lisible : nombre et date dans la langue de l'interface, booléen en Oui/Non. */
export function formatAttribute(value: unknown, type: string, locale: Locale): string {
  if (value === null || value === undefined) {
    return '';
  }
  if (type === 'NUMBER' && (typeof value === 'number' || typeof value === 'string')) {
    return new Intl.NumberFormat(locale).format(Number(value));
  }
  if (type === 'DATE' && typeof value === 'string') {
    return formatDate(value, locale);
  }
  if (type === 'BOOLEAN') {
    return value ? (locale === 'en' ? 'Yes' : 'Oui') : locale === 'en' ? 'No' : 'Non';
  }
  return String(value);
}
