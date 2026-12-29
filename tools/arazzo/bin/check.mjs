#!/usr/bin/env node
// Contrôle les workflows Arazzo du dépôt (contracts/arazzo) face aux contrats OpenAPI (contracts/openapi) :
// opérations connues, risque déclaré, paramètres obligatoires, workflows appelés ou annoncés. Sort en erreur à la
// première alerte. Usage : node bin/check.mjs [dossier des contrats]
import { readFileSync, readdirSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { parse } from 'yaml';

import { checkDocument } from '../src/check.mjs';

const here = path.dirname(fileURLToPath(import.meta.url));
const contracts = path.resolve(process.argv[2] ?? path.join(here, '../../../contracts'));

function load(directory, suffix) {
  return readdirSync(directory)
    .filter((name) => name.endsWith(suffix))
    .sort()
    .map((name) => ({ name, document: parse(readFileSync(path.join(directory, name), 'utf8')) }));
}

const openapi = load(path.join(contracts, 'openapi'), '.yaml').map((entry) => entry.document);
const documents = load(path.join(contracts, 'arazzo'), '.arazzo.yaml');
let workflows = 0;
const findings = [];
for (const { name, document } of documents) {
  workflows += document.workflows?.length ?? 0;
  for (const finding of checkDocument(document, openapi)) {
    findings.push(`  - ${name} › ${finding.workflowId}${finding.stepId ? ` › ${finding.stepId}` : ''} : ${finding.message}`);
  }
}
if (documents.length === 0) findings.push(`  - aucun document Arazzo dans ${path.join(contracts, 'arazzo')}`);
if (findings.length > 0) {
  console.error(`ÉCHEC\n${findings.join('\n')}`);
  process.exit(1);
}
console.log(`OK : ${documents.length} document(s), ${workflows} workflow(s) cohérents avec ${openapi.length} contrat(s).`);
