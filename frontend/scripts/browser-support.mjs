// Outils communs aux vérifications navigateur sur les builds de production (apps/*/dist).
import { existsSync, readFileSync, statSync } from 'node:fs';
import { createServer } from 'node:http';
import { extname, join, normalize, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';

const root = resolve(fileURLToPath(import.meta.url), '../..');

export const dists = {
  shell: join(root, 'apps/shell/dist'),
  productStudio: join(root, 'apps/mfe-product-studio/dist'),
  admin: join(root, 'apps/mfe-admin/dist'),
  tasks: join(root, 'apps/mfe-tasks/dist'),
  subscription: join(root, 'apps/mfe-subscription/dist'),
  docaiReview: join(root, 'apps/mfe-docai-review/dist'),
  customerPortal: join(root, 'apps/mfe-customer-portal/dist'),
};

/** Arrête le script si un build manque. */
export function requireBuilds() {
  for (const [name, dist] of Object.entries(dists)) {
    if (!existsSync(join(dist, 'index.html'))) {
      console.error(`Build absent pour ${name} (${dist}) : lancer d'abord pnpm nx run-many -t build.`);
      process.exit(2);
    }
  }
}

/** Origine d'un distant inscrite dans le manifeste Module Federation du shell. */
function remoteOrigin(container) {
  const manifest = JSON.parse(readFileSync(join(dists.shell, 'mf-manifest.json'), 'utf8'));
  const entry = manifest.remotes.find((remote) => remote.federationContainerName === container)?.entry;
  if (!entry) {
    console.error(`Distant ${container} absent du manifeste du shell.`);
    process.exit(2);
  }
  return new URL(entry).origin;
}

/** Origine du distant mfe_product_studio (usine à produits). */
export function productStudioOrigin() {
  return remoteOrigin('mfe_product_studio');
}

/** Origine du distant mfe_admin (administration). */
export function adminOrigin() {
  return remoteOrigin('mfe_admin');
}

/** Origine du distant mfe_tasks (corbeille de tâches). */
export function tasksOrigin() {
  return remoteOrigin('mfe_tasks');
}

/** Origine du distant mfe_subscription (souscription). */
export function subscriptionOrigin() {
  return remoteOrigin('mfe_subscription');
}

/** Origine du distant mfe_docai_review (console de revue des pièces). */
export function docaiReviewOrigin() {
  return remoteOrigin('mfe_docai_review');
}

const TYPES = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css', '.json': 'application/json' };

/** Serveur statique minimal : fichiers du build, repli sur index.html (routes de l'application). */
export function serve(dist, port) {
  const server = createServer((request, response) => {
    const path = normalize(decodeURIComponent(new URL(request.url, 'http://x').pathname)).replace(/^(\.\.[/\\])+/, '');
    let file = join(dist, path);
    if (!file.startsWith(dist) || !existsSync(file) || statSync(file).isDirectory()) {
      file = join(dist, 'index.html');
    }
    response.writeHead(200, { 'Content-Type': TYPES[extname(file)] ?? 'application/octet-stream', 'Access-Control-Allow-Origin': '*' });
    response.end(readFileSync(file));
  });
  return new Promise((done, fail) => {
    server.once('error', fail);
    server.listen(port, '127.0.0.1', () => done(server));
  });
}

/** Origine (http://localhost:port) d'un serveur démarré par serve(). */
export function originOf(server) {
  return `http://localhost:${server.address().port}`;
}

/** Ferme un serveur et ses connexions ouvertes (keep-alive du navigateur). */
export function stop(server) {
  server.closeAllConnections();
  return new Promise((done) => server.close(() => done()));
}

/**
 * Session factice d'un concepteur de produits, souscripteur, qui administre aussi la plateforme (exécutée dans
 * la page) : le shell ouvre alors la corbeille, la souscription, l'usine à produits et l'administration.
 */
function fakeSession() {
  const encode = (value) => btoa(JSON.stringify(value)).replace(/=+$/, '').replace(/\+/g, '-').replace(/\//g, '_');
  const now = Math.floor(Date.now() / 1000);
  const user = {
    access_token: `${encode({ alg: 'none' })}.${encode({ realm_access: { roles: ['PRODUCT_DESIGNER', 'PLATFORM_ADMIN', 'UNDERWRITER'] } })}.x`,
    token_type: 'Bearer',
    profile: { sub: 'verification', preferred_username: 'verification' },
    expires_at: now + 3600,
  };
  sessionStorage.setItem('oidc.user:http://localhost:8180/realms/skyrocket:skyrocket-backoffice', JSON.stringify(user));
}

/** Chromium avec une page connectée (session factice), sans API ni Keycloak. */
export async function openBrowser() {
  const browser = await chromium.launch(process.env.CHROMIUM_EXECUTABLE ? { executablePath: process.env.CHROMIUM_EXECUTABLE } : {});
  const page = await browser.newPage();
  await page.addInitScript(fakeSession);
  await page.route(/localhost:(8080|8180)\//, (route) => route.abort());
  return { browser, page };
}

// Corbeille de tâches, commune aux parcours de bout en bout (pile réelle).

/**
 * Ouvre la corbeille par l'entrée « Tâches » du shell, sur l'onglet voulu, et attend la liste complète
 * (toutes les pages). Rend le panneau de l'onglet.
 */
export async function openInbox(page, tab = 'À traiter') {
  await page.getByRole('navigation', { name: 'Modules' }).getByRole('link', { name: /^Tâches/ }).click();
  await page.getByRole('heading', { level: 1, name: 'Tâches' }).waitFor();
  await page.getByRole('tab', { name: tab }).click();
  await page.getByRole('tab', { name: tab, selected: true }).waitFor();
  const panel = page.getByRole('tabpanel');
  await panel.getByRole('status').filter({ hasText: 'Chargement…' }).waitFor({ state: 'hidden' });
  await panel.getByRole('table').or(panel.getByText(/^Aucune tâche/)).waitFor();
  const more = panel.getByRole('button', { name: 'Afficher plus' });
  for (let attempt = 0; attempt < 20 && (await more.isVisible()); attempt += 1) {
    await more.click();
    await page.waitForTimeout(300);
  }
  return panel;
}

/** Échoue si une ligne de la corbeille contient ce texte. */
export async function absent(panel, text) {
  const count = await panel.getByRole('row').filter({ hasText: text }).count();
  if (count > 0) {
    throw new Error(`${count} ligne(s) « ${text} » encore présente(s)`);
  }
}
