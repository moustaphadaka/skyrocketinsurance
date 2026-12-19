// Parcours complet du circuit produit (§4.5) sur la pile locale réelle, dans Chromium : le concepteur
// (dt) crée un produit, saisit une définition qui passe tous les contrôles et la soumet ; la direction
// juridique (dj) vise ; l'assureur porteur (porteur) vise ; l'administration (adm) publie. Le catalogue
// doit alors afficher le produit, et l'historique de la version lister chaque étape.
//
// Prérequis : PostgreSQL et Keycloak (infra/docker-compose), backend en profil dev sur le port 8080,
// builds de production (pnpm nx run-many -t build). Le script sert lui-même le shell (port 3000) et
// l'usine à produits (port 3001), sauf si E2E_SHELL_URL désigne un shell déjà servi.
//
//   pnpm e2e:circuit
//   CHROMIUM_EXECUTABLE=/chemin/vers/chromium pnpm e2e:circuit
//
// Sortie : une ligne ✔ ou ✘ par étape ; code de sortie non nul au premier échec.
import { chromium } from 'playwright';
import { dists, productStudioOrigin, requireBuilds, serve, stop } from './browser-support.mjs';

const PASSWORD = process.env.E2E_PASSWORD ?? 'skyrocket';
const TIMEOUT = Number(process.env.E2E_TIMEOUT ?? 20000);
const stamp = new Date().toISOString().replace(/\D/g, '').slice(0, 14);
const code = `E2E-${stamp}`;
const productName = `Auto E2E ${stamp}`;
const versionPath = `/produits/atelier/${code}/1.0`;

const servers = [];
let shellUrl = process.env.E2E_SHELL_URL;
if (!shellUrl) {
  requireBuilds();
  servers.push(await serve(dists.shell, 3000));
  servers.push(await serve(dists.productStudio, Number(new URL(productStudioOrigin()).port)));
  shellUrl = 'http://localhost:3000';
}

const browser = await chromium.launch(process.env.CHROMIUM_EXECUTABLE ? { executablePath: process.env.CHROMIUM_EXECUTABLE } : {});
const errors = [];
let failed = false;

/** Exécute une étape et affiche son résultat ; après un échec, les étapes suivantes sont sautées. */
async function step(label, action) {
  if (failed) {
    console.log(`- ${label} (non exécutée)`);
    return;
  }
  try {
    await action();
    console.log(`✔ ${label}`);
  } catch (error) {
    failed = true;
    console.log(`✘ ${label}`);
    console.log(`    ${String(error?.message ?? error).split('\n')[0]}`);
  }
}

/** Nouvelle session (contexte vierge) : connexion par la page de Keycloak, retour sur `path`. */
async function signIn(username, path) {
  const context = await browser.newContext({ locale: 'fr-FR' });
  context.setDefaultTimeout(TIMEOUT);
  const page = await context.newPage();
  page.on('pageerror', (error) => errors.push(`${username} : ${error.message}`));
  await page.goto(`${shellUrl}${path}`);
  await page.getByRole('button', { name: 'Se connecter' }).click();
  await page.locator('#username').fill(username);
  await page.locator('#password').fill(PASSWORD);
  await page.locator('#kc-login').click();
  await page.getByRole('button', { name: 'Se déconnecter' }).waitFor();
  await page.waitForURL((url) => url.pathname === path);
  return { context, page };
}

/** Exécute l'action proposée par le serveur (bouton du gabarit), puis attend le statut affiché. */
async function act(page, title, status, fill = async () => {}) {
  await page.getByRole('group', { name: 'Actions' }).getByRole('button', { name: title, exact: true }).click();
  const dialog = page.getByRole('dialog', { name: title });
  await fill(dialog);
  await dialog.getByRole('button', { name: 'Envoyer' }).click();
  await dialog.waitFor({ state: 'detached' });
  await page.getByText(status, { exact: true }).waitFor();
}

/** Définition qui passe tous les contrôles : RC automobile obligatoire, incluse dans la formule TIERS. */
async function enterDefinition(page) {
  await page.getByRole('button', { name: 'Modifier la définition' }).click();
  const form = page.getByRole('form', { name: 'Définition du produit' });
  await form.getByRole('button', { name: 'Ajouter une garantie' }).click();
  const coverage = form.getByRole('group', { name: 'Garantie 1' });
  await coverage.getByRole('textbox', { name: 'Code', exact: true }).fill('RC');
  await coverage.getByRole('textbox', { name: 'Libellé (français)' }).fill('Responsabilité civile');
  await coverage.getByRole('textbox', { name: 'Libellé (anglais)' }).fill('Third-party liability');
  await coverage.getByRole('combobox', { name: 'Nature' }).selectOption('LIABILITY');
  await coverage.getByRole('checkbox', { name: 'Obligatoire par la loi' }).check();
  await coverage.getByRole('textbox', { name: 'Catégorie fiscale' }).fill('TSCA_RC');
  await coverage.getByRole('textbox', { name: 'Code réglementaire' }).fill('CIMA-RC');
  await coverage.getByRole('button', { name: 'Ajouter un plafond' }).click();
  await coverage.getByRole('combobox', { name: 'Type de plafond 1' }).selectOption('FIXED');
  await coverage.getByRole('textbox', { name: 'Montant du plafond 1' }).fill('500000000');
  await form.getByRole('button', { name: 'Ajouter une formule' }).click();
  const plan = form.getByRole('group', { name: 'Formule 1' });
  await plan.getByRole('textbox', { name: 'Code', exact: true }).fill('TIERS');
  await plan.getByRole('textbox', { name: 'Nom (français)' }).fill('Tiers');
  await plan.getByRole('textbox', { name: 'Nom (anglais)' }).fill('Third party');
  await form.getByRole('combobox', { name: 'Tiers · Responsabilité civile' }).selectOption('INCLUDED');
  await form.getByRole('button', { name: 'Enregistrer' }).click();
  await page.getByRole('status').filter({ hasText: 'Définition enregistrée.' }).waitFor();
  await form.getByText('Tous les contrôles sont satisfaits.').waitFor();
}

