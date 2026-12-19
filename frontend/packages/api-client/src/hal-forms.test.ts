import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { ApiProblemError, createApiClient, newIdempotencyKey, type HalFormsTemplate, type Problem } from './index';
import { studioVersion } from './testing';

const BASE = 'http://api.test';
const VERSION = '/api/v1/product-studio/products/AUTO-TEST-GN/versions/1.0';
const server = setupServer();

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

const approve: HalFormsTemplate = {
  method: 'POST',
  target: `${VERSION}/legal-review/approve`,
  title: 'Donner le visa juridique',
  properties: [{ name: 'comment', required: false, type: 'textarea', maxLength: 2000 }],
};

const client = () => createApiClient({ baseUrl: BASE, getAccessToken: async () => 'jeton', locale: 'fr' });

describe('submitTemplate', () => {
  it('envoie la méthode, la cible, If-Match, Idempotency-Key et le corps du gabarit', async () => {
    let request: Request | undefined;
    let body: unknown;
    server.use(
      http.post(`${BASE}${VERSION}/legal-review/approve`, async (info) => {
        request = info.request;
        body = await info.request.json();
        return HttpResponse.json(studioVersion({ status: 'LEGALLY_APPROVED' }), { headers: { ETag: '"4"' } });
      }),
    );

    const result = await client().submitTemplate(approve, { comment: 'Conforme.' }, { etag: '"3"', idempotencyKey: 'cle-1' });

    expect(request?.headers.get('if-match')).toBe('"3"');
    expect(request?.headers.get('idempotency-key')).toBe('cle-1');
    expect(request?.headers.get('content-type')).toBe('application/json');
    expect(request?.headers.get('authorization')).toBe('Bearer jeton');
    expect(body).toEqual({ comment: 'Conforme.' });
    expect(result.version.status).toBe('LEGALLY_APPROVED');
    expect(result.etag).toBe('"4"');
  });

  it('convertit un 412 en ApiProblemError PRECONDITION_FAILED', async () => {
    const stale: Problem = {
      type: 'https://api.skyrocket.example/problems/precondition-failed',
      title: 'Version périmée',
      status: 412,
      code: 'PRECONDITION_FAILED',
      retryable: false,
    };
    server.use(
      http.post(`${BASE}${VERSION}/legal-review/approve`, () =>
        HttpResponse.json(stale, { status: 412, headers: { 'Content-Type': 'application/problem+json' } }),
      ),
    );

    const error = await client()
      .submitTemplate(approve, {}, { etag: '"2"', idempotencyKey: 'cle-2' })
      .catch((caught: unknown) => caught);

    expect(error).toBeInstanceOf(ApiProblemError);
    expect((error as ApiProblemError).problem.code).toBe('PRECONDITION_FAILED');
    expect((error as ApiProblemError).status).toBe(412);
  });

  it('fabrique des clés d’idempotence uniques', () => {
    expect(newIdempotencyKey()).not.toBe(newIdempotencyKey());
    expect(newIdempotencyKey()).toMatch(/^[0-9a-f-]{36}$/);
  });
});
