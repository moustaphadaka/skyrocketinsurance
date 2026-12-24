import { render } from '@testing-library/react';
import { HttpResponse } from 'msw';
import App from './App';

export const API = 'http://api.test';

export function page<T>(items: T[]): { items: T[]; nextCursor: null; _links: { self: { href: string } } } {
  return { items, nextCursor: null, _links: { self: { href: '/' } } };
}

/** Réponse d'erreur RFC 9457 avec des erreurs rattachées à des champs. */
export function problem(status: number, code: string, errors: { pointer: string; code: string; message: string }[] = []) {
  return HttpResponse.json(
    { type: `https://api.skyrocket.example/problems/${code.toLowerCase()}`, title: code, status, code, retryable: false, errors },
    { status, headers: { 'Content-Type': 'application/problem+json' } },
  );
}

export function renderAdmin(path: string, roles: string[] = ['TENANT_ADMIN']) {
  window.history.replaceState(null, '', path);
  render(<App apiBaseUrl={API} locale="fr" getAccessToken={async () => 'jeton'} basePath="/administration" roles={roles} />);
}
