import { commonResources, createI18n, type Locale, type Resources } from '@skyrocket/i18n';

const studioResources = {
  fr: {
    studio: {
      catalog: {
        title: 'Catalogue publié',
        subtitle: 'Versions de produits publiées, disponibles à la souscription.',
        empty: 'Aucun produit publié pour le moment.',
        more: 'Afficher plus',
        columns: {
          product: 'Produit',
          code: 'Code',
          lineOfBusiness: 'Branche',
          jurisdiction: 'Pays',
          version: 'Version',
          status: 'Statut',
          commercialStart: 'Commercialisation',
        },
      },
      lineOfBusiness: { AUTOMOBILE: 'Automobile', DEUX_TROIS_ROUES: 'Deux et trois roues', HABITATION: 'Habitation' },
      status: { PUBLISHED: 'Publiée', SUSPENDED: 'Suspendue', RETIRED: 'Retirée' },
      notFound: 'Page introuvable dans l’usine à produits.',
    },
  },
  en: {
    studio: {
      catalog: {
        title: 'Published catalogue',
        subtitle: 'Published product versions, available for underwriting.',
        empty: 'No product has been published yet.',
        more: 'Show more',
        columns: {
          product: 'Product',
          code: 'Code',
          lineOfBusiness: 'Line of business',
          jurisdiction: 'Country',
          version: 'Version',
          status: 'Status',
          commercialStart: 'On sale from',
        },
      },
      lineOfBusiness: { AUTOMOBILE: 'Motor', DEUX_TROIS_ROUES: 'Two- and three-wheelers', HABITATION: 'Home' },
      status: { PUBLISHED: 'Published', SUSPENDED: 'Suspended', RETIRED: 'Retired' },
      notFound: 'Page not found in the product studio.',
    },
  },
};

const resources: Resources = {
  fr: { ...commonResources.fr, ...studioResources.fr },
  en: { ...commonResources.en, ...studioResources.en },
};

export function createStudioI18n(locale: Locale) {
  return createI18n(locale, resources);
}
