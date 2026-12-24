import { ApiProblemError, type Problem } from '@skyrocket/api-client';
import type { Locale } from '@skyrocket/i18n';

/** Date (AAAA-MM-JJ) en toutes lettres dans la langue de l'interface : « 12 mars 1985 ». */
export function day(value: string, locale: Locale): string {
  const [year, month, date] = value.split('-').map(Number);
  return new Intl.DateTimeFormat(locale, { dateStyle: 'long', timeZone: 'UTC' }).format(
    new Date(Date.UTC(year!, month! - 1, date!)),
  );
}

/** Date et heure dans la langue de l'interface, au fuseau du navigateur. */
export function dateTime(value: string, locale: Locale): string {
  return new Intl.DateTimeFormat(locale, { dateStyle: 'medium', timeStyle: 'short' }).format(new Date(value));
}

/** Téléphone E.164 lisible : « +224 622 12 34 56 » pour la Guinée, sinon tel quel. */
export function phone(value: string): string {
  const guinea = /^\+224(\d{3})(\d{2})(\d{2})(\d{2})$/.exec(value);
  return guinea ? `+224 ${guinea[1]} ${guinea[2]} ${guinea[3]} ${guinea[4]}` : value;
}

/** Problème RFC 9457 d'une erreur d'appel, s'il y en a un. */
export function problemOf(error: unknown): Problem | undefined {
  return error instanceof ApiProblemError ? error.problem : undefined;
}

/** Message lisible d'une erreur d'appel : détail du problème, sinon son titre. */
export function messageOf(error: unknown): string {
  const problem = problemOf(error);
  return problem?.detail ?? problem?.title ?? (error instanceof Error ? error.message : String(error));
}
