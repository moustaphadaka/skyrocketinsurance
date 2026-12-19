/** Langues de l'interface : français (référence, par défaut) et anglais (décision n°14). */
export type Locale = 'fr' | 'en';

export const LOCALES: readonly Locale[] = ['fr', 'en'];
export const DEFAULT_LOCALE: Locale = 'fr';

/**
 * Première langue prise en charge d'une étiquette ou d'une liste de préférences (forme Accept-Language :
 * « de-DE,en;q=0.8 ») ; le français à défaut. Les poids sont ignorés : la liste est supposée ordonnée.
 */
export function resolveLocale(input?: string | null): Locale {
  for (const tag of (input ?? '').split(',')) {
    const language = tag.split(';')[0]?.trim().split('-')[0]?.toLowerCase();
    if (language === 'fr' || language === 'en') {
      return language;
    }
  }
  return DEFAULT_LOCALE;
}
