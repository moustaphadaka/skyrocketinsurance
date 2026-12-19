import type { Locale } from './locale';

/** Arbre de traductions d'une langue : des textes, regroupés par espace de noms puis par clé. */
export interface TranslationTree {
  [key: string]: string | TranslationTree;
}

export type Resources = Partial<Record<Locale, TranslationTree>>;

/** Traductions communes au shell et aux microfrontends. */
export const commonResources = {
  fr: {
    common: {
      loading: 'Chargement…',
      retry: 'Réessayer',
      moduleUnavailable: 'Module indisponible',
      moduleUnavailableDetail: 'Le module « {{name}} » n’a pas pu être chargé. Le reste de l’application reste utilisable.',
      signIn: 'Se connecter',
      signOut: 'Se déconnecter',
      language: 'Langue',
    },
  },
  en: {
    common: {
      loading: 'Loading…',
      retry: 'Retry',
      moduleUnavailable: 'Module unavailable',
      moduleUnavailableDetail: 'The “{{name}}” module could not be loaded. The rest of the application remains available.',
      signIn: 'Sign in',
      signOut: 'Sign out',
      language: 'Language',
    },
  },
} satisfies Record<Locale, TranslationTree>;
