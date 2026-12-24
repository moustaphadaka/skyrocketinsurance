// Parcours complet du circuit produit (§4.5) sur la pile locale réelle, dans Chromium : le concepteur
// (dt) crée un produit, saisit une définition puis un modèle tarifaire (variable, table de décision,
// étape de calcul, tarif minimum RC du pack juridictionnel, deux jeux de tests dont un attend la prime
// TTC) qui passent les dix contrôles, vérifie le bilan des tests, exporte les jeux de tests en Excel et
// les réimporte tels quels, ajoute une propriété (la prime ne diminue pas quand la puissance augmente),
// vérifie le simulateur et la quittance du pack, exporte la table RC en Excel et la réimporte telle
// quelle, crée le questionnaire depuis les variables (aperçu mobile, contrôle n°8) et soumet la version ; la direction
// juridique (dj) trouve la revue dans sa corbeille de tâches, l'ouvre et vise ; l'assureur porteur
// (porteur) vise ; l'administration (adm) publie. dt ne voit jamais la revue de sa propre version ;
// après la publication, plus aucune tâche de la version n'est ouverte. Le catalogue doit alors afficher
// le produit, et l'historique de la version lister chaque étape. Enfin dt crée la version suivante,
// dont la comparaison avec la version publiée ne montre aucun écart.
//
// Prérequis : PostgreSQL et Keycloak (infra/docker-compose), backend en profil dev sur le port 8080,
// builds de production (pnpm nx run-many -t build). Le script sert lui-même le shell (port 3000),
// l'usine à produits (port 3001) et la corbeille (port 3003), sauf si E2E_SHELL_URL désigne un shell
// déjà servi.
//
//   pnpm e2e:circuit
//   CHROMIUM_EXECUTABLE=/chemin/vers/chromium pnpm e2e:circuit
//
// Sortie : une ligne ✔ ou ✘ par étape ; code de sortie non nul au premier échec.
import { readFile } from 'node:fs/promises';
import { chromium } from 'playwright';
import { absent, dists, openInbox, productStudioOrigin, requireBuilds, serve, stop, tasksOrigin } from './browser-support.mjs';

const PASSWORD = process.env.E2E_PASSWORD ?? 'skyrocket';
const XLSX = 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet';
const TIMEOUT = Number(process.env.E2E_TIMEOUT ?? 20000);
const stamp = new Date().toISOString().replace(/\D/g, '').slice(0, 14);
const code = `E2E-${stamp}`;
const productName = `Auto E2E ${stamp}`;
const versionPath = `/produits/atelier/${code}/1.0`;
const reviewTitle = `Revue juridique de ${code} 1.0`;

const servers = [];
let shellUrl = process.env.E2E_SHELL_URL;
if (!shellUrl) {
  requireBuilds();
  servers.push(await serve(dists.shell, 3000));
  servers.push(await serve(dists.productStudio, Number(new URL(productStudioOrigin()).port)));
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

/** Exécute l'action proposée par le serveur (bouton du gabarit), puis attend le statut affiché. */
async function act(page, title, status, fill = async () => {}) {
  await page.getByRole('group', { name: 'Actions' }).getByRole('button', { name: title, exact: true }).click();
  const dialog = page.getByRole('dialog', { name: title });
  await fill(dialog);
  await dialog.getByRole('button', { name: 'Envoyer' }).click();
  await dialog.waitFor({ state: 'detached' });
  await page.getByText(status, { exact: true }).waitFor();
}

/** Définition : RC automobile obligatoire, incluse dans la formule TIERS (les contrôles du tarif restent à satisfaire). */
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
  await coverage.getByRole('textbox', { name: 'Catégorie fiscale' }).fill('AUTO_RC');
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
}

