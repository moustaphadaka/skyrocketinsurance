import { createInstance, type i18n } from 'i18next';
import { DEFAULT_LOCALE, type Locale } from './locale';
import type { Resources } from './resources';

/**
 * Instance i18next prête à l'emploi (initialisation synchrone), repli sur le français. Les ressources
 * sont rangées sous l'espace de noms par défaut : la clé « common.retry » désigne { common: { retry } }.
 */
export function createI18n(locale: Locale, resources: Resources): i18n {
  const instance = createInstance();
  void instance.init({
    lng: locale,
    fallbackLng: DEFAULT_LOCALE,
    supportedLngs: ['fr', 'en'],
    initAsync: false,
    interpolation: { escapeValue: false },
    resources: Object.fromEntries(
      Object.entries(resources).map(([language, tree]) => [language, { translation: tree }]),
    ),
  });
  return instance;
}
