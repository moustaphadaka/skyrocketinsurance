// Parcours mobile hors ligne (§8.5, ADR-0043) sur la pile locale réelle, dans Chromium et avec le vrai Keycloak, après
// e2e:subscription (Mamadou DIALLO existe) : l'agent ouvre la fiche de Mamadou et le formulaire de devis en ligne ; le
// service worker garde l'application. Il passe hors ligne : le bandeau s'affiche ; le devis saisi est « Gardé sur cet
// appareil » et la pièce d'identité photographiée s'ajoute au brouillon. IndexedDB ne contient ni le nom du client ni
// les octets du spécimen (coffre chiffré). Les serveurs du shell et de la souscription arrêtés, la page rechargée
// hors ligne s'ouvre et liste le brouillon « En attente » avec sa pièce. Au retour du réseau, le brouillon part : le
// devis montre « Saisi hors ligne le … » et la pièce d'identité « Validée » (spécimen lu par l'adaptateur du profil dev).
//
// Prérequis : ceux de e2e:subscription, qui doit avoir tourné avant sur la même pile. Le script sert lui-même le shell
// (port 3000) et la souscription (port 3004), qu'il arrête pendant la phase hors ligne puis relance.
//
//   pnpm e2e:offline
//   CHROMIUM_EXECUTABLE=/chemin/vers/chromium pnpm e2e:offline
//
// Sortie : une ligne ✔ ou ✘ par étape ; code de sortie non nul au premier échec.
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { chromium } from 'playwright';
import { dists, requireBuilds, serve, stop, subscriptionOrigin } from './browser-support.mjs';

const PASSWORD = process.env.E2E_PASSWORD ?? 'skyrocket';
const TIMEOUT = Number(process.env.E2E_TIMEOUT ?? 20000);
const CLIENT = 'Mamadou DIALLO';
const PRODUCT = 'Auto Particulier Guinée (0.1)';
const SPECIMEN = new URL('./fixtures/specimens/identite-valide.png', import.meta.url).pathname;
const SHELL_PORT = 3000;
const SHELL_URL = `http://localhost:${SHELL_PORT}`;
const SUBSCRIPTION_URL = subscriptionOrigin();
const CACHE = 'skyrocket-shell-v2';

requireBuilds();
let servers = [];
async function startServers() {
  servers = [await serve(dists.shell, SHELL_PORT), await serve(dists.subscription, Number(new URL(SUBSCRIPTION_URL).port))];
}
async function stopServers() {
  for (const server of servers) {
    await stop(server);
  }
  servers = [];
}
await startServers();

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
    const lines = String(error?.message ?? error).split('\n').filter((line) => line.trim() !== '');
    console.log(`    ${lines.slice(0, 4).join('\n    ')}`);
  }
}

async function expectText(locator, expected, what) {
  const text = ((await locator.textContent()) ?? '').replace(/\s/g, ' ');
  for (const fragment of expected) {
    if (!text.includes(fragment)) {
      throw new Error(`${what} : « ${fragment} » absent de « ${text.trim().slice(0, 200)} »`);
    }
  }
}

/** Fichiers que le service worker doit garder : ceux du manifeste du shell et du mf-manifest.json de la souscription. */
function expectedCache() {
  const shell = JSON.parse(readFileSync(join(dists.shell, 'manifest.json'), 'utf8'))
    .allFiles.filter((file) => file === '/index.html' || file.startsWith('/static/'))
    .map((file) => `${SHELL_URL}${file}`);
  const remote = JSON.parse(readFileSync(join(dists.subscription, 'mf-manifest.json'), 'utf8'));
  const base = `${SUBSCRIPTION_URL}/`;
  const names = [`${remote.metaData.remoteEntry.path ?? ''}${remote.metaData.remoteEntry.name}`];
  for (const item of [...remote.exposes, ...remote.shared]) {
    for (const kind of ['js', 'css']) {
      names.push(...item.assets[kind].sync, ...item.assets[kind].async);
    }
  }
  return [...shell, `${SUBSCRIPTION_URL}/mf-manifest.json`, ...names.map((name) => new URL(name, base).href)];
}

