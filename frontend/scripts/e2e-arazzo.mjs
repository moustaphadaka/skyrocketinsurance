// Parcours de bout en bout des workflows Arazzo (§9.9, ADR-0044) : les documents servis par le cœur
// (GET /arazzo) sont exécutés tels quels par l'exécuteur de tools/arazzo, contre les APIs du cœur, avec le jeton de
// l'utilisateur qui fait chaque workflow (connexion par mot de passe du client skyrocket-dev-cli).
//
// L'agent prépare et tarife un devis Auto pour Mamadou DIALLO (Tiers, plaque RC-7310-GN, 7 CV), compare les
// formules, l'émet, fait accepter le client par le code reçu par SMS (boîte de développement) ; les trois pièces
// valides sont déposées par l'API, hors workflow ; l'agent déclare le virement de la prime, un administrateur le
// valide, l'agent émet le contrat dès les pièces validées : l'attestation est valide, à la plaque du devis. Le
// courtier prépare, fait accepter puis transmet son devis ; l'agent le prend en charge. Enfin, un workflow rejoué
// sur un devis déjà accepté s'arrête à l'étape fautive avec le statut HTTP et le détail RFC 9457 du cœur.
//
// Prérequis : la pile locale (cœur en profil dev, Keycloak), et `pnpm e2e:subscription` déjà passé (le client
// Mamadou DIALLO existe). L'outillage de tools/arazzo doit être installé (`npm ci` dans tools/arazzo).
// Variables : E2E_API_URL (défaut http://localhost:8080), E2E_PASSWORD, E2E_TIMEOUT (ms).

import { readFileSync } from 'node:fs';
import { randomUUID } from 'node:crypto';

import { WorkflowError, checkDocument, parseDocument, runWorkflow } from '../../tools/arazzo/src/index.mjs';

const API_URL = process.env.E2E_API_URL ?? 'http://localhost:8080';
const PASSWORD = process.env.E2E_PASSWORD ?? 'skyrocket';
const TIMEOUT = Number(process.env.E2E_TIMEOUT ?? 20000);
const PRODUCT = 'AUTO-PART-GN';
const PHONE = '622 12 34 56';
const CLIENT = 'Mamadou DIALLO';
const PLATE = 'RC-7310-GN';
const SPECIMENS = new URL('./fixtures/specimens/', import.meta.url);
// Pièces conformes au devis : identité et permis B du client, carte grise à son nom (plaque et 7 CV déclarées).
const PIECES = [
  ['IDENTITY', 'identite-valide.png'],
  ['DRIVING_LICENCE', 'permis-b.png'],
  ['VEHICLE_REGISTRATION', 'carte-grise-valide.png'],
];
// Réponses au questionnaire d'Auto Particulier, comme e2e:subscription, avec la plaque du véhicule.
const ANSWERS = {
  usage: 'PRIVE',
  protectionVol: false,
  puissanceFiscale: 7,
  energie: 'ESSENCE',
  valeurVenale: 5000000,
  antivol: false,
  zone: 'CONAKRY',
  transportRemunere: false,
  remise: 0,
  immatriculation: PLATE,
};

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
    console.log(`    ${lines.slice(0, 6).join('\n    ')}`);
  }
}

function check(condition, message) {
  if (!condition) {
    throw new Error(message);
  }
}

const tokens = {};
const documents = {};
let openapi;

/** Jeton d'accès d'un utilisateur de développement (mot de passe, client skyrocket-dev-cli). */
async function signIn(issuer, username) {
  const response = await fetch(`${issuer}/protocol/openid-connect/token`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({ grant_type: 'password', client_id: 'skyrocket-dev-cli', username, password: PASSWORD }),
  });
  const body = await response.json();
  check(response.ok && body.access_token, `connexion de ${username} refusée : ${JSON.stringify(body)}`);
  return body.access_token;
}

/** Exécute un workflow d'un document servi par le cœur, avec le jeton de `user`. */
async function run(name, workflowId, user, inputs) {
  const retries = {};
  const result = await runWorkflow(documents[name], workflowId, {
    inputs,
    openapi,
    baseUrl: API_URL,
    token: tokens[user],
    log: ({ stepId, attempt }) => {
      retries[stepId] = attempt;
    },
  });
  return { ...result, retries };
}

/** Dernier message envoyé à `recipient` dans la boîte de développement du cœur. */
async function latestMessage(recipient) {
  const response = await fetch(`${API_URL}/dev/messages?recipient=${encodeURIComponent(recipient)}`);
  check(response.ok, `boîte de développement : HTTP ${response.status}`);
  const [latest] = await response.json();
  return latest?.text ?? '';
}

