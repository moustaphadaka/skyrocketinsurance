import type { CatalogProductPage, ProductOffer, Quote } from '@skyrocket/api-client';
import { offerQuestionnaire, quote, quotePrice } from '@skyrocket/api-client/testing';
import { HttpResponse } from 'msw';

/** Offre de test d'AUTO-PART-GN 0.1 : trois formules, l'option Vol en Tiers Plus, cinq variables. */
export const OFFER: ProductOffer = {
  productCode: 'AUTO-PART-GN',
  productName: 'Auto Particulier Guinée',
  versionNumber: '0.1',
  jurisdiction: 'GN',
  currency: 'GNF',
  plans: [
    {
      code: 'TIERS',
      name: 'Tiers',
      coverages: [
        { code: 'RC', name: 'Responsabilité civile', included: true, mandatoryByLaw: true },
        { code: 'DEFENSE_RECOURS', name: 'Défense et recours', included: true, mandatoryByLaw: false },
      ],
    },
    {
      code: 'TIERS_PLUS',
      name: 'Tiers Plus',
      coverages: [
        { code: 'RC', name: 'Responsabilité civile', included: true, mandatoryByLaw: true },
        { code: 'DEFENSE_RECOURS', name: 'Défense et recours', included: true, mandatoryByLaw: false },
        { code: 'BRIS_GLACES', name: 'Bris de glaces', included: true, mandatoryByLaw: false },
        { code: 'VOL', name: 'Vol', included: false, mandatoryByLaw: false },
      ],
    },
    {
      code: 'TOUS_RISQUES',
      name: 'Tous Risques',
      coverages: [{ code: 'RC', name: 'Responsabilité civile', included: true, mandatoryByLaw: true }],
    },
  ],
  variables: [
    { code: 'puissanceFiscale', label: 'Puissance fiscale', type: 'NUMBER', values: [], minimum: '1', maximum: '50', adjustment: false },
    { code: 'energie', label: 'Énergie', type: 'TEXT', values: ['ESSENCE', 'DIESEL'], adjustment: false },
    { code: 'zone', label: 'Zone de circulation', type: 'TEXT', values: ['CONAKRY', 'INTERIEUR'], adjustment: false },
    { code: 'valeurVenale', label: 'Valeur vénale', type: 'NUMBER', values: [], minimum: '0', adjustment: false },
    { code: 'antivol', label: 'Antivol homologué', type: 'BOOLEAN', values: [], adjustment: false },
  ],
  _links: {
    self: { href: '/api/v1/catalog/products/AUTO-PART-GN/versions/0.1/offer' },
    version: { href: '/api/v1/catalog/products/AUTO-PART-GN/versions/0.1' },
  },
};

/** Catalogue publié : le produit auto en vente. */
export const CATALOG: CatalogProductPage = {
  items: [
    {
      code: 'AUTO-PART-GN',
      name: 'Auto Particulier Guinée',
      lineOfBusiness: 'AUTOMOBILE',
      jurisdiction: 'GN',
      currentVersion: { number: '0.1', status: 'PUBLISHED', commercialStart: '2027-01-01' },
      _links: { version: { href: '/api/v1/catalog/products/AUTO-PART-GN/versions/0.1' } },
    },
  ],
  nextCursor: null,
  _links: { self: { href: '/api/v1/catalog/products' } },
};

export const DRAFT: Quote = quote();

const SELF = `/api/v1/quotes/${DRAFT.id}`;

/** Devis tarifé : prix figé, TTC 157 000 GNF ; on peut l'émettre. */
export const PRICED: Quote = quote({
  status: 'PRICED',
  price: quotePrice(),
  total: { amount: '157000', currency: 'GNF' },
  _links: {
    ...DRAFT._links,
    issue: { href: `${SELF}/issue` },
  },
});

/** Devis émis, valable jusqu'au 8 février 2027 : il ne se modifie plus, il se révise. */
export const ISSUED: Quote = quote({
  status: 'ISSUED',
  price: quotePrice(),
  total: { amount: '157000', currency: 'GNF' },
  validUntil: '2027-02-08',
  issuedAt: '2027-01-09T10:00:00Z',
  issuedBy: 'agent',
  _links: {
    self: { href: SELF },
    party: DRAFT._links.party,
    history: { href: `${SELF}/history` },
    revisions: { href: `${SELF}/revisions` },
    compare: { href: `${SELF}/plan-comparisons` },
    revise: { href: `${SELF}/revisions` },
    cancel: { href: `${SELF}/cancellation` },
  },
});

/** Réponse Problem Details de l'API. */
export function problem(status: number, code: string, extra: object = {}) {
  return HttpResponse.json(
    { type: `https://api.skyrocket.example/problems/${code}`, title: code, status, code, retryable: false, ...extra },
    { status, headers: { 'Content-Type': 'application/problem+json' } },
  );
}

/** Texte d'un élément, espaces insécables des montants remplacés par des espaces simples. */
export function text(element: Element): string {
  return (element.textContent ?? '').replace(/[\u00a0\u202f]/g, ' ');
}

/** Offre d'AUTO-PART-GN 0.1 déclarée par son questionnaire (besoin, véhicule, circulation). */
export const QUESTIONNAIRE_OFFER: ProductOffer = { ...OFFER, questionnaire: offerQuestionnaire() };

/** Réponses complètes au questionnaire, sans antivol. */
export const ANSWERS = {
  usage: 'PRIVE',
  puissanceFiscale: 7,
  energie: 'ESSENCE',
  valeurVenale: 5000000,
  antivol: false,
  zone: 'CONAKRY',
  transportRemunere: false,
};

/** Devis en brouillon déclaré par le questionnaire. */
export const ANSWERED: Quote = quote({
  answers: ANSWERS,
  inputs: { puissanceFiscale: 7, energie: 'ESSENCE', valeurVenale: 5000000, antivol: false, zone: 'CONAKRY' },
});

/** Devis émis avec sa déclaration archivée. */
export const DECLARED: Quote = {
  ...ISSUED,
  answers: { ...ANSWERS, antivol: true, antivolMarque: 'Kryptos K2' },
  declaration: {
    declaredAt: '2027-01-09T10:00:00Z',
    answers: [
      { code: 'usage', purpose: 'NEED', label: 'Usage du véhicule', answer: 'PRIVE', answerLabel: 'Privé', contractual: false },
      { code: 'puissanceFiscale', purpose: 'RISK', label: 'Puissance fiscale (CV)', answer: 7, contractual: true },
      { code: 'valeurVenale', purpose: 'RISK', label: 'Valeur vénale (GNF)', answer: 5000000, contractual: true },
      { code: 'antivol', purpose: 'RISK', label: 'Antivol agréé', answer: true, contractual: true },
      { code: 'antivolMarque', purpose: 'RISK', label: "Marque de l'antivol", answer: 'Kryptos K2', contractual: true },
      { code: 'zone', purpose: 'RISK', label: 'Zone de circulation', answer: 'CONAKRY', answerLabel: 'Conakry', contractual: true },
      { code: 'remise', purpose: 'SALE', label: 'Remise commerciale (%)', answer: -5, contractual: false },
    ],
  },
};