/** Contenu lisible de toutes les bases IndexedDB de la page : textes (clés comprises) et données binaires en base64. */
function dumpIndexedDb() {
  const asked = (request) =>
    new Promise((resolve, reject) => {
      request.onsuccess = () => resolve(request.result);
      request.onerror = () => reject(request.error);
    });
  const base64 = (bytes) => {
    let text = '';
    for (const byte of bytes) {
      text += String.fromCharCode(byte);
    }
    return btoa(text);
  };
  return (async () => {
    const texts = [];
    const binaries = [];
    let records = 0;
    const walk = async (value) => {
      if (value === null || value === undefined) {
        return;
      }
      if (typeof value === 'string') {
        texts.push(value);
      } else if (value instanceof Blob) {
        binaries.push(base64(new Uint8Array(await value.arrayBuffer())));
      } else if (value instanceof ArrayBuffer) {
        binaries.push(base64(new Uint8Array(value)));
      } else if (ArrayBuffer.isView(value)) {
        binaries.push(base64(new Uint8Array(value.buffer, value.byteOffset, value.byteLength)));
      } else if (typeof value === 'object' && !(value instanceof CryptoKey)) {
        for (const key of Object.keys(value)) {
          texts.push(key);
          await walk(value[key]);
        }
      }
    };
    for (const { name } of await indexedDB.databases()) {
      texts.push(name);
      const database = await asked(indexedDB.open(name));
      for (const storeName of database.objectStoreNames) {
        const store = database.transaction(storeName, 'readonly').objectStore(storeName);
        const [keys, values] = await Promise.all([asked(store.getAllKeys()), asked(store.getAll())]);
        records += values.length;
        await walk(keys);
        await walk(values);
      }
      database.close();
    }
    return { texts, binaries, records };
  })();
}