/** Attend un nouveau code d'acceptation pour `recipient` (l'envoi passe par la file d'envoi). */
async function nextCode(recipient, previous) {
  const deadline = Date.now() + TIMEOUT;
  for (;;) {
    const text = await latestMessage(recipient);
    const code = /code (\d{6})/.exec(text)?.[1];
    if (code && text !== previous) {
      return code;
    }
    check(Date.now() < deadline, `aucun nouveau code pour ${recipient} ; dernier message : « ${text || '(aucun)'} »`);
    await new Promise((resolve) => setTimeout(resolve, 250));
  }
}

/** Dépose une pièce du dossier par l'API (multipart), comme l'application. */
async function upload(quoteId, type, file) {
  const form = new FormData();
  form.append('type', type);
  form.append('file', new Blob([readFileSync(new URL(file, SPECIMENS))], { type: 'image/png' }), file);
  const response = await fetch(`${API_URL}/api/v1/quotes/${quoteId}/documents`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${tokens.agent}`, 'Idempotency-Key': randomUUID() },
    body: form,
  });
  const body = await response.json();
  check(response.status === 202, `dépôt ${type} : HTTP ${response.status} ${JSON.stringify(body)}`);
}

const today = new Date().toISOString().slice(0, 10);
const journey = {};

await step('Le cœur sert le catalogue des workflows ; chaque document est cohérent avec /openapi/all.json', async () => {
  const catalog = await (await fetch(`${API_URL}/arazzo`)).json();
  const names = catalog.items.map((item) => item.name);
  for (const expected of ['souscription-auto.arazzo.yaml', 'transmission-courtier.arazzo.yaml']) {
    check(names.includes(expected), `${expected} absent du catalogue : ${names.join(', ')}`);
  }
  openapi = await (await fetch(`${API_URL}/openapi/all.json`)).json();
  for (const item of catalog.items) {
    const response = await fetch(item.href);
    check(response.ok, `${item.href} : HTTP ${response.status}`);
    check((response.headers.get('content-type') ?? '').startsWith('application/vnd.oai.workflows+yaml'), `${item.name} : type ${response.headers.get('content-type')}`);
    documents[item.name] = parseDocument(await response.text());
    const problems = checkDocument(documents[item.name], openapi);
    check(problems.length === 0, `${item.name} : ${problems.map((problem) => problem.message).join(' ; ')}`);
  }
  const metadata = await (await fetch(`${API_URL}/.well-known/oauth-protected-resource`)).json();
  for (const user of ['agent', 'courtier', 'adm']) {
    tokens[user] = await signIn(metadata.authorization_servers[0], user);
  }
  const products = await (await fetch(`${API_URL}/api/v1/catalog/products`, { headers: { Authorization: `Bearer ${tokens.agent}` } })).json();
  const product = products.items?.find((item) => item.code === PRODUCT);
  check(product?.currentVersion?.number, `${PRODUCT} absent du catalogue en vente : ${JSON.stringify(products)}`);
  journey.version = product.currentVersion.number;
});

const souscription = 'souscription-auto.arazzo.yaml';
const transmission = 'transmission-courtier.arazzo.yaml';
const preparation = () => ({
  client: PHONE,
  productCode: PRODUCT,
  versionNumber: journey.version,
  plan: 'TIERS',
  effectiveDate: today,
  answers: ANSWERS,
});

await step(`agent : preparerDevisAuto pour ${CLIENT} (Tiers, ${PLATE}, 7 CV) : devis tarifé en GNF`, async () => {
  const { outputs, steps } = await run(souscription, 'preparerDevisAuto', 'agent', preparation());
  check(steps.trouverClient.outputs.displayName === CLIENT, `client trouvé : ${steps.trouverClient.outputs.displayName}`);
  check(outputs.currency === 'GNF' && Number(outputs.premium) > 0, `prime : ${outputs.premium} ${outputs.currency}`);
  check(/^DEV-\d{4}-\d{6,} R1$/.test(outputs.reference), `référence : ${outputs.reference}`);
  journey.quoteId = outputs.quoteId;
});

await step('agent : comparerFormules tarifie chaque formule du produit', async () => {
  const { outputs } = await run(souscription, 'comparerFormules', 'agent', { quoteId: journey.quoteId });
  check(Array.isArray(outputs.formules) && outputs.formules.length >= 2, `formules : ${JSON.stringify(outputs.formules)}`);
});

await step('agent : emettreEtDemanderAcceptation par SMS, puis accepterDevis avec le code reçu', async () => {
  const before = await latestMessage('+224622123456');
  const { outputs } = await run(souscription, 'emettreEtDemanderAcceptation', 'agent', { quoteId: journey.quoteId, channel: 'SMS' });
  check(outputs.recipient === '+224622123456', `destinataire : ${outputs.recipient}`);
  const code = await nextCode(outputs.recipient, before);
  const accepted = await run(souscription, 'accepterDevis', 'agent', { quoteId: journey.quoteId, code });
  check(accepted.outputs.acceptedAt, 'date d’acceptation absente');
});

await step('Les trois pièces valides du client sont déposées par l’API (hors workflow)', async () => {
  for (const [type, file] of PIECES) {
    await upload(journey.quoteId, type, file);
  }
});

await step('agent : demanderPaiementVirement fait le contrôle final et déclare le virement de la prime', async () => {
  const { outputs } = await run(souscription, 'demanderPaiementVirement', 'agent', {
    quoteId: journey.quoteId,
    externalReference: `VIR-E2E-${Date.now()}`,
    payerName: CLIENT,
  });
  check(/^PAI-/.test(outputs.paymentReference), `référence du paiement : ${outputs.paymentReference}`);
  check(Number(outputs.amount) > 0, `montant : ${outputs.amount}`);
  journey.paymentRequestId = outputs.paymentRequestId;
});

await step('adm : validerVirement avec la référence du relevé bancaire', async () => {
  const { outputs } = await run(souscription, 'validerVirement', 'adm', {
    paymentRequestId: journey.paymentRequestId,
    statementReference: `RELEVE-${Date.now()}`,
  });
  check(outputs.confirmedAt, 'date de confirmation absente');
});

await step(`agent : emettreContrat attend les pièces validées puis émet ; attestation valide à la plaque ${PLATE}`, async () => {
  const { outputs, retries } = await run(souscription, 'emettreContrat', 'agent', { quoteId: journey.quoteId });
  check(/\S/.test(outputs.policyNumber ?? ''), 'numéro de contrat absent');
  check(outputs.attestationStatus === 'VALID', `attestation ${outputs.attestationNumber} : ${outputs.attestationStatus}`);
  check(outputs.plate === PLATE, `plaque de l’attestation : ${outputs.plate}`);
  console.log(`    contrat ${outputs.policyNumber}, attestation ${outputs.attestationNumber} (pièces relues ${retries.attendrePieces ?? 1} fois)`);
});

await step('courtier : preparerDevisAuto, emettreEtDemanderAcceptation, accepterDevis puis transmettreDevis', async () => {
  const prepared = await run(souscription, 'preparerDevisAuto', 'courtier', preparation());
  journey.brokered = prepared.outputs.quoteId;
  const before = await latestMessage('+224622123456');
  const requested = await run(souscription, 'emettreEtDemanderAcceptation', 'courtier', { quoteId: journey.brokered, channel: 'SMS' });
  const code = await nextCode(requested.outputs.recipient, before);
  await run(souscription, 'accepterDevis', 'courtier', { quoteId: journey.brokered, code });
  const { outputs } = await run(transmission, 'transmettreDevis', 'courtier', {
    quoteId: journey.brokered,
    comment: 'Client pressé : départ jeudi.',
  });
  check(outputs.transferredAt, 'date de transmission absente');
});

await step('agent : prendreEnCharge le devis du courtier, prêt à émettre', async () => {
  const { outputs } = await run(transmission, 'prendreEnCharge', 'agent', { quoteId: journey.brokered });
  check(outputs.claimedAt, 'date de prise en charge absente');
});

await step('Rejoué sur un devis déjà accepté, accepterDevis s’arrête à l’étape fautive avec le détail du cœur', async () => {
  try {
    await run(souscription, 'accepterDevis', 'agent', { quoteId: journey.quoteId, code: '000000' });
  } catch (error) {
    check(error instanceof WorkflowError, `erreur inattendue : ${error}`);
    check(error.stepId === 'accepter', `étape ${error.stepId} : ${error.message}`);
    check(error.status >= 400 && error.status < 500, `statut ${error.status}`);
    check(error.problem?.detail && error.message.includes(error.problem.detail), `message : ${error.message}`);
    return;
  }
  throw new Error('le workflow a abouti sur un devis déjà accepté');
});

process.exit(failed ? 1 : 0);
