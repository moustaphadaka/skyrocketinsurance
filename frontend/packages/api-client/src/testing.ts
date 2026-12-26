import type { Party, ProductOfferQuestion, ProductOfferQuestionnaire, Quote, QuotePrice, StudioVersion } from './types';

/** Version d'atelier de test : brouillon AUTO-TEST-GN 1.0, sans gabarit, à compléter par `overrides`. */
export function studioVersion(overrides: Partial<StudioVersion> = {}): StudioVersion {
  const self = '/api/v1/product-studio/products/AUTO-TEST-GN/versions/1.0';
  return {
    code: 'AUTO-TEST-GN',
    number: '1.0',
    status: 'DRAFT',
    lineOfBusiness: 'AUTOMOBILE',
    jurisdiction: 'GN',
    currency: 'GNF',
    thirdPartyCarrier: true,
    definition: { name: { fr: 'Auto Test Guinée', en: 'Test Car Guinea' }, coverages: [], plans: [] },
    fingerprint: '9f2c0e8d6b4a1f3e5d7c9b0a2e4f6d8c1b3a5e7f9d0c2b4a6e8f0d1c3b5a7e9f',
    checksPassed: false,
    createdBy: { name: 'dt' },
    approvals: { legal: null, carrier: null },
    commercialStart: null,
    publishedAt: null,
    statusChangedAt: '2027-11-03T10:15:00Z',
    _links: {
      self: { href: self },
      checks: { href: `${self}/checks` },
      testResults: { href: `${self}/test-results` },
      simulations: { href: `${self}/simulations` },
      allowedActions: { href: `${self}/allowed-actions` },
      history: { href: `${self}/history` },
      'product-versions': { href: '/api/v1/product-studio/versions?product=AUTO-TEST-GN' },
    },
    _templates: {},
    ...overrides,
  };
}

/** Client de test : Mamadou DIALLO, personne identifiée (CNI guinéenne valide), à compléter par `overrides`. */
export function party(overrides: Partial<Party> = {}): Party {
  const id = '0194a1b2-0000-7000-8000-0000000000c1';
  const recorded = { channel: 'ASSISTED' as const, recordedAt: '2026-12-24T09:00:00Z', recordedBy: 'agent' };
  return {
    id,
    kind: 'PERSON',
    displayName: 'Mamadou DIALLO',
    person: { firstName: 'Mamadou', lastName: 'Diallo', birthDate: '1985-03-12', gender: 'M' },
    address: { divisionCode: 'GN-C-KAL', line: 'Quartier Almamya' },
    identifiers: [{ type: 'NATIONAL_ID', country: 'GN', value: 'GN19850312', validUntil: '2030-03-12' }],
    contacts: [{ kind: 'PHONE', value: '+224622123456', primary: true, whatsapp: true }],
    consents: {
      current: [
        { purpose: 'DATA_PROCESSING', granted: true, ...recorded },
        { purpose: 'MARKETING', granted: true, ...recorded },
      ],
      history: [
        { purpose: 'DATA_PROCESSING', granted: true, ...recorded },
        { purpose: 'MARKETING', granted: true, ...recorded },
      ],
    },
    kycLevel: 'IDENTIFIED',
    preferredLanguage: 'fr',
    preferredChannel: 'WHATSAPP',
    createdAt: '2026-12-24T09:00:00Z',
    createdBy: 'agent',
    _links: {
      self: { href: `/api/v1/parties/${id}` },
      consents: { href: `/api/v1/parties/${id}/consents` },
      messages: { href: `/api/v1/parties/${id}/messages` },
    },
    ...overrides,
  };
}

/** Prix figé de test : formule TIERS, net 135 000 GNF, TTC 157 000 GNF payable en une fois. */
export function quotePrice(overrides: Partial<QuotePrice> = {}): QuotePrice {
  const gnf = (amount: string) => ({ amount, currency: 'GNF' });
  return {
    currency: 'GNF',
    plan: 'TIERS',
    coverages: [
      { coverage: 'RC', premium: gnf('120000') },
      { coverage: 'DEFENSE_RECOURS', premium: gnf('15000') },
    ],
    total: gnf('135000'),
    pack: { jurisdiction: 'GN', version: '2000.1', effectiveFrom: '2000-01-01' },
    invoice: {
      netPremium: gnf('135000'),
      policyFee: gnf('5000'),
      taxes: [
        {
          code: 'TCA',
          label: { fr: 'Taxe sur les contrats d’assurance', en: 'Insurance premium tax' },
          rate: '0.12',
          base: gnf('140000'),
          amount: gnf('16800'),
        },
      ],
      rounding: gnf('200'),
      total: gnf('157000'),
    },
    termMonths: 12,
    schedule: [
      {
        number: 1,
        dueDate: '2027-01-15',
        netPremium: gnf('135000'),
        policyFee: gnf('5000'),
        taxes: gnf('16800'),
        rounding: gnf('200'),
        amount: gnf('157000'),
      },
    ],
    ...overrides,
  };
}

