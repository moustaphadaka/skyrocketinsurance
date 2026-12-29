import assert from 'node:assert/strict';
import { test } from 'node:test';

import { parseDocument } from '../src/index.mjs';

test('parseDocument lit un document Arazzo 1.0 en YAML', () => {
  const document = parseDocument('arazzo: 1.0.1\ninfo:\n  title: Essai\n  version: 1.0.0\nworkflows: []\n');
  assert.equal(document.info.title, 'Essai');
  assert.deepEqual(document.workflows, []);
});

test('parseDocument refuse un texte qui n’est pas un document Arazzo 1.0', () => {
  assert.throws(() => parseDocument('openapi: 3.1.0\n'), /pas un document Arazzo 1\.0/);
  assert.throws(() => parseDocument('arazzo: 2.0.0\n'), /pas un document Arazzo 1\.0/);
  assert.throws(() => parseDocument('- a\n- b\n'), /pas un document Arazzo 1\.0/);
});
