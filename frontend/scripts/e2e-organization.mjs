// Parcours de l'organisation et des délégations (§3.3, §3.4) sur la pile locale réelle, dans Chromium et
// avec le vrai Keycloak : l'administrateur du locataire (adm) crée une agence et un souscripteur, propose sa
// délégation sans pouvoir l'approuver ; un second administrateur (adm2) l'approuve puis vérifie ce que
// l'API répond à « puis-je ? » : la convention borne la remise, la délégation de l'utilisateur borne la
// valeur assurée. La proposition crée une tâche « Approuver la délégation » : adm ne la voit pas, adm2 la
// trouve dans sa corbeille et son lien ouvre la délégation ; l'approbation la termine.
//
// Prérequis : pile remise à zéro (l'agence et l'utilisateur sont créés une seule fois), PostgreSQL et
// Keycloak (infra/docker-compose), backend en profil dev sur le port 8080, builds de production
// (pnpm nx run-many -t build). Le script sert lui-même le shell (port 3000), l'administration (port
// 3002) et la corbeille (port 3003), sauf si E2E_SHELL_URL désigne un shell déjà servi.
//
//   pnpm e2e:organization
//   CHROMIUM_EXECUTABLE=/chemin/vers/chromium pnpm e2e:organization
//
// Sortie : une ligne ✔ ou ✘ par étape ; code de sortie non nul au premier échec.
import { chromium } from 'playwright';
import { absent, adminOrigin, dists, openInbox, requireBuilds, serve, stop, tasksOrigin } from './browser-support.mjs';

const PASSWORD = process.env.E2E_PASSWORD ?? 'skyrocket';
const TIMEOUT = Number(process.env.E2E_TIMEOUT ?? 20000);
const AGENT = 'agent.matoto';
const PRODUCT = 'Auto Particulier Guinée';
const APPROVAL = `Approuver la délégation de ${AGENT}`;