/** Devis de test : DEV-2027-000001 R1 en brouillon pour Mamadou DIALLO, AUTO-PART-GN 0.1, formule TIERS. */
export function quote(overrides: Partial<Quote> = {}): Quote {
  const id = '0194b2c3-0000-7000-8000-0000000000d1';
  const self = `/api/v1/quotes/${id}`;
  return {
    id,
    number: 'DEV-2027-000001',
    revision: 1,
    reference: 'DEV-2027-000001 R1',
    status: 'DRAFT',
    party: { id: '0194a1b2-0000-7000-8000-0000000000c1', displayName: 'Mamadou DIALLO', kycLevel: 'IDENTIFIED' },
    product: { code: 'AUTO-PART-GN', name: 'Auto Particulier Guinée', version: '0.1' },
    plan: 'TIERS',
    options: [],
    inputs: { puissanceFiscale: 7, energie: 'ESSENCE', zone: 'CONAKRY', valeurVenale: 5000000, antivol: false },
    answers: {},
    effectiveDate: '2027-01-15',
    createdAt: '2027-01-09T09:40:00Z',
    createdBy: 'agent',
    rules: [],
    _links: {
      self: { href: self },
      party: { href: '/api/v1/parties/0194a1b2-0000-7000-8000-0000000000c1' },
      history: { href: `${self}/history` },
      revisions: { href: `${self}/revisions` },
      update: { href: self },
      price: { href: `${self}/pricing` },
      compare: { href: `${self}/plan-comparisons` },
      cancel: { href: `${self}/cancellation` },
    },
    ...overrides,
  };
}

function question(
  code: string,
  step: string,
  type: ProductOfferQuestion['type'],
  label: string,
  more: Partial<ProductOfferQuestion> = {},
): ProductOfferQuestion {
  return { code, step, type, label, required: true, contractual: true, ...more };
}

/**
 * Questionnaire d'« Auto Particulier Guinée » 0.1 tel que l'offre le rend en français : besoin (usage), véhicule
 * (puissance, énergie, valeur vénale, antivol et sa marque si oui), circulation (zone, transport rémunéré).
 */
export function offerQuestionnaire(overrides: Partial<ProductOfferQuestionnaire> = {}): ProductOfferQuestionnaire {
  return {
    steps: [
      { code: 'BESOIN', title: 'Votre besoin', purpose: 'NEED' },
      { code: 'VEHICULE', title: 'Le véhicule', purpose: 'RISK' },
      { code: 'CIRCULATION', title: 'La circulation', purpose: 'RISK' },
    ],
    questions: [
      question('usage', 'BESOIN', 'LIST', 'Usage du véhicule', {
        contractual: false,
        options: [
          { value: 'PRIVE', label: 'Privé' },
          { value: 'PROFESSIONNEL', label: 'Professionnel' },
        ],
      }),
      question('puissanceFiscale', 'VEHICULE', 'NUMBER', 'Puissance fiscale (CV)', {
        variable: 'puissanceFiscale', minimum: '1', maximum: '50',
      }),
      question('energie', 'VEHICULE', 'LIST', 'Énergie', {
        variable: 'energie',
        options: [
          { value: 'ESSENCE', label: 'Essence' },
          { value: 'DIESEL', label: 'Gazole' },
        ],
      }),
      question('valeurVenale', 'VEHICULE', 'AMOUNT', 'Valeur vénale (GNF)', { variable: 'valeurVenale', minimum: '0' }),
      question('antivol', 'VEHICULE', 'BOOLEAN', 'Antivol agréé', {
        variable: 'antivol', help: "Dispositif homologué par l'assureur.",
      }),
      question('antivolMarque', 'VEHICULE', 'TEXT', "Marque de l'antivol", {
        maxLength: 100, showIf: [{ question: 'antivol', values: [true] }],
      }),
      question('zone', 'CIRCULATION', 'LIST', 'Zone de circulation', {
        variable: 'zone',
        options: [
          { value: 'CONAKRY', label: 'Conakry' },
          { value: 'INTERIEUR', label: 'Intérieur du pays' },
        ],
      }),
      question('transportRemunere', 'CIRCULATION', 'BOOLEAN', 'Transport rémunéré de personnes', { contractual: true }),
    ],
    ...overrides,
  };
}