/** Jeu de test de la formule TIERS : puissance fiscale, prime RC attendue (égale au total), prime TTC facultative. */
async function enterTest(form, n, testCode, label, power, premium, invoiceTotal) {
  await form.getByRole('button', { name: 'Ajouter un jeu de test' }).click();
  const test = form.getByRole('group', { name: `Jeu de test ${n}`, exact: true });
  await test.getByRole('textbox', { name: 'Code', exact: true }).fill(testCode);
  await test.getByRole('textbox', { name: 'Libellé (français)' }).fill(label);
  await test.getByRole('textbox', { name: 'Puissance fiscale', exact: true }).fill(power);
  await test.getByRole('textbox', { name: 'Prime attendue — Responsabilité civile' }).fill(premium);
  await test.getByRole('textbox', { name: 'Prime totale attendue' }).fill(premium);
  if (invoiceTotal) {
    await test.getByRole('textbox', { name: 'Prime TTC attendue (facultative)' }).fill(invoiceTotal);
  }
}

/**
 * Modèle tarifaire qui passe les dix contrôles : variable puissanceFiscale, table RC_BASE
 * ([1..8[ → 100000, >= 8 → 150000), prime RC lue dans la table puis portée au tarif minimum RC du
 * pack GN, un test par ligne de la table. À 10 CV, la quittance du pack de développement donne
 * 150 000 + 5 000 (coût de police) + 15 500 (taxe sur les contrats) + 3 750 (fonds de garantie)
 * + 50 (arrondi à 100) = 174 300 FG TTC.
 */
async function enterPricing(page) {
  await page.getByRole('tab', { name: 'Tarification', exact: true }).click();
  await page.getByRole('button', { name: 'Modifier la tarification' }).click();
  const form = page.getByRole('form', { name: 'Modèle tarifaire' });
  await form.getByRole('button', { name: 'Ajouter une variable' }).click();
  const variable = form.getByRole('group', { name: 'Variable 1', exact: true });
  await variable.getByRole('textbox', { name: 'Code', exact: true }).fill('puissanceFiscale');
  await variable.getByRole('textbox', { name: 'Libellé (français)' }).fill('Puissance fiscale');
  await variable.getByRole('textbox', { name: 'Libellé (anglais)' }).fill('Fiscal horsepower');
  await variable.getByRole('combobox', { name: 'Type', exact: true }).selectOption('NUMBER');
  await variable.getByRole('textbox', { name: 'Minimum', exact: true }).fill('1');
  await variable.getByRole('textbox', { name: 'Maximum', exact: true }).fill('50');

  await form.getByRole('button', { name: 'Ajouter une table' }).click();
  const table = form.getByRole('group', { name: 'Table 1', exact: true });
  await table.getByRole('textbox', { name: 'Code', exact: true }).fill('RC_BASE');
  await table.getByRole('textbox', { name: 'Libellé (français)' }).fill('Prime RC de base');
  await table.getByRole('checkbox', { name: 'puissanceFiscale', exact: true }).check();
  await table.getByRole('button', { name: 'Ajouter une ligne' }).click();
  await table.getByRole('button', { name: 'Ajouter une ligne' }).click();
  await table.getByRole('textbox', { name: 'Ligne 1, puissanceFiscale' }).fill('[1..8[');
  await table.getByRole('textbox', { name: 'Ligne 1, Résultat' }).fill('100000');
  await table.getByRole('textbox', { name: 'Ligne 2, puissanceFiscale' }).fill('>= 8');
  await table.getByRole('textbox', { name: 'Ligne 2, Résultat' }).fill('150000');

  const rc = form.getByRole('group', { name: 'Étapes : Responsabilité civile', exact: true });
  await rc.getByRole('combobox', { name: 'Nouvelle étape' }).selectOption('TABLE');
  await rc.getByRole('button', { name: 'Ajouter l’étape' }).click();
  await rc.getByRole('group', { name: 'Étape 1 — Table', exact: true }).getByRole('combobox', { name: 'Table', exact: true }).selectOption('RC_BASE');
  await rc.getByRole('combobox', { name: 'Nouvelle étape' }).selectOption('FLOOR');
  await rc.getByRole('button', { name: 'Ajouter l’étape' }).click();
  await rc
    .getByRole('group', { name: 'Étape 2 — Minimum', exact: true })
    .getByRole('combobox', { name: 'Origine du minimum' })
    .selectOption('JURISDICTION_PACK');

  await enterTest(form, 1, 'TIERS_7CV', 'Tiers, 7 CV', '7', '100000');
  await enterTest(form, 2, 'TIERS_10CV', 'Tiers, 10 CV', '10', '150000', '174300');
  await form.getByRole('button', { name: 'Enregistrer' }).click();
  await page.getByRole('status').filter({ hasText: 'Modèle tarifaire enregistré.' }).waitFor();
  await form.getByText('Tous les contrôles sont satisfaits.').waitFor();
}

