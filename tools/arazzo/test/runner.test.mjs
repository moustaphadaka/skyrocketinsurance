import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { after, before, test } from 'node:test';

import { WorkflowError, runWorkflow } from '../src/runner.mjs';

// Contrat minimal : un devis créé (POST idempotent), tarifé (If-Match), et ses pièces lues (GET).
const openapi = {
  openapi: '3.1.0',
  paths: {
    '/api/v1/quotes': {
      post: {
        operationId: 'createQuote',
        'x-agent-risk': 'low',
        parameters: [{ $ref: '#/components/parameters/IdempotencyKey' }],
      },
    },
    '/api/v1/quotes/{id}/pricing': {
      parameters: [{ name: 'id', in: 'path', required: true }],
      post: {
        operationId: 'priceQuote',
        'x-agent-risk': 'low',
        parameters: [
          { name: 'If-Match', in: 'header', required: true },
          { $ref: '#/components/parameters/IdempotencyKey' },
          { name: 'lang', in: 'query' },
        ],
      },
    },
    '/api/v1/quotes/{id}/documents': {
      get: {
        operationId: 'getQuoteDocuments',
        'x-agent-risk': 'read',
        parameters: [{ name: 'id', in: 'path', required: true }],
      },
    },
  },
  components: {
    parameters: { IdempotencyKey: { name: 'Idempotency-Key', in: 'header', required: true } },
  },
};

const document = {
  arazzo: '1.0.1',
  workflows: [
    {
      workflowId: 'creerEtTarifer',
      inputs: { type: 'object', required: ['partyId'], properties: { partyId: { type: 'string' } } },
      steps: [
        {
          stepId: 'creer',
          operationId: 'createQuote',
          requestBody: {
            contentType: 'application/json',
            payload: { partyId: '$inputs.partyId', plan: 'TIERS', optionnel: '$inputs.absent' },
          },
          successCriteria: [{ condition: '$statusCode == 201' }],
          outputs: { quoteId: '$response.body#/id', etag: '$response.header.ETag' },
        },
        {
          stepId: 'tarifer',
          operationId: 'priceQuote',
          parameters: [
            { name: 'id', in: 'path', value: '$steps.creer.outputs.quoteId' },
            { name: 'If-Match', in: 'header', value: '$steps.creer.outputs.etag' },
            { name: 'lang', in: 'query', value: 'fr' },
          ],
          successCriteria: [{ condition: '$statusCode == 200' }, { condition: "$response.body#/status == 'PRICED'" }],
          outputs: { premium: '$response.body#/total/amount' },
        },
      ],
      outputs: { quoteId: '$steps.creer.outputs.quoteId', premium: '$steps.tarifer.outputs.premium' },
    },
    {
      workflowId: 'attendrePieces',
      inputs: { type: 'object', properties: { quoteId: { type: 'string' } } },
      steps: [
        {
          stepId: 'pieces',
          operationId: 'getQuoteDocuments',
          parameters: [{ name: 'id', in: 'path', value: '$inputs.quoteId' }],
          successCriteria: [{ condition: '$statusCode == 200' }, { condition: '$response.body#/complete == true' }],
          onFailure: [
            { name: 'enCours', type: 'retry', retryAfter: 2, retryLimit: 3, criteria: [{ condition: '$statusCode == 200' }] },
          ],
          outputs: { complete: '$response.body#/complete' },
        },
      ],
      outputs: { complete: '$steps.pieces.outputs.complete' },
    },
    {
      workflowId: 'tarifierSeul',
      steps: [
        {
          stepId: 'tarifer',
          operationId: 'priceQuote',
          parameters: [
            { name: 'id', in: 'path', value: 'q-1' },
            { name: 'If-Match', in: 'header', value: '"1"' },
          ],
          successCriteria: [{ condition: '$statusCode == 200' }],
          onFailure: [{ name: 'reessayer', type: 'retry', retryAfter: 1, retryLimit: 2 }],
        },
      ],
    },
  ],
};

let server;
let baseUrl;
let requests = [];
let handler = () => ({ status: 500, body: {} });

before(async () => {
  server = createServer((request, response) => {
    let raw = '';
    request.on('data', (chunk) => (raw += chunk));
    request.on('end', () => {
      const entry = { method: request.method, url: request.url, headers: request.headers, body: raw ? JSON.parse(raw) : undefined };
      requests.push(entry);
      const { status, body, headers = {}, type = 'application/json' } = handler(entry, requests.length);
      response.writeHead(status, { 'Content-Type': type, ...headers }).end(JSON.stringify(body));
    });
  });
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  baseUrl = `http://127.0.0.1:${server.address().port}`;
});

after(() => server.close());

function reset(next) {
  requests = [];
  handler = next;
}

const noWait = { sleeps: [], sleep(seconds) { this.sleeps.push(seconds); return Promise.resolve(); } };

