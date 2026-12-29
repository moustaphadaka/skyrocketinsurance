// Vérifie les règles Spectral « agent-ready » (§9.12 du plan directeur) :
// 1. la fixture conforme ne produit aucune alerte ;
// 2. la fixture non conforme déclenche chacune des règles maison ;
// 3. les contrats de contracts/openapi ne produisent aucune alerte ;
// 4. les mêmes vérifications pour les workflows Arazzo (§9.9) et leur jeu de règles .spectral-arazzo.yaml.
import { execFileSync } from 'node:child_process';
import { existsSync, readdirSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(here, '..');
const contractsDir = path.resolve(root, '../../contracts/openapi');
const workflowsDir = path.resolve(root, '../../contracts/arazzo');
const spectralBin = path.join(root, 'node_modules/.bin/spectral');

const EXPECTED_RULES = [
  'skyrocket-operation-id-verb-noun',
  'skyrocket-operation-description-min-length',
  'skyrocket-agent-risk-required',
  'skyrocket-agent-risk-values',
  'skyrocket-error-responses-problem-json',
  'skyrocket-response-examples',
  'skyrocket-post-idempotency-key',
  'skyrocket-list-cursor-pagination',
];

const EXPECTED_ARAZZO_RULES = [
  'skyrocket-arazzo-actors',
  'skyrocket-arazzo-agent-risk-required',
  'skyrocket-arazzo-agent-risk-values',
  'skyrocket-arazzo-description',
];

// Sévérités Spectral : 0 erreur, 1 avertissement, 2 information, 3 conseil.
const BLOCKING = new Set([0, 1]);

function lint(file, ruleset = '.spectral.yaml') {
  let stdout;
  try {
    stdout = execFileSync(
      spectralBin,
      ['lint', file, '--ruleset', path.join(root, ruleset), '--format', 'json', '--quiet'],
      { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] },
    );
  } catch (error) {
    // Spectral sort en erreur dès qu'il trouve un problème : le JSON est dans stdout.
    stdout = error.stdout;
    if (!stdout) throw error;
  }
  const trimmed = stdout.trim();
  return trimmed === '' || trimmed.startsWith('No results') ? [] : JSON.parse(trimmed);
}

const failures = [];
const describe = (results) =>
  results.map((r) => `  - ${r.code} (${r.path.join('.')}) : ${r.message}`).join('\n');

// 1. Fixture conforme.
const valid = lint(path.join(here, 'fixtures/valid.yaml')).filter((r) => BLOCKING.has(r.severity));
if (valid.length > 0) {
  failures.push(`La fixture conforme produit ${valid.length} alerte(s) :\n${describe(valid)}`);
}

// 2. Fixture non conforme : chaque règle maison doit se déclencher.
const invalidCodes = new Set(lint(path.join(here, 'fixtures/invalid.yaml')).map((r) => r.code));
for (const rule of EXPECTED_RULES) {
  if (!invalidCodes.has(rule)) failures.push(`La règle ${rule} ne détecte pas la fixture non conforme.`);
}

// 3. Contrats du dépôt.
const contracts = readdirSync(contractsDir).filter((f) => f.endsWith('.yaml'));
if (contracts.length === 0) failures.push(`Aucun contrat trouvé dans ${contractsDir}.`);
for (const contract of contracts) {
  const results = lint(path.join(contractsDir, contract)).filter((r) => BLOCKING.has(r.severity));
  if (results.length > 0) {
    failures.push(`Le contrat ${contract} produit ${results.length} alerte(s) :\n${describe(results)}`);
  }
}

// 4. Workflows Arazzo : fixture conforme, fixture non conforme, documents du dépôt.
const ARAZZO = '.spectral-arazzo.yaml';
const arazzoValid = lint(path.join(here, 'fixtures/arazzo-valid.yaml'), ARAZZO).filter((r) =>
  BLOCKING.has(r.severity),
);
if (arazzoValid.length > 0) {
  failures.push(`La fixture Arazzo conforme produit ${arazzoValid.length} alerte(s) :\n${describe(arazzoValid)}`);
}
const arazzoInvalid = new Set(lint(path.join(here, 'fixtures/arazzo-invalid.yaml'), ARAZZO).map((r) => r.code));
for (const rule of EXPECTED_ARAZZO_RULES) {
  if (!arazzoInvalid.has(rule)) failures.push(`La règle ${rule} ne détecte pas la fixture Arazzo non conforme.`);
}
const workflows = existsSync(workflowsDir)
  ? readdirSync(workflowsDir).filter((f) => f.endsWith('.arazzo.yaml'))
  : [];
if (workflows.length === 0) failures.push(`Aucun workflow Arazzo trouvé dans ${workflowsDir}.`);
for (const workflow of workflows) {
  const results = lint(path.join(workflowsDir, workflow), ARAZZO).filter((r) => BLOCKING.has(r.severity));
  if (results.length > 0) {
    failures.push(`Le workflow ${workflow} produit ${results.length} alerte(s) :\n${describe(results)}`);
  }
}

if (failures.length > 0) {
  console.error(`ÉCHEC\n${failures.join('\n')}`);
  process.exit(1);
}
console.log(
  `OK : ${EXPECTED_RULES.length} règles vérifiées, ${contracts.length} contrat(s) sans alerte ; ` +
    `${EXPECTED_ARAZZO_RULES.length} règles Arazzo, ${workflows.length} document(s) de workflows sans alerte.`,
);
