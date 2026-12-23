import { ApiProblemError, type Problem } from '@skyrocket/api-client';
import type { Locale } from '@skyrocket/i18n';

/** Date et heure dans la langue de l'interface, au fuseau du navigateur. */
export function dateTime(value: string, locale: Locale): string {
  return new Intl.DateTimeFormat(locale, { dateStyle: 'medium', timeStyle: 'short' }).format(new Date(value));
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

/** Messages d'erreur d'un problème, rangés par pointeur JSON (RFC 6901). */
export function fieldErrors(problem: Problem | undefined): Map<string, string> {
  const errors = new Map<string, string>();
  for (const error of problem?.errors ?? []) {
    const known = errors.get(error.pointer);
    errors.set(error.pointer, known ? `${known} ${error.message}` : error.message);
  }
  return errors;
}

/**
 * Ouvre une page d'un autre module sans recharger : l'adresse change et un événement popstate prévient le
 * shell, qui monte le module correspondant. Un clic modifié (nouvel onglet) garde le comportement du lien.
 */
export function openInShell(event: { button: number; metaKey: boolean; ctrlKey: boolean; shiftKey: boolean; altKey: boolean; preventDefault(): void }, href: string): void {
  if (event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) {
    return;
  }
  event.preventDefault();
  window.history.pushState(null, '', href);
  window.dispatchEvent(new PopStateEvent('popstate', { state: null }));
}
