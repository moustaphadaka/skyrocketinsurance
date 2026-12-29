import assert from 'node:assert/strict';
import { test } from 'node:test';

import { meets } from '../src/criteria.mjs';

const context = {
  inputs: {},
  steps: {},
  statusCode: 200,
  response: { headers: {}, body: { status: 'PRICED', complete: true, count: 3, items: [] } },
};

test('compare le statut HTTP', () => {
  assert.equal(meets({ condition: '$statusCode == 200' }, context), true);
  assert.equal(meets({ condition: '$statusCode == 201' }, context), false);
  assert.equal(meets({ condition: '$statusCode != 201' }, context), true);
});

test('compare une chaîne sans tenir compte de la casse', () => {
  assert.equal(meets({ condition: "$response.body#/status == 'PRICED'" }, context), true);
  assert.equal(meets({ condition: "$response.body#/status == 'priced'" }, context), true);
  assert.equal(meets({ condition: "$response.body#/status == 'REFERRED'" }, context), false);
});

test('compare booléens, nombres et null ; une valeur absente vaut null', () => {
  assert.equal(meets({ condition: '$response.body#/complete == true' }, context), true);
  assert.equal(meets({ condition: '$response.body#/count > 2' }, context), true);
  assert.equal(meets({ condition: '$response.body#/count <= 2' }, context), false);
  assert.equal(meets({ condition: '$response.body#/items/0/id != null' }, context), false);
  assert.equal(meets({ condition: '$response.body#/items/0/id == null' }, context), true);
});

test('combine par && et ||', () => {
  assert.equal(meets({ condition: "$statusCode == 200 && $response.body#/status == 'PRICED'" }, context), true);
  assert.equal(meets({ condition: '$statusCode == 200 && $response.body#/complete == false' }, context), false);
  assert.equal(meets({ condition: '$statusCode == 404 || $response.body#/complete == true' }, context), true);
});

test('refuse les critères regex, jsonpath et xpath', () => {
  assert.throws(
    () => meets({ condition: '$.items', context: '$response.body', type: 'jsonpath' }, context),
    /critère de type jsonpath non pris en charge/,
  );
  assert.throws(() => meets({ condition: '^2', context: '$statusCode', type: 'regex' }, context), /regex/);
});
