import type {
  ChecksReport,
  HalFormsTemplate,
  JurisdictionPack,
  Problem,
  ProductDefinition,
  StudioVersion,
  StudioVersionSummary,
} from '@skyrocket/api-client';
import { studioVersion } from '@skyrocket/api-client/testing';
import type { Locale } from '@skyrocket/i18n';
import { render } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import App from '../App';

export const API = 'http://api.test';
export const VERSION_PATH = '/api/v1/product-studio/products/AUTO-TEST-GN/versions/1.0';

export function renderStudio(locale: Locale, path: string) {
  window.history.replaceState(null, '', path);
  render(<App apiBaseUrl={API} locale={locale} getAccessToken={async () => 'jeton'} basePath="/produits" />);
}

/** Gabarit HAL-FORMS tel que le serveur le décrit pour la version de test. */
export function template(
  relativePath: string,
  title: string,
  properties: HalFormsTemplate['properties'] = [],
): HalFormsTemplate {
  return { method: 'POST', target: `${VERSION_PATH}/${relativePath}`, title, properties };
}

export function summary(
  code: string,
  name: string,
  status: StudioVersionSummary['status'],
  templates: StudioVersionSummary['_templates'] = {},
): StudioVersionSummary {
  return {
    code,
    number: '1.0',
    name,
    lineOfBusiness: 'AUTOMOBILE',
    jurisdiction: 'GN',
    status,
    statusChangedAt: '2027-11-03T10:15:00Z',
    _links: { self: { href: `/api/v1/product-studio/products/${code}/versions/1.0` } },
    _templates: templates,
  };
}

export const FAILED_CHECKS: ChecksReport = {
  passed: false,
  checks: [{ code: 'STRUCTURE', status: 'FAILED', findings: [{ pointer: '/coverages', message: 'Au moins une garantie.' }] }],
};

/** Brouillon modifiable : le serveur propose le gabarit updateDefinition. */
export function draft(definition?: ProductDefinition): StudioVersion {
  return studioVersion({
    ...(definition ? { definition } : {}),
    _templates: {
      updateDefinition: { method: 'PUT', target: `${VERSION_PATH}/definition`, title: 'Modifier la définition', properties: [] },
    },
  });
}

/** Serveur du brouillon : version servie par `current()` (ETag "3") et contrôles servis par `checks()`. */
export function draftApi(current: () => StudioVersion, checks: () => ChecksReport = () => FAILED_CHECKS) {
  const reads = { version: 0, checks: 0 };
  return {
    reads,
    handlers: [
      http.get(`${API}${VERSION_PATH}`, () => {
        reads.version += 1;
        return HttpResponse.json(current(), { headers: { ETag: '"3"' } });
      }),
      http.get(`${API}${VERSION_PATH}/checks`, () => {
        reads.checks += 1;
        return HttpResponse.json(checks());
      }),
    ],
  };
}

/** Pack juridictionnel de développement de la Guinée (valeurs fictives), tel que le sert l'API. */
export const GUINEA_PACK: JurisdictionPack = {
  jurisdiction: 'GN',
  version: '2026.1',
  effectiveFrom: '2026-01-01',
  label: { fr: 'Pack Guinée — développement', en: 'Guinea pack — development' },
  remark: { fr: 'Valeurs fictives pour le développement.', en: 'Fictitious values for development.' },
  legalRegime: 'GN_CODE_ASSURANCES_2016',
  currency: 'GNF',
  invoiceRounding: { increment: '100', mode: 'HALF_UP' },
  languages: ['fr', 'en'],
  taxCategories: [
    { code: 'AUTO_RC', label: { fr: 'Responsabilité civile automobile', en: 'Motor third-party liability' } },
    { code: 'AUTO_DOMMAGES', label: { fr: 'Dommages automobile', en: 'Motor own damage' } },
    { code: 'MRH', label: { fr: 'Multirisque habitation', en: 'Home insurance' } },
  ],
  taxes: [
    {
      code: 'TAXE_CONTRATS',
      label: { fr: 'Taxe sur les contrats d’assurance (fictive)', en: 'Insurance contract tax (fictitious)' },
      rate: '0.10',
      categories: ['AUTO_RC', 'AUTO_DOMMAGES', 'MRH'],
      includeFees: true,
    },
    {
      code: 'CONTRIBUTION_FGA',
      label: { fr: 'Contribution au fonds de garantie automobile (fictive)', en: 'Motor guarantee fund levy (fictitious)' },
      rate: '0.025',
      categories: ['AUTO_RC'],
      includeFees: false,
    },
  ],
  policyFees: [
    {
      linesOfBusiness: ['AUTOMOBILE', 'DEUX_TROIS_ROUES'],
      bands: [{ upTo: '100000', amount: '3000' }, { upTo: '500000', amount: '5000' }, { amount: '10000' }],
    },
    { linesOfBusiness: ['HABITATION'], bands: [{ amount: '2500' }] },
  ],
  motorLiabilityMinimums: [
    {
      linesOfBusiness: ['AUTOMOBILE'],
      table: {
        code: 'RC_MIN_AUTO',
        label: { fr: 'Tarif minimum RC automobile (fictif)', en: 'Minimum motor liability tariff (fictitious)' },
        hitPolicy: 'FIRST',
        inputs: ['puissanceFiscale'],
        rows: [
          { when: ['< 7'], result: '40000' },
          { when: ['< 12'], result: '60000' },
          { when: ['-'], result: '90000' },
        ],
      },
    },
  ],
  nonPayment: { formalNoticeAfterDays: 10, suspensionAfterDays: 30, cancellationAfterDays: 10 },
  commissionCaps: [
    { categories: ['AUTO_RC'], maxPercent: '10' },
    { categories: ['AUTO_DOMMAGES', 'MRH'], maxPercent: '20' },
  ],
  _links: { self: { href: '/api/v1/jurisdiction-packs/GN' } },
};

const NO_PACK: Problem = {
  type: 'https://api.skyrocket.example/problems/resource-not-found',
  title: 'Ressource introuvable',
  status: 404,
  code: 'RESOURCE_NOT_FOUND',
  retryable: false,
  errors: [],
};

/** Pack de la Guinée servi par l'API, ou 404 quand aucun pack n'est en vigueur ; `urls` reçoit chaque URL lue. */
export function packHandler(pack: JurisdictionPack | null = GUINEA_PACK, urls: string[] = []) {
  return http.get(`${API}/api/v1/jurisdiction-packs/GN`, ({ request }) => {
    urls.push(request.url);
    return pack
      ? HttpResponse.json(pack)
      : HttpResponse.json(NO_PACK, { status: 404, headers: { 'Content-Type': 'application/problem+json' } });
  });
}
