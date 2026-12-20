import { commonResources, createI18n, type Locale, type Resources } from '@skyrocket/i18n';

const adminResources = {
  fr: {
    admin: {
      nav: { label: 'Administration', referentials: 'Référentiels' },
      notFound: 'Page introuvable dans l’administration.',
      status: { VALIDATED: 'Validé', TO_VALIDATE: 'À valider' },
      jurisdictions: { all: 'Toutes les juridictions', GN: 'Guinée', SN: 'Sénégal', CI: 'Côte d’Ivoire' },
      referentials: {
        title: 'Référentiels',
        subtitle:
          'Listes de codes communes à la plateforme : découpage administratif, usages et véhicules, pièces, jours fériés.',
        columns: { referential: 'Référentiel', scopes: 'Juridictions' },
        items_one: '{{count}} élément',
        items_other: '{{count}} éléments',
        noScope: 'Aucun élément',
        back: 'Tous les référentiels',
      },
      referential: {
        jurisdiction: 'Juridiction',
        search: 'Rechercher',
        searchHint: 'Code ou libellé, sans tenir compte des accents',
        trail: 'Fil d’Ariane',
        root: 'Racine',
        table: 'Éléments',
        columns: { code: 'Code', label: 'Libellé', parent: 'Parent', validity: 'Validité', children: 'Rattachés' },
        open: 'Voir les éléments rattachés à {{label}}',
        openShort: 'Voir',
        empty: 'Aucun élément pour cette juridiction.',
        emptyChildren: 'Aucun élément rattaché à {{label}}.',
        noMatch: 'Aucun élément ne correspond à « {{q}} ».',
        more: 'Afficher plus',
        statusNote: {
          TO_VALIDATE:
            'À valider : cette liste n’est pas encore validée par la Direction Juridique ; ne la tenez pas pour officielle.',
          VALIDATED: 'Validé par la Direction Juridique.',
          NONE: 'Aucun élément n’est encore saisi pour cette juridiction.',
        },
        source: 'Source : {{source}}',
        revision: 'Révision {{revision}}',
        validFrom: 'à partir du {{date}}',
        validTo: 'jusqu’au {{date}}',
        validBetween: 'du {{from}} au {{to}}',
        excel: 'Classeur Excel',
        export: 'Exporter (Excel)',
        exportFailed: 'L’export du classeur a échoué. Réessayez.',
        import: 'Importer un classeur',
        file: 'Classeur à importer',
        imported: 'Import réussi : {{count}} éléments (révision {{revision}}).',
        refused: 'Classeur refusé : corrigez les points suivants, puis importez-le à nouveau.',
        stale:
          'La liste a été modifiée depuis votre lecture : elle vient d’être rechargée. Exportez-la de nouveau avant de l’importer.',
      },
    },
  },
  en: {
    admin: {
      nav: { label: 'Administration', referentials: 'Reference lists' },
      notFound: 'Page not found in administration.',
      status: { VALIDATED: 'Validated', TO_VALIDATE: 'To be validated' },
      jurisdictions: { all: 'All jurisdictions', GN: 'Guinea', SN: 'Senegal', CI: 'Côte d’Ivoire' },
      referentials: {
        title: 'Reference lists',
        subtitle: 'Code lists shared by the platform: administrative divisions, uses and vehicles, documents, public holidays.',
        columns: { referential: 'Reference list', scopes: 'Jurisdictions' },
        items_one: '{{count}} item',
        items_other: '{{count}} items',
        noScope: 'No items',
        back: 'All reference lists',
      },
      referential: {
        jurisdiction: 'Jurisdiction',
        search: 'Search',
        searchHint: 'Code or label, accents ignored',
        trail: 'Breadcrumb',
        root: 'Top level',
        table: 'Items',
        columns: { code: 'Code', label: 'Label', parent: 'Parent', validity: 'Validity', children: 'Children' },
        open: 'Show the items under {{label}}',
        openShort: 'Show',
        empty: 'No items for this jurisdiction.',
        emptyChildren: 'No items under {{label}}.',
        noMatch: 'No item matches “{{q}}”.',
        more: 'Show more',
        statusNote: {
          TO_VALIDATE: 'To be validated: the Legal Department has not validated this list yet; do not treat it as official.',
          VALIDATED: 'Validated by the Legal Department.',
          NONE: 'No items have been entered for this jurisdiction yet.',
        },
        source: 'Source: {{source}}',
        revision: 'Revision {{revision}}',
        validFrom: 'from {{date}}',
        validTo: 'until {{date}}',
        validBetween: 'from {{from}} to {{to}}',
        excel: 'Excel workbook',
        export: 'Export (Excel)',
        exportFailed: 'The workbook export failed. Try again.',
        import: 'Import a workbook',
        file: 'Workbook to import',
        imported: 'Import succeeded: {{count}} items (revision {{revision}}).',
        refused: 'Workbook refused: fix the following points, then import it again.',
        stale: 'The list changed since you read it: it has just been reloaded. Export it again before importing it.',
      },
    },
  },
};

const resources: Resources = {
  fr: { ...commonResources.fr, ...adminResources.fr },
  en: { ...commonResources.en, ...adminResources.en },
};

export function createAdminI18n(locale: Locale) {
  return createI18n(locale, resources);
}
