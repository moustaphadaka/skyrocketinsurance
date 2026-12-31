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
    onBehalf: {
      title: 'Valider au nom de',
      actingFor: 'Vous agissez au nom de : {{who}}',
      reason: 'Motif du recours',
      reasonHint: 'De 10 à 500 caractères, conservé au journal et visible de la personne remplacée.',
      code: 'Votre code de validation',
      confirm: 'Valider au nom de',
      cancel: 'Annuler',
      reasonTooShort: 'Le motif doit compter de 10 à 500 caractères.',
      setCode: 'Définir mon code',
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
    onBehalf: {
      title: 'Validate on behalf',
      actingFor: 'You are acting on behalf of: {{who}}',
      reason: 'Reason for stepping in',
      reasonHint: 'From 10 to 500 characters, kept in the audit trail and visible to the person replaced.',
      code: 'Your validation code',
      confirm: 'Validate on behalf',
      cancel: 'Cancel',
      reasonTooShort: 'The reason must be 10 to 500 characters long.',
      setCode: 'Set my code',
    },
  },
} satisfies Record<Locale, TranslationTree>;
