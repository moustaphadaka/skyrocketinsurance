import assert from 'node:assert/strict';
import { test } from 'node:test';

import { checkDocument } from '../src/check.mjs';

const openapi = {
  paths: {
    '/api/v1/quotes/{id}': {
      get: { operationId: 'getQuote', 'x-agent-risk': 'read', parameters: [{ name: 'id', in: 'path', required: true }] },
    },
    '/api/v1/quotes/{id}/issue': {
      post: {
        operationId: 'issueQuote',
        'x-agent-risk': 'high',
        parameters: [
          { name: 'id', in: 'path', required: true },
          { name: 'If-Match', in: 'header', required: true },
          { $ref: '#/components/parameters/IdempotencyKey' },
        ],
      },
    },
  },
  components: { parameters: { IdempotencyKey: { name: 'Idempotency-Key', in: 'header', required: true } } },
};

function workflow(overrides) {
  return {
    workflowId: 'emettre',
    'x-agent-risk': 'high',
    steps: [
      { stepId: 'lire', operationId: 'getQuote', parameters: [{ name: 'id', in: 'path', value: '$inputs.quoteId' }] },
      {
        stepId: 'emettre',
        operationId: 'issueQuote',
        parameters: [
          { name: 'id', in: 'path', value: '$inputs.quoteId' },
          { name: 'If-Match', in: 'header', value: '$steps.lire.outputs.etag' },
        ],
      },
    ],
    ...overrides,
  };
}

test('un document cohérent avec les contrats ne donne aucune alerte', () => {
  assert.deepEqual(checkDocument({ workflows: [workflow()] }, openapi), []);
});

test('signale une opération absente des contrats', () => {
  const document = { workflows: [workflow({ steps: [{ stepId: 'x', operationId: 'bindQuote' }] })] };
  assert.deepEqual(checkDocument(document, openapi), [
    { workflowId: 'emettre', stepId: 'x', message: 'opération inconnue des contrats : bindQuote' },
  ]);
});

test('signale une étape plus risquée que le x-agent-risk du workflow', () => {
  const findings = checkDocument({ workflows: [workflow({ 'x-agent-risk': 'low' })] }, openapi);
  assert.deepEqual(findings, [
    { workflowId: 'emettre', stepId: 'emettre', message: 'risque high au-dessus du x-agent-risk low du workflow' },
  ]);
});

test('signale un paramètre obligatoire manquant ou inconnu de l’opération', () => {
  const steps = [
    { stepId: 'emettre', operationId: 'issueQuote', parameters: [{ name: 'id', in: 'path', value: 'q' }, { name: 'X-Debug', in: 'header', value: '1' }] },
  ];
  assert.deepEqual(checkDocument({ workflows: [workflow({ steps })] }, openapi), [
    { workflowId: 'emettre', stepId: 'emettre', message: 'paramètre obligatoire absent : If-Match (header)' },
    { workflowId: 'emettre', stepId: 'emettre', message: 'paramètre inconnu de issueQuote : X-Debug (header)' },
  ]);
});

test('signale un workflow appelé ou annoncé inconnu', () => {
  const document = {
    workflows: [
      workflow({ 'x-mcp-prompt': { name: 'emettre', then: ['payer'] } }),
      { workflowId: 'tout', 'x-agent-risk': 'high', steps: [{ stepId: 'appel', workflowId: 'souscrire' }] },
    ],
  };
  assert.deepEqual(checkDocument(document, openapi), [
    { workflowId: 'emettre', message: 'x-mcp-prompt.then : workflow inconnu payer' },
    { workflowId: 'tout', stepId: 'appel', message: 'workflow appelé inconnu : souscrire' },
  ]);
});

test('accepte plusieurs contrats', () => {
  const [first, second] = [
    { paths: { '/a/{id}': openapi.paths['/api/v1/quotes/{id}'] } },
    { paths: { '/b/{id}/issue': openapi.paths['/api/v1/quotes/{id}/issue'] }, components: openapi.components },
  ];
  assert.deepEqual(checkDocument({ workflows: [workflow()] }, [first, second]), []);
});
