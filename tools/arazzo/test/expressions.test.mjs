import assert from 'node:assert/strict';
import { test } from 'node:test';

import { evaluate, resolveValue } from '../src/expressions.mjs';

const context = {
  inputs: { client: '622 12 34 56', answers: { zone: 'CONAKRY' } },
  steps: { creerDevis: { outputs: { quoteId: 'q-1', etag: '"3"' } } },
  statusCode: 201,
  response: {
    headers: { etag: '"4"', 'content-type': 'application/json' },
    body: { items: [{ id: 'p-1' }], 'a/b': { '~x': 7 }, complete: false },
  },
};

test('lit une entrée, une entrée imbriquée et la sortie d’une étape', () => {
  assert.equal(evaluate('$inputs.client', context), '622 12 34 56');
  assert.equal(evaluate('$inputs.answers.zone', context), 'CONAKRY');
  assert.equal(evaluate('$steps.creerDevis.outputs.quoteId', context), 'q-1');
});

test('lit le statut, un en-tête sans casse et le corps par pointeur JSON', () => {
  assert.equal(evaluate('$statusCode', context), 201);
  assert.equal(evaluate('$response.header.ETag', context), '"4"');
  assert.equal(evaluate('$response.body#/items/0/id', context), 'p-1');
  assert.equal(evaluate('$response.body#/a~1b/~0x', context), 7);
  assert.equal(evaluate('$response.body#/complete', context), false);
  assert.deepEqual(evaluate('$response.body', context), context.response.body);
});

test('une valeur absente vaut undefined', () => {
  assert.equal(evaluate('$response.body#/items/3/id', context), undefined);
  assert.equal(evaluate('$inputs.inconnue', context), undefined);
  assert.equal(evaluate('$steps.inconnue.outputs.x', context), undefined);
});

test('une expression inconnue est refusée', () => {
  assert.throws(() => evaluate('$url', context), /expression non prise en charge : \$url/);
  assert.throws(() => evaluate('$response.query.x', context), /expression non prise en charge/);
});

test('résout les valeurs : expression entière, incrustée, objets et tableaux', () => {
  assert.equal(resolveValue('$steps.creerDevis.outputs.quoteId', context), 'q-1');
  assert.equal(resolveValue('Devis {$steps.creerDevis.outputs.quoteId} ({$statusCode})', context), 'Devis q-1 (201)');
  assert.deepEqual(
    resolveValue({ quoteId: '$steps.creerDevis.outputs.quoteId', method: 'BANK_TRANSFER', list: ['$inputs.client', 3] }, context),
    { quoteId: 'q-1', method: 'BANK_TRANSFER', list: ['622 12 34 56', 3] },
  );
  assert.deepEqual(resolveValue('$inputs.answers', context), { zone: 'CONAKRY' });
  assert.equal(resolveValue('$inputs.absente', context), undefined);
  assert.equal(resolveValue(true, context), true);
});
