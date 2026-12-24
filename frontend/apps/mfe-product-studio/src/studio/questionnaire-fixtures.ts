import type { PricingModel, ProductDefinition, Questionnaire } from '@skyrocket/api-client';

/** Modèle tarifaire de test : trois variables de risque, une remise (ajustement) et une durée. */
export const PRICING: PricingModel = {
  variables: [
    { code: 'puissanceFiscale', label: { fr: 'Puissance fiscale', en: 'Fiscal horsepower' }, type: 'NUMBER', minimum: '1', maximum: '50' },
    { code: 'energie', label: { fr: 'Énergie', en: 'Fuel' }, type: 'TEXT', values: ['ESSENCE', 'DIESEL'] },
    { code: 'antivol', label: { fr: 'Antivol agréé', en: 'Approved anti-theft device' }, type: 'BOOLEAN' },
    { code: 'remise', label: { fr: 'Remise (%)', en: 'Discount (%)' }, type: 'NUMBER', minimum: '-20', maximum: '0' },
    { code: 'duree', label: { fr: 'Durée', en: 'Term' }, type: 'TEXT', values: ['12', '6'] },
  ],
  tables: [],
  coverages: [{ coverage: 'RC', steps: [{ type: 'FORMULA', expression: '1000.0', into: 'premium' }, { type: 'ADJUSTMENT', variable: 'remise' }] }],
  tests: [],
  term: { variable: 'duree' },
};

/** Questionnaire de test : besoin, puis risque avec une marque d'antivol posée seulement si antivol vaut oui. */
export const QUESTIONNAIRE: Questionnaire = {
  steps: [
    { code: 'BESOIN', title: { fr: 'Votre besoin', en: 'Your needs' }, purpose: 'NEED' },
    { code: 'VEHICULE', title: { fr: 'Le véhicule', en: 'The vehicle' }, purpose: 'RISK' },
    { code: 'CONDITIONS', title: { fr: 'Conditions', en: 'Conditions' }, purpose: 'SALE' },
  ],
  questions: [
    {
      code: 'usage', step: 'BESOIN', type: 'LIST', label: { fr: 'Usage du véhicule', en: 'Vehicle use' }, required: true,
      options: [{ value: 'PRIVE', label: { fr: 'Privé', en: 'Private' } }, { value: 'PRO', label: { fr: 'Professionnel', en: 'Business' } }],
    },
    { code: 'puissanceFiscale', step: 'VEHICULE', type: 'NUMBER', label: { fr: 'Puissance fiscale (CV)', en: 'Fiscal horsepower' }, required: true, contractual: true, variable: 'puissanceFiscale' },
    {
      code: 'energie', step: 'VEHICULE', type: 'LIST', label: { fr: 'Énergie', en: 'Fuel' }, required: true, contractual: true, variable: 'energie',
      options: [{ value: 'ESSENCE', label: { fr: 'Essence', en: 'Petrol' } }, { value: 'DIESEL', label: { fr: 'Gazole', en: 'Diesel' } }],
    },
    {
      code: 'antivol', step: 'VEHICULE', type: 'BOOLEAN', label: { fr: 'Antivol agréé', en: 'Approved anti-theft device' },
      help: { fr: 'Un antivol agréé réduit la prime vol.', en: 'An approved device lowers the theft premium.' }, required: true, contractual: true, variable: 'antivol',
    },
    {
      code: 'antivolMarque', step: 'VEHICULE', type: 'TEXT', label: { fr: "Marque de l'antivol", en: 'Anti-theft device brand' }, required: true, contractual: true,
      maxLength: 100, showIf: [{ question: 'antivol', values: [true] }],
    },
    { code: 'remise', step: 'CONDITIONS', type: 'NUMBER', label: { fr: 'Remise (%)', en: 'Discount (%)' }, required: true, variable: 'remise' },
    {
      code: 'duree', step: 'CONDITIONS', type: 'LIST', label: { fr: 'Durée', en: 'Term' }, required: true, variable: 'duree',
      options: [{ value: '12', label: { fr: '12 mois', en: '12 months' } }, { value: '6', label: { fr: '6 mois', en: '6 months' } }],
    },
  ],
};

/** Définition de test : une garantie, une formule, le modèle tarifaire et, au choix, le questionnaire. */
export function questionnaireDefinition(questionnaire?: Questionnaire): ProductDefinition {
  return {
    name: { fr: 'Auto Test Guinée', en: 'Test Car Guinea' },
    coverages: [{ code: 'RC', name: { fr: 'Responsabilité civile' }, nature: 'LIABILITY', mandatoryByLaw: true }],
    plans: [{ code: 'TIERS', name: { fr: 'Tiers' }, coverages: [{ coverageCode: 'RC', inclusion: 'INCLUDED' }] }],
    pricing: PRICING,
    ...(questionnaire ? { questionnaire } : {}),
  };
}
