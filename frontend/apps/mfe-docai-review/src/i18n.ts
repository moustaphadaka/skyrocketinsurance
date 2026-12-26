import { commonResources, createI18n, type Locale, type Resources } from '@skyrocket/i18n';

const reviewResources = {
  fr: {
    review: {
      title: 'Revue des pièces',
      subtitle: 'Pièces que l’IA n’a pas pu valider seule et validations tirées pour l’audit, par échéance.',
      loading: 'Chargement…',
      loadFailed: 'Le chargement a échoué. Réessayez.',
      notFound: 'Page introuvable.',
      more: 'Afficher plus',
      overdue: 'En retard',
      none: '—',
      tabs: { label: 'Files de la console', review: 'À vérifier', audit: 'Audit' },
      tables: { review: 'Pièces à vérifier', audit: 'Validations à auditer' },
      empty: { review: 'Aucune pièce à vérifier.', audit: 'Aucune validation à auditer.' },
      columns: { piece: 'Pièce', party: 'Client', quote: 'Devis', instruction: 'Motif', due: 'Échéance' },
    },
  },
  en: {
    review: {
      title: 'Document review',
      subtitle: 'Documents the AI could not validate alone and validations sampled for audit, by due date.',
      loading: 'Loading…',
      loadFailed: 'Loading failed. Try again.',
      notFound: 'Page not found.',
      more: 'Show more',
      overdue: 'Overdue',
      none: '—',
      tabs: { label: 'Console queues', review: 'To check', audit: 'Audit' },
      tables: { review: 'Documents to check', audit: 'Validations to audit' },
      empty: { review: 'No document to check.', audit: 'No validation to audit.' },
      columns: { piece: 'Document', party: 'Customer', quote: 'Quote', instruction: 'Reason', due: 'Due' },
    },
  },
};

const resources: Resources = {
  fr: { ...commonResources.fr, ...reviewResources.fr },
  en: { ...commonResources.en, ...reviewResources.en },
};

export function createReviewI18n(locale: Locale) {
  return createI18n(locale, resources);
}
