// Budgets de poids du back-office (§8.5 du plan directeur) : le shell charge au plus 150 Ko de JavaScript
// compressé au démarrage, chaque microfrontend au plus 250 Ko quand on l'ouvre.
//
// La mesure est faite dans Chromium sur les builds de production (apps/*/dist) : on additionne la
// taille gzip de chaque fichier JavaScript réellement chargé, d'abord pour l'accueil du shell, puis pour
// l'ouverture du catalogue (microfrontend de l'usine à produits). Prérequis : `pnpm nx run-many -t build`.
//
//   node scripts/check-bundle-budget.mjs
//   CHROMIUM_EXECUTABLE=/chemin/vers/chromium node scripts/check-bundle-budget.mjs
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { gzipSync } from 'node:zlib';
import { dists, openBrowser, originOf, productStudioOrigin, requireBuilds, serve, stop } from './browser-support.mjs';

const KB = 1024;
const BUDGETS = { shell: 150 * KB, productStudio: 250 * KB };

requireBuilds();
const remoteOrigin = productStudioOrigin();
const shellServer = await serve(dists.shell, 0);
const shellOrigin = originOf(shellServer);
const remoteServer = await serve(dists.productStudio, Number(new URL(remoteOrigin).port));

const { browser, page } = await openBrowser();
const loaded = { shell: new Map(), productStudio: new Map() };
let phase = 'shell';
try {
  page.on('response', (response) => {
    const url = new URL(response.url());
    if (!url.pathname.endsWith('.js')) {
      return;
    }
    const owner = url.origin === shellOrigin ? 'shell' : url.origin === remoteOrigin ? 'productStudio' : null;
    if (owner) {
      const bytes = gzipSync(readFileSync(join(dists[owner], url.pathname))).length;
      // Un fichier du distant chargé au démarrage du shell compte dans le budget du shell.
      loaded[phase === 'shell' ? 'shell' : owner].set(`${owner}:${url.pathname}`, bytes);
    }
  });

  await page.goto(`${shellOrigin}/`, { waitUntil: 'networkidle' });
  await page.getByRole('link', { name: 'Usine à produits' }).waitFor();

  phase = 'productStudio';
  await page.getByRole('link', { name: 'Usine à produits' }).click();
  await page.getByRole('heading', { name: 'Catalogue publié' }).waitFor();
  await page.waitForLoadState('networkidle');
} finally {
  await browser.close();
  await stop(shellServer);
  await stop(remoteServer);
}

let failed = false;
for (const [name, files] of Object.entries(loaded)) {
  const total = [...files.values()].reduce((sum, bytes) => sum + bytes, 0);
  const ok = total <= BUDGETS[name];
  failed ||= !ok;
  console.log(`${ok ? '✔' : '✘'} ${name} : ${(total / KB).toFixed(1)} Ko gzip (budget ${BUDGETS[name] / KB} Ko, ${files.size} fichiers)`);
  for (const [file, bytes] of [...files.entries()].sort((a, b) => b[1] - a[1])) {
    console.log(`    ${(bytes / KB).toFixed(1).padStart(6)} Ko  ${file}`);
  }
}
process.exit(failed ? 1 : 0);
