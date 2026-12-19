// Panne d'un microfrontend (§8.5) : quand le distant de l'usine à produits est injoignable, le shell
// affiche « Module indisponible » et garde sa navigation ; une fois le distant revenu, « Réessayer »
// doit monter le module sans recharger la page.
//
// Vérifié dans Chromium sur les builds de production. Prérequis : `pnpm nx run-many -t build`.
//
//   node scripts/check-remote-recovery.mjs
//   CHROMIUM_EXECUTABLE=/chemin/vers/chromium node scripts/check-remote-recovery.mjs
import { dists, openBrowser, originOf, productStudioOrigin, requireBuilds, serve, stop } from './browser-support.mjs';

requireBuilds();
const remotePort = Number(new URL(productStudioOrigin()).port);
const shellServer = await serve(dists.shell, 0);
let remoteServer;
const { browser, page } = await openBrowser();
const errors = [];
page.on('pageerror', (error) => errors.push(error.message));

let failed = false;
function check(label, ok) {
  failed ||= !ok;
  console.log(`${ok ? '✔' : '✘'} ${label}`);
}

try {
  await page.goto(`${originOf(shellServer)}/produits/catalogue`);
  const alert = page.getByRole('alert');
  await alert.waitFor();
  check('distant arrêté : « Module indisponible » affiché', (await alert.innerText()).includes('Module indisponible'));
  check('distant arrêté : navigation du shell utilisable', await page.getByRole('link', { name: 'Usine à produits' }).isVisible());

  remoteServer = await serve(dists.productStudio, remotePort);
  await page.getByRole('button', { name: 'Réessayer' }).click();
  const heading = page.getByRole('heading', { name: 'Catalogue publié' });
  const mounted = await heading.waitFor({ timeout: 15000 }).then(
    () => true,
    () => false,
  );
  check('distant revenu : « Réessayer » monte le catalogue', mounted);
  if (!mounted) {
    console.log(`    contenu affiché : ${(await page.locator('main').innerText()).replace(/\s+/g, ' ').slice(0, 200)}`);
  }
} finally {
  await browser.close();
  await stop(shellServer);
  if (remoteServer) {
    await stop(remoteServer);
  }
}
check('aucune erreur JavaScript non capturée', errors.length === 0);
for (const error of errors) {
  console.log(`    ${error}`);
}
process.exit(failed ? 1 : 0);