const sessions = [];
try {
  let page;

  await step(`dt crée le produit ${code}`, async () => {
    const session = await signIn('dt', '/produits/atelier/nouveau');
    sessions.push(session);
    page = session.page;
    await page.getByRole('textbox', { name: 'Code du produit' }).fill(code);
    await page.getByRole('combobox', { name: 'Branche' }).selectOption('AUTOMOBILE');
    await page.getByRole('combobox', { name: 'Pays' }).selectOption('GN');
    await page.getByRole('textbox', { name: 'Nom (français)' }).fill(productName);
    await page.getByRole('textbox', { name: 'Nom (anglais)' }).fill(`E2E car ${stamp}`);
    await page.getByRole('button', { name: 'Créer le produit' }).click();
    await page.waitForURL((url) => url.pathname === versionPath);
    await page.getByRole('heading', { level: 1, name: productName }).waitFor();
  });

  await step('dt saisit une définition complète et l’enregistre', () => enterDefinition(page));

  await step('dt soumet la version au juridique', () => act(page, 'Soumettre au juridique', 'Soumise'));

  await step('dj donne le visa juridique', async () => {
    const session = await signIn('dj', versionPath);
    sessions.push(session);
    await act(session.page, 'Donner le visa juridique', 'Visa juridique donné', (dialog) =>
      dialog.getByRole('textbox', { name: 'Commentaire' }).fill('Conforme au Code CIMA.'),
    );
  });

  await step('porteur donne le visa du porteur', async () => {
    const session = await signIn('porteur', versionPath);
    sessions.push(session);
    await act(session.page, 'Donner le visa du porteur', 'Visa du porteur donné');
  });

  await step('adm publie la version', async () => {
    const session = await signIn('adm', versionPath);
    sessions.push(session);
    page = session.page;
    const today = new Date().toISOString().slice(0, 10);
    await act(page, 'Publier', 'Publiée', (dialog) =>
      dialog.getByLabel('Début de commercialisation').fill(today),
    );
  });

  await step('le catalogue affiche le produit publié', async () => {
    await page.getByRole('navigation', { name: 'Usine à produits' }).getByRole('link', { name: 'Catalogue' }).click();
    const row = page.getByRole('row').filter({ hasText: productName });
    const more = page.getByRole('button', { name: 'Afficher plus' });
    await page.getByRole('heading', { level: 1, name: 'Catalogue publié' }).waitFor();
    await page.getByRole('table').waitFor();
    for (let attempt = 0; attempt < 20 && (await row.count()) === 0 && (await more.isVisible()); attempt += 1) {
      await more.click();
      await page.waitForTimeout(500);
    }
    await row.waitFor();
    const text = await row.innerText();
    if (!text.includes(code) || !text.includes('Publiée')) {
      throw new Error(`ligne inattendue : ${text.replace(/\s+/g, ' ')}`);
    }
  });

  await step('l’historique de la version liste chaque étape, dans l’ordre', async () => {
    await page.goto(`${shellUrl}${versionPath}`);
    await page.getByRole('tab', { name: 'Historique' }).click();
    const panel = page.getByRole('tabpanel', { name: 'Historique' });
    await panel.getByRole('table').waitFor();
    const actions = await panel.locator('tbody tr td:nth-child(2)').allInnerTexts();
    const expected = [
      'Produit créé',
      'Définition modifiée',
      'Soumise aux visas',
      'Visa juridique donné',
      'Visa du porteur donné',
      'Publiée',
    ];
    let position = 0;
    for (const action of actions) {
      if (action === expected[position]) {
        position += 1;
      }
    }
    if (position !== expected.length) {
      throw new Error(`étapes lues : ${actions.join(' → ')}`);
    }
  });
} finally {
  for (const session of sessions) {
    await session.context.close();
  }
  await browser.close();
  for (const server of servers) {
    await stop(server);
  }
}

if (!failed) {
  const clean = errors.length === 0;
  failed = !clean;
  console.log(`${clean ? '✔' : '✘'} aucune erreur JavaScript non capturée`);
  for (const error of errors) {
    console.log(`    ${error}`);
  }
}
process.exit(failed ? 1 : 0);