const servers = [];
let shellUrl = process.env.E2E_SHELL_URL;
if (!shellUrl) {
  requireBuilds();
  servers.push(await serve(dists.shell, 3000));
  servers.push(await serve(dists.admin, Number(new URL(adminOrigin()).port)));
  servers.push(await serve(dists.tasks, Number(new URL(tasksOrigin()).port)));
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

function adminNav(page) {
  return page.getByRole('navigation', { name: 'Administration' });
}

/** Choisit l'utilisateur agent.matoto comme titulaire sur la page des délégations. */
async function chooseAgent(page) {
  await page.getByRole('heading', { level: 1, name: 'Délégations' }).waitFor();
  await page.getByRole('combobox', { name: 'Type de titulaire' }).selectOption('USER');
  const holder = page.getByRole('combobox', { name: 'Titulaire', exact: true });
  await holder.locator(`option[value="${AGENT}"]`).waitFor({ state: 'attached' });
  await holder.selectOption(AGENT);
  await page.getByRole('table', { name: 'Historique' }).waitFor();
}

/** Pose une question « puis-je ? » pour agent.matoto et rend la région de la décision. */
async function check(page, action, value) {
  const form = page.getByRole('form', { name: 'Vérifier une délégation' });
  await form.getByRole('combobox', { name: 'Utilisateur' }).selectOption(AGENT);
  await form.getByRole('combobox', { name: 'Action' }).selectOption(action);
  await form.getByRole('combobox', { name: 'Produit' }).selectOption('AUTO-PART-GN');
  await form.getByRole('textbox', { name: 'Valeur' }).fill(value);
  const response = page.waitForResponse((candidate) => candidate.url().includes('/api/v1/permissions/check'));
  await form.getByRole('button', { name: 'Vérifier' }).click();
  await response;
  const decision = page.getByRole('region', { name: 'Décision' });
  await decision.waitFor();
  return decision;
}

async function expectText(locator, expected, what) {
  const text = (await locator.textContent()) ?? '';
  for (const fragment of expected) {
    if (!text.replace(/\s/g, ' ').includes(fragment)) {
      throw new Error(`${what} : « ${fragment} » absent de « ${text.trim().slice(0, 200)} »`);
    }
  }
}

const sessions = [];
let page;
try {
  await step('adm ouvre Administration et arrive sur l’organisation : 7 organisations pour SkyRocket Guinée', async () => {
    const session = await signIn('adm', '/');
    sessions.push(session);
    page = session.page;
    await page.getByRole('navigation', { name: 'Modules' }).getByRole('link', { name: 'Administration' }).click();
    await page.waitForURL((url) => url.pathname === '/administration/organisation');
    const tree = page.getByRole('region', { name: 'SkyRocket Guinée' }).getByRole('tree');
    await tree.getByRole('treeitem').first().waitFor();
    const count = await tree.getByRole('treeitem').count();
    if (count !== 7) {
      throw new Error(`${count} organisations au lieu de 7`);
    }
  });

  await step('adm crée l’agence AG-MATOTO sous le siège', async () => {
    await page.getByRole('button', { name: 'Nouvelle organisation' }).click();
    const form = page.getByRole('form', { name: 'Nouvelle organisation' });
    await form.getByRole('textbox', { name: 'Code' }).fill('AG-MATOTO');
    await form.getByRole('textbox', { name: 'Nom', exact: true }).fill('Agence de Matoto');
    await form.getByRole('combobox', { name: 'Type', exact: true }).selectOption('AGENCY');
    await form.getByRole('combobox', { name: 'Entité légale' }).selectOption('SKYROCKET-GN');
    await form.getByRole('combobox', { name: 'Parent' }).selectOption('SIEGE');
    await form.getByRole('button', { name: 'Créer' }).click();
    const item = page.getByRole('treeitem').filter({ hasText: 'Agence de Matoto' });
    await item.waitFor();
    if ((await item.getAttribute('aria-level')) !== '2') {
      throw new Error(`AG-MATOTO au niveau ${await item.getAttribute('aria-level')}`);
    }
  });

  await step('adm crée agent.matoto (AG-MATOTO, souscripteur) : mot de passe temporaire montré une fois', async () => {
    await adminNav(page).getByRole('link', { name: 'Utilisateurs' }).click();
    await page.getByRole('heading', { level: 1, name: 'Utilisateurs' }).waitFor();
    await page.getByRole('button', { name: 'Nouvel utilisateur' }).click();
    const form = page.getByRole('form', { name: 'Nouvel utilisateur' });
    await form.getByRole('textbox', { name: 'Identifiant' }).fill(AGENT);
    await form.getByRole('textbox', { name: 'Prénom' }).fill('Mariama');
    await form.getByRole('textbox', { name: 'Nom', exact: true }).fill('Camara');
    await form.getByRole('textbox', { name: 'Courriel' }).fill('agent.matoto@skyrocket.example');
    await form.getByRole('combobox', { name: 'Organisation' }).selectOption('AG-MATOTO');
    await form.getByRole('checkbox', { name: 'Souscripteur' }).check();
    await form.getByRole('button', { name: 'Créer' }).click();
    const panel = page.getByRole('region', { name: `Mot de passe temporaire de ${AGENT}` });
    const password = ((await panel.locator('code').textContent()) ?? '').trim();
    if (password.length !== 16) {
      throw new Error(`mot de passe temporaire de ${password.length} caractères`);
    }
    await panel.getByRole('button', { name: 'J’ai transmis le mot de passe' }).click();
    await panel.waitFor({ state: 'detached' });
    if ((await page.getByText(password).count()) !== 0) {
      throw new Error('mot de passe encore affiché');
    }
    const row = page.getByRole('row').filter({ hasText: AGENT });
    await expectText(row, ['Agence de Matoto', 'Souscripteur', 'Actif'], 'ligne de agent.matoto');
  });

  await step('adm propose sa délégation (400 000 000, remise 20 %, renvoi 1, émission) sans pouvoir l’approuver', async () => {
    await adminNav(page).getByRole('link', { name: 'Délégations' }).click();
    await chooseAgent(page);
    await page.getByRole('button', { name: 'Proposer une délégation' }).click();
    const form = page.getByRole('form', { name: `Proposer une délégation à ${AGENT}` });
    await form.getByRole('checkbox', { name: PRODUCT }).check();
    await form.getByRole('textbox', { name: 'Capital assuré maximal' }).fill('400000000');
    await form.getByRole('textbox', { name: 'Remise maximale' }).fill('20');
    await form.getByRole('combobox', { name: 'Niveau de renvoi' }).selectOption('1');
    await form.getByRole('checkbox', { name: 'Émettre' }).check();
    await form.getByRole('button', { name: 'Proposer', exact: true }).click();
    await page.getByRole('status').filter({ hasText: 'Proposition enregistrée' }).waitFor();
    const pending = page.getByRole('table', { name: 'Historique' }).getByRole('row').filter({ hasText: 'En attente' });
    await pending.getByText('En attente d’un second administrateur').waitFor();
    if ((await pending.getByRole('button', { name: /^Approuver la délégation/ }).count()) !== 0) {
      throw new Error('Approuver proposé à l’auteur de la proposition');
    }
    // ADR-0049 : seul le recours, avec motif et code personnel, lui est proposé.
    await pending.getByRole('button', { name: /^Approuver au nom d’un autre administrateur la délégation/ }).waitFor();
  });

  await step(`adm ne voit pas « ${APPROVAL} » dans sa corbeille : il l’a proposée`, async () => {
    await absent(await openInbox(page), APPROVAL);
  });

  await step(`adm2 trouve « ${APPROVAL} » dans sa corbeille ; le lien ouvre ses délégations`, async () => {
    const session = await signIn('adm2', '/taches');
    sessions.push(session);
    page = session.page;
    const row = (await openInbox(page)).getByRole('row').filter({ hasText: APPROVAL });
    await row.waitFor();
    await row.getByRole('link', { name: APPROVAL }).click();
    await page.waitForURL((url) => url.pathname === '/administration/delegations' && url.searchParams.get('holder') === AGENT);
    await page.getByRole('table', { name: 'Historique' }).waitFor();
  });

  await step('adm2 approuve la délégation, qui entre en vigueur', async () => {
    await chooseAgent(page);
    const pending = page.getByRole('table', { name: 'Historique' }).getByRole('row').filter({ hasText: 'En attente' });
    await pending.getByRole('button', { name: /^Approuver la délégation du/ }).click();
    await page.getByRole('status').filter({ hasText: 'Délégation approuvée.' }).waitFor();
    const effective = page.getByRole('region', { name: 'Délégation en vigueur' });
    await effective.getByText(PRODUCT).waitFor();
    await expectText(effective, ['400 000 000', '20 %'], 'délégation en vigueur');
  });

  await step('adm2 vérifie une remise de 18 % : refusée, la convention la borne à 15 %', async () => {
    const decision = await check(page, 'GRANT_DISCOUNT', '18');
    await expectText(decision, ['Refusé', 'CONV-PORTEUR-GN', '15 %', 'Convention de délégation'], 'décision');
  });

  await step('adm2 vérifie l’émission de 350 000 000 : autorisée, limite 400 000 000 de sa délégation', async () => {
    const decision = await check(page, 'ISSUE', '350000000');
    await expectText(decision, ['Autorisé', '400 000 000', 'Délégation de l’utilisateur'], 'décision');
  });

  await step(`l’approbation a terminé la tâche : « ${APPROVAL} » n’est plus à traiter chez adm2`, async () => {
    await absent(await openInbox(page), APPROVAL);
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
