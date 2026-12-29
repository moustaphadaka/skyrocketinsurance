// Budgets de poids du back-office (§8.5 du plan directeur) : le shell charge au plus 150 Ko de JavaScript
// compressé au démarrage, chaque microfrontend au plus 250 Ko quand on l'ouvre ; l'espace client, application
// autonome ouverte sur le téléphone du client, au plus 150 Ko jusqu'à sa page de connexion.
//
// La mesure est faite dans Chromium sur les builds de production (apps/*/dist) : on additionne la
// taille gzip de chaque fichier JavaScript réellement chargé, d'abord pour l'accueil du shell, puis pour
// l'ouverture du catalogue (microfrontend de l'usine à produits), pour celle des référentiels
// (microfrontend d'administration), pour celle de la corbeille (microfrontend des tâches), enfin pour celle de
// la recherche des clients (microfrontend de la souscription) ; l'espace client est mesuré à part, sur sa page de
// connexion.
// Prérequis : `pnpm nx run-many -t build`.
//
//   node scripts/check-bundle-budget.mjs
//   CHROMIUM_EXECUTABLE=/chemin/vers/chromium node scripts/check-bundle-budget.mjs
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { gzipSync } from 'node:zlib';
import {
  adminOrigin,
  dists,
  openBrowser,
  docaiReviewOrigin,
  originOf,
  productStudioOrigin,
  requireBuilds,
  serve,
  stop,
  subscriptionOrigin,
  tasksOrigin,
} from './browser-support.mjs';

const KB = 1024;
const BUDGETS = { shell: 150 * KB, productStudio: 250 * KB, admin: 250 * KB, tasks: 250 * KB, subscription: 250 * KB, docaiReview: 250 * KB, customerPortal: 150 * KB };

requireBuilds();
const origins = {
  productStudio: productStudioOrigin(),
  admin: adminOrigin(),
  tasks: tasksOrigin(),
  subscription: subscriptionOrigin(),
  docaiReview: docaiReviewOrigin(),
};
const shellServer = await serve(dists.shell, 0);
const shellOrigin = originOf(shellServer);
const remoteServers = [
  await serve(dists.productStudio, Number(new URL(origins.productStudio).port)),
  await serve(dists.admin, Number(new URL(origins.admin).port)),
  await serve(dists.tasks, Number(new URL(origins.tasks).port)),
  await serve(dists.subscription, Number(new URL(origins.subscription).port)),
  await serve(dists.docaiReview, Number(new URL(origins.docaiReview).port)),
];

const { browser, page } = await openBrowser();
const loaded = { shell: new Map(), productStudio: new Map(), admin: new Map(), tasks: new Map(), subscription: new Map(), docaiReview: new Map(), customerPortal: new Map() };
let phase = 'shell';
let portalServer;
try {
  page.on('response', (response) => {
    const url = new URL(response.url());
    if (!url.pathname.endsWith('.js')) {
      return;
    }
    const owner =
      url.origin === shellOrigin ? 'shell' : (Object.keys(origins).find((name) => origins[name] === url.origin) ?? null);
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

  // Les modules partagés déjà chargés par l'usine à produits ne sont pas comptés une seconde fois.
  phase = 'admin';
  await page.getByRole('link', { name: 'Administration' }).click();
  await page.getByRole('heading', { name: 'Référentiels' }).waitFor();
  await page.waitForLoadState('networkidle');

  // Sans API, la corbeille s'affiche avec son erreur de chargement : seul le poids du code compte ici.
  phase = 'tasks';
  await page.getByRole('link', { name: /^Tâches/ }).click();
  await page.getByRole('heading', { name: 'Tâches', level: 1 }).waitFor();
  await page.waitForLoadState('networkidle');

  // La recherche des clients ne charge rien avant la première recherche.
  phase = 'subscription';
  await page.getByRole('link', { name: 'Souscription' }).click();
  await page.getByRole('heading', { name: 'Clients', level: 1 }).waitFor();
  await page.waitForLoadState('networkidle');

  // Sans API, la file de revue s'affiche avec son erreur de chargement : seul le poids du code compte ici.
  phase = 'docaiReview';
  await page.getByRole('link', { name: 'Revue des pièces' }).click();
  await page.getByRole('heading', { name: 'Revue des pièces', level: 1 }).waitFor();
  await page.waitForLoadState('networkidle');

  // L'espace client ne partage rien avec le shell : servi seul, mesuré jusqu'à sa page de connexion (sans API, la
  // marque ne se charge pas et la page le dit : seul le poids du code compte ici).
  portalServer = await serve(dists.customerPortal, 0);
  origins.customerPortal = originOf(portalServer);
  phase = 'customerPortal';
  await page.goto(`${origins.customerPortal}/SKYROCKET/connexion`, { waitUntil: 'networkidle' });
  await page.locator('h1, [role="alert"]').first().waitFor();
} finally {
  await browser.close();
  await stop(shellServer);
  if (portalServer) {
    await stop(portalServer);
  }
  for (const server of remoteServers) {
    await stop(server);
  }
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
