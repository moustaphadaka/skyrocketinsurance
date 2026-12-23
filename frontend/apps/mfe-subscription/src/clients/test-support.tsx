import type { Party, PartySummary } from '@skyrocket/api-client';
import { party } from '@skyrocket/api-client/testing';
import { render } from '@testing-library/react';
import App from '../App';

export const API = 'http://api.test';

export const DIALLO: Party = party();

export function summary(extra: Partial<PartySummary> = {}): PartySummary {
  return {
    id: DIALLO.id,
    kind: 'PERSON',
    displayName: 'Mamadou DIALLO',
    primaryPhone: '+224622123456',
    birthDate: '1985-03-12',
    kycLevel: 'IDENTIFIED',
    score: 0.8,
    matchedOn: ['NAME', 'PHONETIC'],
    _links: { self: { href: `/api/v1/parties/${DIALLO.id}` } },
    ...extra,
  };
}

/** Monte la souscription sous /souscription, à l'adresse donnée, avec les rôles donnés. */
export function renderSubscription(path: string, roles: string[] = ['UNDERWRITER']) {
  window.history.replaceState(null, '', path);
  return render(
    <App apiBaseUrl={API} locale="fr" getAccessToken={async () => 'jeton'} basePath="/souscription" roles={roles} />,
  );
}