/** Montant affiché (« 93 900 FG ») en nombre entier de francs guinéens. */
function amount(text) {
  return Number(text.replace(/[^0-9-]/g, ''));
}

/**
 * Fractionnement : variable TEXT fractionnement (ANNUEL, SEMESTRIEL), option annuelle sans majoration et
 * semestrielle à 5 % ; les deux jeux de tests sont joués en annuel, leurs primes attendues ne changent pas.
 */
async function enterInstalments(page) {
  await page.getByRole('tab', { name: 'Tarification', exact: true }).click();
  await page.getByRole('button', { name: 'Modifier la tarification' }).click();
  const form = page.getByRole('form', { name: 'Modèle tarifaire' });
  await form.getByRole('button', { name: 'Ajouter une variable' }).click();
  const variable = form.getByRole('group', { name: 'Variable 2', exact: true });
  await variable.getByRole('textbox', { name: 'Code', exact: true }).fill('fractionnement');
  await variable.getByRole('textbox', { name: 'Libellé (français)' }).fill('Fractionnement');
  await variable.getByRole('textbox', { name: 'Libellé (anglais)' }).fill('Instalments');
  await variable.getByRole('combobox', { name: 'Type', exact: true }).selectOption('TEXT');
  await variable.getByRole('textbox', { name: 'Valeurs (séparées par des virgules)' }).fill('ANNUEL, SEMESTRIEL');

  const term = form.getByRole('group', { name: 'Durée et fractionnement', exact: true });
  await term.getByRole('combobox', { name: 'Variable de fractionnement' }).selectOption('fractionnement');
  await term.getByRole('button', { name: 'Ajouter une option' }).click();
  await term.getByRole('button', { name: 'Ajouter une option' }).click();
  await term.getByRole('combobox', { name: 'Valeur de l’option 1' }).selectOption('ANNUEL');
  await term.getByRole('combobox', { name: 'Valeur de l’option 2' }).selectOption('SEMESTRIEL');
  await term.getByRole('combobox', { name: 'Période de l’option 2' }).selectOption('6');
  await term.getByRole('textbox', { name: 'Majoration de l’option 2 (%)' }).fill('5');

  for (const n of [1, 2]) {
    await form
      .getByRole('group', { name: `Jeu de test ${n}`, exact: true })
      .getByRole('combobox', { name: 'Fractionnement', exact: true })
      .selectOption('ANNUEL');
  }
  await form.getByRole('button', { name: 'Enregistrer' }).click();
  await page.getByRole('status').filter({ hasText: 'Modèle tarifaire enregistré.' }).waitFor();
  await form.getByText('Tous les contrôles sont satisfaits.').waitFor();
  await page.getByRole('tabpanel', { name: 'Tarification', exact: true }).getByRole('button', { name: 'Fermer l’éditeur' }).click();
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

  await step('dt saisit le modèle tarifaire, le tarif minimum RC du pack et deux jeux de tests ; les dix contrôles passent', () =>
    enterPricing(page),
  );

  await step('l’onglet Tests montre « 2 tests sur 2 réussis »', async () => {
    await page.getByRole('tab', { name: 'Tests', exact: true }).click();
    await page.getByRole('tabpanel', { name: 'Tests', exact: true }).getByText('2 tests sur 2 réussis').waitFor();
  });

  await step('dt exporte les jeux de tests en Excel et les réimporte tels quels ; les deux tests restent au vert', async () => {
    await page.getByRole('tab', { name: 'Tarification', exact: true }).click();
    await page.getByRole('tabpanel', { name: 'Tarification', exact: true }).getByRole('button', { name: 'Fermer l’éditeur' }).click();
    await page.getByRole('tab', { name: 'Tests', exact: true }).click();
    const panel = page.getByRole('tabpanel', { name: 'Tests', exact: true });
    const excel = panel.getByRole('group', { name: 'Excel — jeux de tests', exact: true });
    const [download] = await Promise.all([
      page.waitForEvent('download'),
      excel.getByRole('button', { name: 'Exporter les jeux de tests (Excel)' }).click(),
    ]);
    const name = download.suggestedFilename();
    if (name !== `${code}-1.0-tests.xlsx`) {
      throw new Error(`nom de fichier inattendu : ${name}`);
    }
    const buffer = await readFile(await download.path());
    await excel.getByLabel('Classeur des devis de référence').setInputFiles({ name, mimeType: XLSX, buffer });
    await excel.getByRole('status').filter({ hasText: 'Import réussi : 2 jeux de tests.' }).waitFor();
    await panel.getByText('2 tests sur 2 réussis').waitFor();
  });

  await step('dt ajoute la propriété « la prime ne diminue pas quand la puissance augmente » (5 ; 10 ; 15) ; elle est respectée et les contrôles passent', async () => {
    await page.getByRole('tab', { name: 'Tarification', exact: true }).click();
    await page.getByRole('button', { name: 'Modifier la tarification' }).click();
    const form = page.getByRole('form', { name: 'Modèle tarifaire' });
    await form.getByRole('button', { name: 'Ajouter une propriété' }).click();
    const property = form.getByRole('group', { name: 'Propriété 1', exact: true });
    await property.getByRole('textbox', { name: 'Code', exact: true }).fill('PUISSANCE_CROISSANTE');
    await property
      .getByRole('textbox', { name: 'Libellé (français)' })
      .fill('La prime ne diminue pas quand la puissance augmente');
    await property.getByRole('combobox', { name: 'Jeu de test de base' }).selectOption('TIERS_7CV');
    await property.getByRole('combobox', { name: 'Variable qui augmente' }).selectOption('puissanceFiscale');
    await property.getByRole('textbox', { name: 'Valeurs (séparées par « ; »)' }).fill('5 ; 10 ; 15');
    await form.getByRole('button', { name: 'Enregistrer' }).click();
    await page.getByRole('status').filter({ hasText: 'Modèle tarifaire enregistré.' }).waitFor();
    await form.getByText('Tous les contrôles sont satisfaits.').waitFor();
    await page.getByRole('tab', { name: 'Tests', exact: true }).click();
    const properties = page.getByRole('tabpanel', { name: 'Tests', exact: true }).getByRole('region', { name: 'Propriétés' });
    await properties.getByText('1 propriété sur 1 respectée').waitFor();
  });

  await step('le simulateur calcule 150 000 FG pour une puissance de 10', async () => {
    await page.getByRole('tab', { name: 'Simulateur', exact: true }).click();
    const panel = page.getByRole('tabpanel', { name: 'Simulateur', exact: true });
    await panel.getByRole('textbox', { name: 'Puissance fiscale', exact: true }).fill('10');
    await panel.getByRole('button', { name: 'Calculer' }).click();
    const total = panel.getByRole('table', { name: 'Primes calculées' }).getByRole('row').filter({ hasText: 'Total' });
    await total.waitFor();
    const text = (await total.innerText()).replace(/[\u00a0\u202f]/g, ' ');
    if (!/150 000\s*FG/.test(text)) {
      throw new Error(`total inattendu : ${text}`);
    }
  });

  await step('la quittance du pack GN 2026.1 donne 174 300 FG TTC', async () => {
    const panel = page.getByRole('tabpanel', { name: 'Simulateur', exact: true });
    await panel.getByText(/^Pack GN 2026\.1, en vigueur depuis le /).waitFor();
    const total = panel.getByRole('table', { name: 'Quittance' }).getByRole('row').filter({ hasText: 'Total TTC' });
    await total.waitFor();
    const text = (await total.innerText()).replace(/[\u00a0\u202f]/g, ' ');
    if (!/174 300\s*FG/.test(text)) {
      throw new Error(`total TTC inattendu : ${text}`);
    }
  });

  await step('dt exporte la table RC_BASE en Excel et la réimporte telle quelle', async () => {
    await page.getByRole('tab', { name: 'Tarification', exact: true }).click();
    const panel = page.getByRole('tabpanel', { name: 'Tarification', exact: true });
    await panel.getByRole('button', { name: 'Fermer l’éditeur' }).click();
    const excel = panel.getByRole('group', { name: 'Excel — table RC_BASE', exact: true });
    const [download] = await Promise.all([
      page.waitForEvent('download'),
      excel.getByRole('button', { name: 'Exporter vers Excel' }).click(),
    ]);
    const name = download.suggestedFilename();
    if (name !== `${code}-1.0-RC_BASE.xlsx`) {
      throw new Error(`nom de fichier inattendu : ${name}`);
    }
    const buffer = await readFile(await download.path());
    await excel.getByLabel('Classeur Excel de la table RC_BASE').setInputFiles({ name, mimeType: XLSX, buffer });
    await excel.getByRole('status').filter({ hasText: 'Table RC_BASE importée : 2 lignes.' }).waitFor();
  });

  await step('dt ajoute le fractionnement annuel ou semestriel (+5 %) ; les contrôles passent toujours', () =>
    enterInstalments(page),
  );

  await step('en semestriel, le simulateur donne un échéancier de 2 échéances dont la somme est la prime TTC', async () => {
    await page.getByRole('tab', { name: 'Simulateur', exact: true }).click();
    const panel = page.getByRole('tabpanel', { name: 'Simulateur', exact: true });
    await panel.getByRole('textbox', { name: 'Puissance fiscale', exact: true }).fill('10');
    await panel.getByRole('combobox', { name: 'Fractionnement', exact: true }).selectOption('SEMESTRIEL');
    await panel.getByRole('button', { name: 'Calculer' }).click();
    const schedule = panel.getByRole('table', { name: 'Échéancier' });
    await schedule.waitFor();
    await panel.getByText('2 échéances pour une durée de 12 mois').waitFor();
    const rows = schedule.locator('tbody tr');
    const count = await rows.count();
    if (count !== 3) {
      throw new Error(`échéancier inattendu : ${count - 1} échéance(s)`);
    }
    let sum = 0;
    for (let row = 0; row < 2; row += 1) {
      sum += amount(await rows.nth(row).locator('td').last().innerText());
    }
    const ttc = amount(
      await panel.getByRole('table', { name: 'Quittance' }).getByRole('row').filter({ hasText: 'Total TTC' }).locator('td').last().innerText(),
    );
    if (sum !== ttc) {
      throw new Error(`somme des échéances ${sum} différente de la prime TTC ${ttc}`);
    }
  });

  await step('dt crée le questionnaire depuis les variables et l’enregistre ; l’aperçu mobile s’affiche et le contrôle « Questionnaire » passe', async () => {
    await page.getByRole('tab', { name: 'Questionnaire', exact: true }).click();
    const panel = page.getByRole('tabpanel', { name: 'Questionnaire', exact: true });
    await panel.getByText('Cette version n’a pas de questionnaire : la vente demande chaque variable tarifaire.').waitFor();
    await panel.getByRole('button', { name: 'Créer le questionnaire depuis les variables' }).click();
    const form = page.getByRole('form', { name: 'Questionnaire' });
    await form.getByRole('group', { name: 'Question 2', exact: true }).waitFor();
    await form.getByRole('button', { name: 'Enregistrer' }).click();
    await page.getByRole('status').filter({ hasText: 'Questionnaire enregistré.' }).waitFor();
    await form.getByRole('button', { name: 'Fermer l’éditeur' }).click();
    const preview = panel.getByRole('region', { name: 'Aperçu mobile' });
    await preview.getByLabel('Puissance fiscale').waitFor();
    await preview.getByLabel('Fractionnement').waitFor();
    const risk = (await panel.getByRole('region', { name: 'Déclaration du risque' }).textContent()) ?? '';
    if (!risk.includes('puissanceFiscale') || !risk.includes('Nombre')) {
      throw new Error(`étape RISQUE inattendue : « ${risk.slice(0, 200)} »`);
    }
    await page.getByRole('tab', { name: 'Contrôles', exact: true }).click();
    const check = page.getByRole('listitem', { name: 'Questionnaire et variables tarifaires', exact: true });
    await check.getByText('Satisfait').waitFor();
    await page.getByText('Tous les contrôles sont satisfaits.').waitFor();
  });

  await step('dt soumet la version au juridique', () => act(page, 'Soumettre au juridique', 'Soumise'));

  await step('dt ne voit pas la revue juridique de sa version dans sa corbeille', async () => {
    await absent(await openInbox(page), reviewTitle);
  });

  let legal;
  await step(`dj trouve « ${reviewTitle} » dans sa corbeille, avec son échéance ; le lien ouvre la version`, async () => {
    const session = await signIn('dj', '/taches');
    sessions.push(session);
    legal = session.page;
    const row = (await openInbox(legal)).getByRole('row').filter({ hasText: reviewTitle });
    await row.waitFor();
    const text = (await row.innerText()).replace(/\s+/g, ' ');
    if (!text.includes('Juriste') || !text.includes('À prendre') || !/\d{4}/.test(text)) {
      throw new Error(`ligne inattendue : ${text}`);
    }
    await row.getByRole('link', { name: reviewTitle }).click();
    await legal.waitForURL((url) => url.pathname === versionPath);
    await legal.getByRole('heading', { level: 1, name: productName }).waitFor();
  });

  await step('dj donne le visa juridique', () =>
    act(legal, 'Donner le visa juridique', 'Visa juridique donné', (dialog) =>
      dialog.getByRole('textbox', { name: 'Commentaire' }).fill('Conforme au Code CIMA.'),
    ),
  );

  await step('après son visa, la revue n’est plus « À traiter » chez dj et figure dans « Terminées » (Approuvée)', async () => {
    await absent(await openInbox(legal), reviewTitle);
    const row = (await openInbox(legal, 'Terminées')).getByRole('row').filter({ hasText: reviewTitle });
    await row.waitFor();
    const text = (await row.innerText()).replace(/\s+/g, ' ');
    if (!text.includes('Approuvée') || !text.includes('dj')) {
      throw new Error(`ligne inattendue : ${text}`);
    }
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

  await step('après la publication, plus aucune tâche de la version n’est ouverte (vue « Toutes » de adm)', async () => {
    await absent(await openInbox(page, 'Toutes'), `${code} 1.0`);
  });

  await step('dt crée la version suivante ; la comparaison avec la version publiée montre 2 cas inchangés', async () => {
    page = sessions[0].page;
    await page.goto(`${shellUrl}${versionPath}`);
    await page.getByRole('button', { name: 'Nouvelle version', exact: true }).click();
    await page.getByRole('dialog', { name: 'Nouvelle version' }).getByRole('button', { name: 'Créer la version' }).click();
    await page.waitForURL((url) => url.pathname.startsWith(`/produits/atelier/${code}/`) && url.pathname !== versionPath);
    await page.getByRole('tab', { name: 'Comparaison', exact: true }).click();
    const panel = page.getByRole('tabpanel', { name: 'Comparaison', exact: true });
    await panel.getByRole('combobox', { name: 'Version de référence' }).filter({ hasText: '1.0' }).waitFor();
    await panel.getByText('2 inchangés, 0 en hausse, 0 en baisse, 0 modifiés, 0 non comparables, sur 2 cas.').waitFor();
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
