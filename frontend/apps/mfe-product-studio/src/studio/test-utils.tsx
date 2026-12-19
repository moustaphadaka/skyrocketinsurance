import type { HalFormsTemplate, StudioVersionSummary } from '@skyrocket/api-client';
import type { Locale } from '@skyrocket/i18n';
import { render } from '@testing-library/react';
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
