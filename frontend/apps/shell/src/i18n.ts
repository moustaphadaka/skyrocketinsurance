import { commonResources, createI18n, type Locale, type Resources } from '@skyrocket/i18n';

const shellResources = {
  fr: {
    shell: {
      skipToContent: 'Aller au contenu',
      modulesNav: 'Modules',
      switchLanguage: 'English',
      switchLanguageLang: 'en',
      modules: { tasks: 'Tâches', tasksCount: 'Tâches ({{count}})', subscription: 'Souscription', docaiReview: 'Revue des pièces', productStudio: 'Usine à produits', admin: 'Administration' },
      home: {
        title: 'Bienvenue sur SkyRocket',
        signedIn: 'Choisissez un module dans la navigation.',
        noModule: 'Aucun module n’est encore ouvert à votre profil.',
        anonymous: 'Connectez-vous pour accéder au back-office.',
      },
      guard: {
        signIn: 'Connectez-vous pour accéder à ce module.',
        forbidden: 'Vous n’avez pas accès à ce module.',
      },
      notFound: 'Page introuvable.',
      callback: 'Connexion en cours…',
      callbackFailed: 'La connexion a échoué. Réessayez.',
    },
  },
  en: {
    shell: {
      skipToContent: 'Skip to content',
      modulesNav: 'Modules',
      switchLanguage: 'Français',
      switchLanguageLang: 'fr',
      modules: { tasks: 'Tasks', tasksCount: 'Tasks ({{count}})', subscription: 'Underwriting', docaiReview: 'Document review', productStudio: 'Product studio', admin: 'Administration' },
      home: {
        title: 'Welcome to SkyRocket',
        signedIn: 'Choose a module in the navigation.',
        noModule: 'No module is open to your profile yet.',
        anonymous: 'Sign in to access the back office.',
      },
      guard: {
        signIn: 'Sign in to access this module.',
        forbidden: 'You do not have access to this module.',
      },
      notFound: 'Page not found.',
      callback: 'Signing in…',
      callbackFailed: 'Sign-in failed. Please try again.',
    },
  },
};

const resources: Resources = {
  fr: { ...commonResources.fr, ...shellResources.fr },
  en: { ...commonResources.en, ...shellResources.en },
};

export function createShellI18n(locale: Locale) {
  return createI18n(locale, resources);
}