test('exécute les étapes : paramètres, corps résolu, jeton, clé d’idempotence et sorties', async () => {
  reset((entry) =>
    entry.url === '/api/v1/quotes'
      ? { status: 201, body: { id: 'q-9' }, headers: { ETag: '"1"' } }
      : { status: 200, body: { status: 'PRICED', total: { amount: '125000' } }, headers: { ETag: '"2"' } },
  );
  const result = await runWorkflow(document, 'creerEtTarifer', {
    inputs: { partyId: 'p-1' },
    openapi,
    baseUrl,
    token: 'jeton-agent',
  });
  assert.deepEqual(result.outputs, { quoteId: 'q-9', premium: '125000' });
  assert.equal(requests.length, 2);
  const [creation, pricing] = requests;
  assert.equal(creation.method, 'POST');
  assert.deepEqual(creation.body, { partyId: 'p-1', plan: 'TIERS' });
  assert.equal(creation.headers.authorization, 'Bearer jeton-agent');
  assert.equal(creation.headers['content-type'], 'application/json');
  assert.match(creation.headers['idempotency-key'], /^[0-9a-f-]{36}$/);
  assert.equal(pricing.url, '/api/v1/quotes/q-9/pricing?lang=fr');
  assert.equal(pricing.headers['if-match'], '"1"');
  assert.notEqual(pricing.headers['idempotency-key'], creation.headers['idempotency-key']);
  assert.equal(result.steps.tarifer.status, 200);
});

test('une opération sans en-tête Idempotency-Key n’en reçoit pas ; la reprise attend puis réussit', async () => {
  reset((entry, count) => ({ status: 200, body: { complete: count >= 3 } }));
  const wait = { ...noWait, sleeps: [] };
  const result = await runWorkflow(document, 'attendrePieces', {
    inputs: { quoteId: 'q/1' },
    openapi,
    baseUrl,
    sleep: wait.sleep.bind(wait),
  });
  assert.deepEqual(result.outputs, { complete: true });
  assert.equal(requests.length, 3);
  assert.equal(requests[0].url, '/api/v1/quotes/q%2F1/documents');
  assert.equal(requests[0].headers['idempotency-key'], undefined);
  assert.deepEqual(wait.sleeps, [2, 2]);
});

test('la reprise garde la même clé d’idempotence et s’arrête après retryLimit', async () => {
  reset(() => ({ status: 503, body: { title: 'Indisponible', detail: 'Moteur de tarif indisponible.' }, type: 'application/problem+json' }));
  const wait = { ...noWait, sleeps: [] };
  await assert.rejects(
    runWorkflow(document, 'tarifierSeul', { openapi, baseUrl, sleep: wait.sleep.bind(wait) }),
    (error) => {
      assert.ok(error instanceof WorkflowError);
      assert.equal(error.stepId, 'tarifer');
      assert.equal(error.status, 503);
      assert.match(error.message, /tarifierSeul, étape tarifer : HTTP 503 — Moteur de tarif indisponible\./);
      return true;
    },
  );
  assert.equal(requests.length, 3);
  const keys = new Set(requests.map((entry) => entry.headers['idempotency-key']));
  assert.equal(keys.size, 1);
  assert.deepEqual(wait.sleeps, [1, 1]);
});

test('un critère non tenu sans onFailure arrête le workflow avec le détail du cœur', async () => {
  reset((entry) =>
    entry.url === '/api/v1/quotes'
      ? { status: 201, body: { id: 'q-9' }, headers: { ETag: '"1"' } }
      : { status: 200, body: { status: 'REFERRED' } },
  );
  await assert.rejects(runWorkflow(document, 'creerEtTarifer', { inputs: { partyId: 'p-1' }, openapi, baseUrl }), (error) => {
    assert.equal(error.stepId, 'tarifer');
    assert.equal(error.status, 200);
    assert.match(error.message, /critère non tenu : \$response\.body#\/status == 'PRICED'/);
    return true;
  });
  assert.equal(requests.length, 2);
});

test('un refus du cœur (409) arrête le workflow avec son problème RFC 9457', async () => {
  const problem = { type: 'urn:x', title: 'Transition refusée', status: 409, detail: 'Le devis D-1 est BOUND.', code: 'INVALID_STATE_TRANSITION' };
  reset(() => ({ status: 409, body: problem, type: 'application/problem+json' }));
  await assert.rejects(runWorkflow(document, 'creerEtTarifer', { inputs: { partyId: 'p-1' }, openapi, baseUrl }), (error) => {
    assert.equal(error.stepId, 'creer');
    assert.deepEqual(error.problem, problem);
    assert.match(error.message, /HTTP 409 — Le devis D-1 est BOUND\./);
    return true;
  });
});

test('une entrée obligatoire absente arrête avant tout appel', async () => {
  reset(() => ({ status: 201, body: {} }));
  await assert.rejects(runWorkflow(document, 'creerEtTarifer', { inputs: {}, openapi, baseUrl }), /entrée obligatoire absente : partyId/);
  assert.equal(requests.length, 0);
});

test('un workflow ou une opération inconnus sont refusés', async () => {
  await assert.rejects(runWorkflow(document, 'inconnu', { openapi, baseUrl }), /workflow inconnu : inconnu/);
  const broken = { workflows: [{ workflowId: 'w', steps: [{ stepId: 's', operationId: 'deleteEverything' }] }] };
  await assert.rejects(runWorkflow(broken, 'w', { openapi, baseUrl }), /opération inconnue : deleteEverything/);
});
