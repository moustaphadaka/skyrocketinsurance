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

/** Chemin, relatif à l'atelier, de la page d'une version. */
export function versionRoute(code: string, number: string): string {
  return `/atelier/${encodeURIComponent(code)}/${encodeURIComponent(number)}`;
}
