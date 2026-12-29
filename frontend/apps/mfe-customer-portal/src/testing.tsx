import type { PortalBrand, PortalSession } from '@skyrocket/api-client';
import { render } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import App from './App';

export const API = 'http://api.test';
export const TENANT = 'SKYROCKET';
export const PORTAL = `${API}/api/v1/portal`;

export const BRAND: PortalBrand = { code: TENANT, name: 'Assurances du Fleuve', primaryColor: '#AA3300' };

export function session(extra: Partial<PortalSession> = {}): PortalSession {
  return { accessToken: 'jeton-portail', tokenType: 'Bearer', expiresAt: new Date(Date.now() + 30 * 60_000).toISOString(), ...extra };
}

export function problem(status: number, code: string, extra: Record<string, unknown> = {}) {
  return HttpResponse.json(
    { type: `https://api.skyrocket.example/problems/${code.toLowerCase()}`, title: code, status, code, retryable: status === 429, ...extra },
    { status, headers: { 'Content-Type': 'application/problem+json' } },
  );
}

export const brandHandler = http.get(`${PORTAL}/${TENANT}/brand`, () => HttpResponse.json(BRAND));

/** Ouvre l'espace client à l'adresse donnée. */
export function renderAt(path: string) {
  window.history.replaceState(null, '', path);
  return render(<App apiBaseUrl={API} />);
}

/** Jeton d'appareil de confiance déjà gardé par le navigateur. */
export function trustedDevice(token: string) {
  localStorage.setItem(`skyrocket.portal.${TENANT}.device`, token);
}

export function storedDevice(): string | null {
  return localStorage.getItem(`skyrocket.portal.${TENANT}.device`);
}

export function storedSession(): string | null {
  return sessionStorage.getItem(`skyrocket.portal.${TENANT}.session`);
}

/** Session ouverte et encore valide, gardée par l'onglet. */
export function signedIn(token = 'jeton-portail') {
  sessionStorage.setItem(
    `skyrocket.portal.${TENANT}.session`,
    JSON.stringify({ accessToken: token, expiresAt: new Date(Date.now() + 30 * 60_000).toISOString() }),
  );
}
