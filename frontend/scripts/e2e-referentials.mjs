// Parcours des référentiels communs (§11.5) sur la pile locale réelle, dans Chromium : l'administrateur de
// la plateforme (plateforme) ouvre Administration → Référentiels, consulte le découpage administratif de
// la Guinée, descend dans Conakry (5 communes), exporte la liste en Excel et la réimporte telle quelle ;
// l'administrateur du tenant (adm) consulte et exporte la même liste, sans pouvoir l'importer.
//
// Prérequis : PostgreSQL et Keycloak (infra/docker-compose), backend en profil dev sur le port 8080,
// builds de production (pnpm nx run-many -t build). Le script sert lui-même le shell (port 3000) et
// l'administration (port 3002), sauf si E2E_SHELL_URL désigne un shell déjà servi.
//
//   pnpm e2e:referentials
//   CHROMIUM_EXECUTABLE=/chemin/vers/chromium pnpm e2e:referentials
//
// Sortie : une ligne ✔ ou ✘ par étape ; code de sortie non nul au premier échec.
import { readFile } from 'node:fs/promises';
import { chromium } from 'playwright';
import { adminOrigin, dists, requireBuilds, serve, stop } from './browser-support.mjs';

const PASSWORD = process.env.E2E_PASSWORD ?? 'skyrocket';
const XLSX = 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet';
const TIMEOUT = Number(process.env.E2E_TIMEOUT ?? 20000);
const LIST_PATH = '/administration/referentiels';

const servers = [];
let shellUrl = process.env.E2E_SHELL_URL;
if (!shellUrl) {
  requireBuilds();
  servers.push(await serve(dists.shell, 3000));
  servers.push(await serve(dists.admin, Number(new URL(adminOrigin()).port)));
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
  const context = await browser.newContext({ locale: 'fr-FR', acceptDownloads: true });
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

/** Ouvre le découpage administratif depuis la liste des référentiels et choisit la Guinée. */
async function openGuineaDivisions(page) {
  await page.getByRole('heading', { name: 'Référentiels' }).waitFor();
  await page.getByRole('link', { name: 'Découpage administratif' }).click();
  await page.getByRole('heading', { name: 'Découpage administratif' }).waitFor();
  await page.getByRole('combobox', { name: 'Juridiction' }).selectOption({ label: 'GN — Guinée' });
  await page.getByRole('note').filter({ hasText: '46 éléments' }).waitFor();
}

const sessions = [];
let page;
try {
  await step('plateforme ouvre Administration → Référentiels depuis le shell', async () => {
    const session = await signIn('plateforme', '/');
    sessions.push(session);
    page = session.page;
    await page.getByRole('navigation', { name: 'Modules' }).getByRole('link', { name: 'Administration' }).click();
    await page.waitForURL((url) => url.pathname === LIST_PATH);
  });

  await step('plateforme consulte le découpage administratif de la Guinée (46 éléments, à valider)', async () => {
    await openGuineaDivisions(page);
    await page.getByRole('note').filter({ hasText: 'À valider' }).waitFor();
    const table = page.getByRole('table', { name: 'Éléments' });
    await table.getByRole('cell', { name: 'Conakry', exact: true }).waitFor();
  });

  await step('plateforme descend dans Conakry : 5 communes', async () => {
    await page.getByRole('button', { name: 'Voir les éléments rattachés à Conakry' }).click();
    const trail = page.getByRole('navigation', { name: 'Fil d’Ariane' });
    await trail.getByText('Conakry', { exact: true }).waitFor();
    const table = page.getByRole('table', { name: 'Éléments' });
    await table.getByRole('cell', { name: 'Kaloum', exact: true }).waitFor();
    const rows = await table.locator('tbody tr').count();
    if (rows !== 5) {
      throw new Error(`${rows} communes affichées au lieu de 5`);
    }
  });

  await step('plateforme exporte la liste en Excel et la réimporte telle quelle', async () => {
    const excel = page.getByRole('group', { name: 'Classeur Excel', exact: true });
    const [download] = await Promise.all([
      page.waitForEvent('download'),
      excel.getByRole('button', { name: 'Exporter (Excel)' }).click(),
    ]);
    const name = download.suggestedFilename();
    if (name !== 'ADMIN_DIVISION-GN.xlsx') {
      throw new Error(`fichier exporté « ${name} »`);
    }
    const buffer = await readFile(await download.path());
    await excel.getByLabel('Classeur à importer').setInputFiles({ name, mimeType: XLSX, buffer });
    await excel.getByRole('status').filter({ hasText: 'Import réussi : 46 éléments' }).waitFor();
  });

  await step('adm consulte et exporte la liste, sans pouvoir l’importer', async () => {
    const session = await signIn('adm', LIST_PATH);
    sessions.push(session);
    await openGuineaDivisions(session.page);
    const excel = session.page.getByRole('group', { name: 'Classeur Excel', exact: true });
    const [download] = await Promise.all([
      session.page.waitForEvent('download'),
      excel.getByRole('button', { name: 'Exporter (Excel)' }).click(),
    ]);
    if (download.suggestedFilename() !== 'ADMIN_DIVISION-GN.xlsx') {
      throw new Error(`fichier exporté « ${download.suggestedFilename()} »`);
    }
    if ((await excel.getByLabel('Classeur à importer').count()) !== 0) {
      throw new Error('import proposé à l’administrateur du tenant');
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
