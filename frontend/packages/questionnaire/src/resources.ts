/** Traductions du questionnaire, à fusionner dans les ressources de chaque microfrontend qui l'affiche. */
export const questionnaireResources = {
  fr: {
    questionnaire: {
      purpose: { NEED: 'Analyse du besoin', RISK: 'Déclaration du risque', SALE: 'Conditions de vente' },
      yes: 'Oui',
      no: 'Non',
      choose: 'Choisir…',
      optional: '(facultatif)',
      contractual: 'Déclaration contractuelle',
      between: 'Entre {{minimum}} et {{maximum}}.',
      atLeast: 'Au moins {{minimum}}.',
      atMost: 'Au plus {{maximum}}.',
      errors: {
        number: 'Nombre attendu (par exemple 7 ou 12,5).',
        date: 'Date attendue.',
        between: 'La valeur doit être entre {{minimum}} et {{maximum}}.',
        atLeast: 'La valeur doit être au moins {{minimum}}.',
        atMost: 'La valeur doit être au plus {{maximum}}.',
        tooLong: '{{max}} caractères au plus.',
      },
    },
  },
  en: {
    questionnaire: {
      purpose: { NEED: 'Needs analysis', RISK: 'Risk declaration', SALE: 'Sale terms' },
      yes: 'Yes',
      no: 'No',
      choose: 'Choose…',
      optional: '(optional)',
      contractual: 'Contractual declaration',
      between: 'Between {{minimum}} and {{maximum}}.',
      atLeast: 'At least {{minimum}}.',
      atMost: 'At most {{maximum}}.',
      errors: {
        number: 'Number expected (for example 7 or 12.5).',
        date: 'Date expected.',
        between: 'The value must be between {{minimum}} and {{maximum}}.',
        atLeast: 'The value must be at least {{minimum}}.',
        atMost: 'The value must be at most {{maximum}}.',
        tooLong: '{{max}} characters at most.',
      },
    },
  },
};
