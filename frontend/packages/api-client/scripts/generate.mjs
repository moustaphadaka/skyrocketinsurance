// Génère les types TypeScript des contrats OpenAPI (contracts/openapi/*.yaml) dans src/generated.
// openapi-typescript s'appuie sur l'API JavaScript de TypeScript 5, absente de TypeScript 7 : il tourne
// donc dans une installation isolée (pnpm dlx), avec des versions figées.
//
//   node scripts/generate.mjs          régénère les fichiers
//   node scripts/generate.mjs --check  échoue si les fichiers versionnés ne correspondent plus aux contrats
import { execFileSync } from 'node:child_process';
import { mkdtempSync, readFileSync, readdirSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { basename, dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const OPENAPI_TYPESCRIPT = 'openapi-typescript@7.13.0';
const TYPESCRIPT = 'typescript@5.9.3';

const here = dirname(fileURLToPath(import.meta.url));
const contracts = resolve(here, '../../../../contracts/openapi');
const generated = resolve(here, '../src/generated');
const check = process.argv.includes('--check');
const target = check ? mkdtempSync(join(tmpdir(), 'skyrocket-api-types-')) : generated;

const stale = [];
for (const file of readdirSync(contracts).filter((name) => name.endsWith('.yaml'))) {
  const output = join(target, `${basename(file, '.yaml')}.ts`);
  execFileSync(
    'pnpm',
    ['--silent', `--package=${OPENAPI_TYPESCRIPT}`, `--package=${TYPESCRIPT}`, 'dlx', 'openapi-typescript',
      join(contracts, file), '--output', output],
    { stdio: ['ignore', 'ignore', 'inherit'] },
  );
  if (check && readFileSync(output, 'utf8') !== readFileSync(join(generated, basename(output)), 'utf8')) {
    stale.push(basename(output));
  }
}
if (check) {
  rmSync(target, { recursive: true, force: true });
  if (stale.length > 0) {
    console.error(`Types d'API périmés : ${stale.join(', ')}. Lancer : pnpm --filter @skyrocket/api-client generate`);
    process.exit(1);
  }
  console.log("Types d'API à jour.");
}