let context;
let page;
try {
  await step(`agent ouvre la fiche de ${CLIENT} et le formulaire de devis en ligne ; l'application est gardée sur l'appareil`, async () => {
    context = await browser.newContext({ locale: 'fr-FR' });
    context.setDefaultTimeout(TIMEOUT);
    page = await context.newPage();
    page.on('pageerror', (error) => errors.push(error.message));
    await page.goto(`${SHELL_URL}/souscription/clients`);
    await page.getByRole('button', { name: 'Se connecter' }).click();
    await page.locator('#username').fill('agent');
    await page.locator('#password').fill(PASSWORD);
    await page.locator('#kc-login').click();
    await page.getByRole('button', { name: 'Se déconnecter' }).waitFor();
    await page.getByRole('heading', { level: 1, name: 'Clients' }).waitFor();

    await page.getByLabel('Rechercher un client (nom, téléphone, pièce)').fill('622 12 34 56');
    await page.getByRole('button', { name: 'Rechercher', exact: true }).click();
    const row = page.getByRole('table', { name: 'Clients trouvés' }).getByRole('row').filter({ hasText: CLIENT });
    await row.getByRole('link', { name: CLIENT }).click();
    await page.getByRole('heading', { level: 1, name: CLIENT }).waitFor();
    await page.getByRole('link', { name: 'Nouveau devis' }).click();
    await page.getByRole('heading', { level: 1, name: 'Nouveau devis' }).waitFor();
    await page.getByLabel('Produit').selectOption({ label: PRODUCT });
    await page.getByLabel('Formule').selectOption({ label: 'Tiers' });
    await page.getByRole('group', { name: 'Votre besoin', exact: true }).waitFor();

    const expected = expectedCache();
    await page.waitForFunction(
      async ({ cacheName, urls }) => {
        if (!navigator.serviceWorker.controller) {
          return false;
        }
        const kept = new Set((await (await caches.open(cacheName)).keys()).map((request) => request.url));
        return urls.every((url) => kept.has(url));
      },
      { cacheName: CACHE, urls: expected },
      { polling: 500 },
    );
  });

  await step('hors ligne : le bandeau s’affiche ; le devis saisi est « Gardé sur cet appareil »', async () => {
    await context.setOffline(true);
    await page.getByText('Hors ligne : vos brouillons restent sur cet appareil et partiront au retour du réseau.').waitFor();
    await page.getByLabel('Usage du véhicule').selectOption('PRIVE');
    const yesNo = (question, value) =>
      page.getByRole('group', { name: question, exact: true }).getByRole('radio', { name: value ? 'Oui' : 'Non' }).check();
    await yesNo('Souhaitez-vous être couvert contre le vol ?', false);
    await page.getByLabel('Puissance fiscale').fill('7');
    await page.getByLabel('Énergie').selectOption('ESSENCE');
    await page.getByLabel('Valeur vénale').fill('5 000 000');
    await yesNo('Antivol agréé', false);
    await page.getByLabel('Zone de circulation').selectOption('CONAKRY');
    await yesNo('Le véhicule transporte-t-il des personnes contre rémunération ?', false);
    await page.getByRole('button', { name: 'Enregistrer' }).click();
    await page.getByRole('heading', { level: 1, name: 'Brouillon de devis' }).waitFor();
    await page.getByText('Gardé sur cet appareil : le devis partira au retour du réseau.').waitFor();
    await expectText(page.getByRole('region', { name: 'Saisie' }), [CLIENT, 'Auto Particulier Guinée'], 'saisie gardée');
  });

  await step('hors ligne : la pièce d’identité photographiée s’ajoute au brouillon', async () => {
    await page.getByLabel('Type de pièce').selectOption('IDENTITY');
    await page.getByLabel('Ajouter une pièce').setInputFiles(SPECIMEN);
    const pieces = page.getByRole('list', { name: 'Pièces gardées' });
    await pieces.getByText('Pièce d’identité — identite-valide.png (75 Ko)').waitFor();
  });

  await step('IndexedDB ne contient ni le nom du client ni les octets du spécimen', async () => {
    const { texts, binaries, records } = await page.evaluate(dumpIndexedDb);
    const text = texts.join('\n').toLowerCase();
    for (const secret of ['diallo', 'mamadou', 'gn1234567', '622123456', 'skyrocket-specimen']) {
      if (text.includes(secret)) {
        throw new Error(`« ${secret} » lisible dans IndexedDB`);
      }
    }
    const specimen = readFileSync(SPECIMEN);
    const stored = binaries.map((item) => Buffer.from(item, 'base64'));
    if (records === 0 || !stored.some((bytes) => bytes.length >= specimen.length)) {
      throw new Error(`pièce absente d'IndexedDB (${records} enregistrements, ${stored.length} données binaires)`);
    }
    const all = Buffer.concat(stored);
    for (const [what, needle] of [
      ['signature PNG', specimen.subarray(0, 8)],
      ['octets du spécimen', specimen.subarray(4096, 4160)],
      ['bloc du spécimen', Buffer.from('skyrocket-specimen')],
    ]) {
      if (all.includes(needle)) {
        throw new Error(`${what} lisible dans IndexedDB`);
      }
    }
  });

  await step('serveurs arrêtés, la page rechargée hors ligne s’ouvre ; le brouillon est « En attente » avec sa pièce', async () => {
    await stopServers();
    await page.goto(`${SHELL_URL}/souscription/brouillons`);
    await page.getByRole('heading', { level: 1, name: 'Brouillons hors ligne' }).waitFor();
    await page.getByRole('navigation', { name: 'Souscription' }).getByRole('link', { name: 'Brouillons (1)' }).waitFor();
    const drafts = page.getByRole('list', { name: 'Brouillons sur cet appareil' });
    const row = drafts.getByRole('listitem').filter({ hasText: CLIENT });
    await expectText(row, ['En attente', '1 pièce'], 'brouillon hors ligne');
    if (await page.getByRole('button', { name: 'Synchroniser maintenant' }).isEnabled()) {
      throw new Error('« Synchroniser maintenant » actif hors ligne');
    }
  });

  await step('au retour du réseau, le brouillon part : le devis montre « Saisi hors ligne le … » et la pièce d’identité « Validée »', async () => {
    await startServers();
    await context.setOffline(false);
    await page.getByText('Aucun brouillon sur cet appareil.').waitFor();
    const sent = page.getByRole('list', { name: 'Devis envoyés' });
    const link = sent.getByRole('listitem').filter({ hasText: CLIENT }).getByRole('link', { name: /^DEV-\d{4}-\d{6}$/ });
    const number = ((await link.textContent()) ?? '').trim();
    await link.click();
    await page.getByRole('heading', { level: 1, name: new RegExp(`^Devis ${number} R1$`) }).waitFor();
    await page.getByText('Saisi hors ligne le').waitFor();
    const identity = page
      .getByRole('region', { name: 'Pièces du dossier' })
      .getByRole('listitem')
      .filter({ has: page.locator('strong', { hasText: "Pièce d'identité" }) });
    await identity.getByText('Validée', { exact: true }).waitFor();
    await expectText(identity, ['DIALLO', 'GN1234567'], 'pièce d’identité synchronisée');
  });
} finally {
  await context?.close();
  await browser.close();
  await stopServers();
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
