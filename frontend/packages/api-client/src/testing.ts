import type { Party, StudioVersion } from './types';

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
    createdAt: '2026-12-24T09:00:00Z',
    createdBy: 'agent',
    _links: { self: { href: `/api/v1/parties/${id}` }, consents: { href: `/api/v1/parties/${id}/consents` } },
    ...overrides,
  };
}
