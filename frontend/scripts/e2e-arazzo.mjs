// Parcours de bout en bout des workflows Arazzo (§9.9, ADR-0044) : les documents servis par le cœur
// (GET /arazzo) sont exécutés tels quels par l'exécuteur de tools/arazzo, contre les APIs du cœur, avec le jeton de
// l'utilisateur qui fait chaque workflow (connexion par mot de passe du client skyrocket-dev-cli).
//
// L'agent prépare et tarife un devis Auto pour Mamadou DIALLO (Tiers, plaque RC-7310-GN, 7 CV), compare les
// formules, l'émet, fait accepter le client par le code reçu par SMS (boîte de développement) ; les trois pièces
// valides sont déposées par l'API, hors workflow ; l'agent déclare le virement de la prime, un administrateur le
// valide, l'agent émet le contrat dès les pièces validées : l'attestation est valide, à la plaque du devis. Le
// contrat est ensuite géré (ADR-0006) : suspendu à J+10, remis en vigueur à J+20 avec report du terme, puis résilié
// dès aujourd'hui pour vente du véhicule après simulation ; la vérification publique de l'attestation dit REVOKED
// et la couverture du jour, telle que connue avant la résiliation, reste IN_FORCE ; un duplicata des conditions
// particulières est délivré. Un second contrat, qui prend effet à J+5, est annulé pour erreur d'émission : la prime
// TTC est remboursée, l'attestation est REVOKED et la couverture VOID à sa date d'effet. Un troisième contrat, payé
// en quatre échéances trimestrielles (ADR-0045), voit sa première payée par virement validé ; l'agent encaisse la
// deuxième par virement, validé par un administrateur (quittance PAID et son PDF) ; il le modifie par avenant dès
// aujourd'hui (7 → 9 CV, ADR-0046) : la prime complémentaire est émise, les échéances 3 et 4 ne changent pas, et elle
// est encaissée par virement validé ; l'assuré ne veut pas le renouveler (ADR-0047) : le non-renouvellement est
// enregistré, sans proposition ; puis il le résilie dès aujourd'hui :
// les échéances 3 et 4 sont annulées et une quittance de remboursement est émise au montant simulé, que
// l'administrateur solde avec la référence de son virement. Un quatrième contrat, annuel, est renouvelé (ADR-0047) :
// la proposition du terme 2, avec une remise de 5 %, émet son échéance ; payée par virement validé, elle renouvelle
// le contrat (terme 2, période suivante, transaction RENEWAL, attestation de la nouvelle période, la première restant
// valide jusqu'à l'échéance) et le portefeuille « À renouveler » ne le propose plus. Un cinquième contrat, trimestriel,
// reste impayé (ADR-0048) : l'administrateur joue la passe des impayés à des dates futures par la route de dev ; la
// relance J-30 prévient le client, la relance J+1 ouvre la tâche « Prime à relancer », J+10 met en demeure (avis PDF),
// trente jours après la garantie est suspendue, dix jours encore et le contrat est résilié pour non-paiement, ses
// échéances 3 et 4 annulées. Le courtier prépare, fait accepter puis transmet son devis ; l'agent le prend en charge. Enfin, un workflow rejoué sur un devis déjà accepté
// s'arrête à l'étape fautive avec le statut HTTP et le détail RFC 9457 du cœur.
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
  fractionnement: 'ANNUEL',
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
/** Jour (AAAA-MM-JJ) décalé de `days` jours. */
const plusDays = (date, days) => new Date(Date.parse(`${date}T00:00:00Z`) + days * 86_400_000).toISOString().slice(0, 10);

/** Lecture JSON authentifiée d'une ressource du cœur, avec l'ETag de la réponse. */
async function read(path, user = 'agent') {
  const response = await fetch(`${API_URL}${path}`, { headers: { Authorization: `Bearer ${tokens[user]}` } });
  const body = await response.json();
  check(response.ok, `${path} : HTTP ${response.status} ${JSON.stringify(body)}`);
  return body;
}

/** Écriture JSON authentifiée (POST) d'une ressource du cœur, avec une clé d'idempotence. */
async function post(path, payload, user = 'agent') {
  const response = await fetch(`${API_URL}${path}`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${tokens[user]}`, 'Content-Type': 'application/json', 'Idempotency-Key': randomUUID() },
    body: JSON.stringify(payload),
  });
  const body = await response.json();
  check(response.ok, `${path} : HTTP ${response.status} ${JSON.stringify(body)}`);
  return body;
}

/** Relit `path` jusqu'à ce que `ready` soit vrai (lettrage et PDF suivent la confirmation du paiement). */
async function until(path, ready, what, user = 'agent') {
  const deadline = Date.now() + TIMEOUT;
  for (;;) {
    const body = await read(path, user);
    if (ready(body)) {
      return body;
    }
    check(Date.now() < deadline, `${what} : ${JSON.stringify(body)}`);
    await new Promise((resolve) => setTimeout(resolve, 250));
  }
}

/** États des quittances d'un contrat, dans l'ordre : « 1/4 PAID », « REFUND ISSUED », « T2 1/1 ISSUED »… */
const invoiceStates = (policy) =>
  policy.invoices
    .map((invoice) =>
      invoice.endorsement !== undefined
        ? `avenant ${invoice.endorsement} ${invoice.kind} ${invoice.status}`
        : invoice.kind === 'REFUND'
          ? `REFUND ${invoice.status}`
          : `${invoice.term > 1 ? `T${invoice.term} ` : ''}${invoice.instalment}/${invoice.instalments} ${invoice.status}`,
    )
    .join(', ');
const journey = {};

await step('Le cœur sert le catalogue des workflows ; chaque document est cohérent avec /openapi/all.json', async () => {
  const catalog = await (await fetch(`${API_URL}/arazzo`)).json();
  const names = catalog.items.map((item) => item.name);
  for (const expected of [
    'gestion-contrat.arazzo.yaml',
    'quittancement.arazzo.yaml',
    'renouvellement.arazzo.yaml',
    'souscription-auto.arazzo.yaml',
    'transmission-courtier.arazzo.yaml',
  ]) {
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
const gestion = 'gestion-contrat.arazzo.yaml';
const quittancement = 'quittancement.arazzo.yaml';
const renouvellement = 'renouvellement.arazzo.yaml';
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
  journey.policyId = outputs.policyId;
});

await step('agent : suspendreContrat à J+10 (immobilisation du véhicule) ; le contrat y est SUSPENDED', async () => {
  journey.endsOn = (await read(`/api/v1/policies/${journey.policyId}`)).endsOn;
  const { outputs } = await run(gestion, 'suspendreContrat', 'agent', {
    policyId: journey.policyId,
    effectiveOn: plusDays(today, 10),
    reason: 'VEHICLE_IMMOBILISED',
    note: 'Véhicule au garage.',
  });
  check(outputs.status === 'IN_FORCE', `état du jour : ${outputs.status}`);
  check(outputs.statusOn === 'SUSPENDED', `état à J+10 : ${outputs.statusOn}`);
});

await step('agent : remettreEnVigueur à J+20 avec report : terme reporté de 10 jours, nouvelle attestation', async () => {
  const { outputs } = await run(gestion, 'remettreEnVigueur', 'agent', {
    policyId: journey.policyId,
    effectiveOn: plusDays(today, 20),
    extendTerm: true,
  });
  check(outputs.endsOn === plusDays(journey.endsOn, 10), `dernier jour couvert : ${outputs.endsOn} (avant : ${journey.endsOn})`);
  check(outputs.attestationStatus === 'NOT_YET_VALID', `attestation ${outputs.attestationNumber} : ${outputs.attestationStatus}`);
});

await step('agent : resilierContrat dès aujourd’hui (vente du véhicule) après simulation ; contrat CANCELLED', async () => {
  journey.beforeCancellation = new Date().toISOString();
  const { outputs } = await run(gestion, 'resilierContrat', 'agent', {
    policyId: journey.policyId,
    effectiveOn: today,
    reason: 'VEHICLE_SOLD',
    note: 'Véhicule vendu.',
  });
  check(outputs.currency === 'GNF' && Number(outputs.refund) > 0, `ristourne : ${outputs.refund} ${outputs.currency}`);
  check(outputs.attestationRevokedFrom === `${today}T00:00:00Z`, `annulation de l’attestation : ${outputs.attestationRevokedFrom}`);
  check(outputs.statusOn === 'CANCELLED', `état : ${outputs.statusOn}`);
  const history = await read(`/api/v1/policies/${journey.policyId}/transactions`);
  const types = history.items.map((transaction) => transaction.type).join(', ');
  check(types === 'NEW_BUSINESS, SUSPENSION, REINSTATEMENT, CANCELLATION', `transactions : ${types}`);
  check(history.items.slice(1).every((transaction) => transaction._links.endorsement), 'avenant manquant');
  console.log(`    ristourne ${outputs.refund} ${outputs.currency}`);
});

await step('La vérification publique de l’attestation dit REVOKED', async () => {
  const attestation = await read(`/api/v1/policies/${journey.policyId}/attestation`);
  const response = await fetch(attestation.verificationUrl, { headers: { Accept: 'application/json' } });
  const body = await response.json();
  check(response.ok && body.status === 'REVOKED', `vérification ${attestation.number} : HTTP ${response.status} ${JSON.stringify(body)}`);
});

await step('La couverture du jour, telle que connue avant la résiliation, reste IN_FORCE ; aujourd’hui CANCELLED', async () => {
  const path = `/api/v1/policies/${journey.policyId}/coverage?on=${today}`;
  const before = await read(`${path}&asOf=${encodeURIComponent(journey.beforeCancellation)}`, 'courtier');
  check(before.status === 'IN_FORCE', `telle que connue avant : ${before.status}`);
  const now = await read(path, 'courtier');
  check(now.status === 'CANCELLED', `telle que connue maintenant : ${now.status}`);
});

await step('agent : delivrerDuplicata des conditions particulières du contrat résilié ; le PDF se télécharge', async () => {
  const { outputs } = await run(gestion, 'delivrerDuplicata', 'agent', {
    policyId: journey.policyId,
    document: 'POLICY_SCHEDULE',
    reason: 'LOST',
    note: 'Perdues lors d’un déménagement.',
  });
  check(outputs.duplicateOf === 'POLICY_SCHEDULE', `document dupliqué : ${outputs.duplicateOf}`);
  check(outputs.sequence === 5, `transaction n° ${outputs.sequence}`);
  const pdf = await fetch(new URL(outputs.documentHref, API_URL), {
    headers: { Authorization: `Bearer ${tokens.agent}`, Accept: 'application/pdf' },
  });
  check(pdf.ok && (pdf.headers.get('content-type') ?? '').startsWith('application/pdf'), `duplicata : HTTP ${pdf.status}`);
  const history = await read(`/api/v1/policies/${journey.policyId}/transactions`);
  check(history.items.at(-1)?.type === 'DUPLICATE' && history.items.at(-1)?._links.document, 'duplicata absent de l’historique');
});

await step('agent : second contrat prenant effet à J+5 (devis, acceptation, pièces, virement validé, émission)', async () => {
  const prepared = await run(souscription, 'preparerDevisAuto', 'agent', { ...preparation(), effectiveDate: plusDays(today, 5) });
  const quoteId = prepared.outputs.quoteId;
  const before = await latestMessage('+224622123456');
  const requested = await run(souscription, 'emettreEtDemanderAcceptation', 'agent', { quoteId, channel: 'SMS' });
  const code = await nextCode(requested.outputs.recipient, before);
  await run(souscription, 'accepterDevis', 'agent', { quoteId, code });
  for (const [type, file] of PIECES) {
    await upload(quoteId, type, file);
  }
  const payment = await run(souscription, 'demanderPaiementVirement', 'agent', {
    quoteId,
    externalReference: `VIR-E2E-${Date.now()}`,
    payerName: CLIENT,
  });
  await run(souscription, 'validerVirement', 'adm', {
    paymentRequestId: payment.outputs.paymentRequestId,
    statementReference: `RELEVE-${Date.now()}`,
  });
  const { outputs } = await run(souscription, 'emettreContrat', 'agent', { quoteId });
  check(outputs.attestationStatus === 'NOT_YET_VALID', `attestation ${outputs.attestationNumber} : ${outputs.attestationStatus}`);
  journey.voidable = outputs.policyId;
  console.log(`    contrat ${outputs.policyNumber}, du ${plusDays(today, 5)}`);
});

await step('agent : annulerContrat pour erreur d’émission avant la prise d’effet ; prime TTC remboursée, contrat VOID', async () => {
  const policy = await read(`/api/v1/policies/${journey.voidable}`);
  const { outputs } = await run(gestion, 'annulerContrat', 'agent', {
    policyId: journey.voidable,
    reason: 'ISSUANCE_ERROR',
    note: 'Formule saisie par erreur.',
  });
  check(
    Number(outputs.refund) === Number(policy.total.amount) && outputs.currency === policy.total.currency,
    `remboursement : ${outputs.refund} ${outputs.currency} (prime TTC : ${policy.total.amount} ${policy.total.currency})`,
  );
  check(outputs.status === 'VOID', `état : ${outputs.status}`);
  const coverage = await read(`/api/v1/policies/${journey.voidable}/coverage?on=${plusDays(today, 5)}`);
  check(coverage.status === 'VOID', `couverture au ${plusDays(today, 5)} : ${coverage.status}`);
  const history = await read(`/api/v1/policies/${journey.voidable}/transactions`);
  const types = history.items.map((transaction) => transaction.type).join(', ');
  check(types === 'NEW_BUSINESS, ANNULMENT', `transactions : ${types}`);
  const attestation = await read(`/api/v1/policies/${journey.voidable}/attestation`);
  const response = await fetch(attestation.verificationUrl, { headers: { Accept: 'application/json' } });
  const body = await response.json();
  check(response.ok && body.status === 'REVOKED', `vérification ${attestation.number} : HTTP ${response.status} ${JSON.stringify(body)}`);
  console.log(`    remboursement ${outputs.refund} ${outputs.currency}`);
});

await step('agent : troisième contrat TRIMESTRIEL, première échéance payée par virement validé ; quatre quittances', async () => {
  const prepared = await run(souscription, 'preparerDevisAuto', 'agent', {
    ...preparation(),
    answers: { ...ANSWERS, fractionnement: 'TRIMESTRIEL' },
  });
  const quoteId = prepared.outputs.quoteId;
  const before = await latestMessage('+224622123456');
  const requested = await run(souscription, 'emettreEtDemanderAcceptation', 'agent', { quoteId, channel: 'SMS' });
  const code = await nextCode(requested.outputs.recipient, before);
  await run(souscription, 'accepterDevis', 'agent', { quoteId, code });
  for (const [type, file] of PIECES) {
    await upload(quoteId, type, file);
  }
  const payment = await run(souscription, 'demanderPaiementVirement', 'agent', {
    quoteId,
    externalReference: `VIR-E2E-${Date.now()}`,
    payerName: CLIENT,
  });
  await run(souscription, 'validerVirement', 'adm', {
    paymentRequestId: payment.outputs.paymentRequestId,
    statementReference: `RELEVE-${Date.now()}`,
  });
  const { outputs } = await run(souscription, 'emettreContrat', 'agent', { quoteId });
  const policy = await read(`/api/v1/policies/${outputs.policyId}`);
  const states = invoiceStates(policy);
  check(states === '1/4 PAID, 2/4 ISSUED, 3/4 ISSUED, 4/4 ISSUED', `quittances : ${states}`);
  const first = policy.invoices.find((invoice) => invoice.instalment === 1);
  check(Number(payment.outputs.amount) === Number(first.total.amount), `virement ${payment.outputs.amount} ; échéance 1 : ${first.total.amount}`);
  journey.quarterly = outputs.policyId;
  journey.instalment2 = policy.invoices.find((invoice) => invoice.instalment === 2);
  console.log(`    contrat ${outputs.policyNumber} : ${policy.invoices.map((invoice) => `${invoice.number} ${invoice.total.amount}`).join(', ')}`);
});

await step('agent : encaisserEcheance 2/4 par virement ; adm le valide ; quittance PAID avec son PDF', async () => {
  const second = journey.instalment2;
  const { outputs } = await run(quittancement, 'encaisserEcheance', 'agent', {
    policyId: journey.quarterly,
    invoiceId: second.id,
    method: 'BANK_TRANSFER',
    externalReference: `VIR-E2E-${Date.now()}`,
    payerName: CLIENT,
  });
  check(outputs.invoiceNumber === second.number, `quittance : ${outputs.invoiceNumber}`);
  check(Number(outputs.amount) === Number(second.total.amount), `montant : ${outputs.amount} (échéance : ${second.total.amount})`);
  await run(souscription, 'validerVirement', 'adm', {
    paymentRequestId: outputs.paymentRequestId,
    statementReference: `RELEVE-${Date.now()}`,
  });
  const paid = await until(
    `/api/v1/policies/${journey.quarterly}/invoices/${second.id}`,
    (invoice) => invoice.status === 'PAID' && invoice._links.document,
    'échéance 2 non soldée',
  );
  check(paid.paymentReference === outputs.paymentReference, `paiement lettré : ${paid.paymentReference}`);
  const pdf = await fetch(new URL(paid._links.document.href, API_URL), {
    headers: { Authorization: `Bearer ${tokens.agent}`, Accept: 'application/pdf' },
  });
  check(pdf.ok && (pdf.headers.get('content-type') ?? '').startsWith('application/pdf'), `PDF de la quittance : HTTP ${pdf.status}`);
});

await step('agent : modifierContrat dès aujourd’hui (7 → 9 CV) ; prime complémentaire due, encaissée par virement validé', async () => {
  const path = `/api/v1/policies/${journey.quarterly}`;
  const before = await read(path);
  const { outputs } = await run(gestion, 'modifierContrat', 'agent', {
    policyId: journey.quarterly,
    effectiveOn: today,
    reason: 'RISK_CHANGE',
    answers: { puissanceFiscale: 9 },
    note: 'Moteur remplacé.',
  });
  check(Number(outputs.premiumChange) > 0, `écart de prime : ${outputs.premiumChange} ${outputs.currency}`);
  check(outputs.newAttestation === false, `nouvelle attestation : ${outputs.newAttestation}`);
  const policy = await read(path);
  check(policy.answers?.puissanceFiscale === 9, `réponse enregistrée : ${JSON.stringify(policy.answers)}`);
  const additional = policy.invoices.find((invoice) => invoice.endorsement !== undefined);
  check(
    additional?.kind === 'PREMIUM' && additional.status === 'ISSUED' && Number(additional.total.amount) === Number(outputs.premiumChange),
    `prime complémentaire : ${JSON.stringify(additional)}`,
  );
  // Les échéances déjà émises ne changent pas.
  for (const instalment of [3, 4]) {
    const was = before.invoices.find((invoice) => invoice.instalment === instalment);
    const now = policy.invoices.find((invoice) => invoice.instalment === instalment);
    check(was.total.amount === now.total.amount, `échéance ${instalment} : ${was.total.amount} → ${now.total.amount}`);
  }
  const paid = await run(quittancement, 'encaisserEcheance', 'agent', {
    policyId: journey.quarterly,
    invoiceId: additional.id,
    method: 'BANK_TRANSFER',
    externalReference: `VIR-E2E-${Date.now()}`,
    payerName: CLIENT,
  });
  check(Number(paid.outputs.amount) === Number(additional.total.amount), `virement : ${paid.outputs.amount}`);
  await run(souscription, 'validerVirement', 'adm', {
    paymentRequestId: paid.outputs.paymentRequestId,
    statementReference: `RELEVE-${Date.now()}`,
  });
  await until(`${path}/invoices/${additional.id}`, (invoice) => invoice.status === 'PAID', 'prime complémentaire non soldée');
  journey.endorsement = additional;
  console.log(`    avenant n°${additional.endorsement} : ${additional.number} ${additional.total.amount} ${additional.total.currency} payée`);
});

await step('agent : nePasRenouveler le contrat trimestriel à la demande de l’assuré ; NON_RENEWAL, sans proposition', async () => {
  const path = `/api/v1/policies/${journey.quarterly}`;
  const before = await read(path);
  const { outputs } = await run(renouvellement, 'nePasRenouveler', 'agent', {
    policyId: journey.quarterly,
    reason: 'INSURED_REQUEST',
    note: 'L’assuré vend le véhicule à l’échéance.',
  });
  check(outputs.status === 'IN_FORCE' && outputs.endsOn === before.endsOn, `contrat : ${outputs.status}, jusqu’au ${outputs.endsOn}`);
  check(outputs.renewalState === undefined, `proposition : ${outputs.renewalState}`);
  const history = await read(`${path}/transactions`);
  check(history.items.some((transaction) => transaction.type === 'NON_RENEWAL'), `historique : ${history.items.map((item) => item.type).join(', ')}`);
  const policy = await read(path);
  check(policy._templates?.preparePolicyRenewal === undefined, 'le renouvellement reste proposé après le non-renouvellement');
});

await step('agent : resilierContrat dès aujourd’hui ; échéances 3 et 4 annulées, remboursement au montant simulé', async () => {
  const path = `/api/v1/policies/${journey.quarterly}`;
  const simulation = await post(`${path}/cancellation-simulations`, { effectiveOn: today, reason: 'VEHICLE_SOLD' });
  check(simulation.cancelledInvoices === 2, `échéances annulées à la simulation : ${simulation.cancelledInvoices}`);
  check(Number(simulation.refundDue?.total?.amount) > 0, `remboursement simulé : ${JSON.stringify(simulation.refundDue)}`);
  await run(gestion, 'resilierContrat', 'agent', {
    policyId: journey.quarterly,
    effectiveOn: today,
    reason: 'VEHICLE_SOLD',
    note: 'Véhicule vendu.',
  });
  const policy = await until(path, (read) => read.invoices.some((invoice) => invoice.kind === 'REFUND'), 'aucune quittance de remboursement');
  const states = invoiceStates(policy);
  const endorsed = `avenant ${journey.endorsement.endorsement} PREMIUM PAID`;
  check(states === `1/4 PAID, 2/4 PAID, 3/4 CANCELLED, 4/4 CANCELLED, ${endorsed}, REFUND ISSUED`, `quittances : ${states}`);
  journey.refund = policy.invoices.find((invoice) => invoice.kind === 'REFUND');
  check(
    journey.refund.total.amount === simulation.refundDue.total.amount && journey.refund.total.currency === simulation.refundDue.total.currency,
    `remboursement ${journey.refund.total.amount} ; simulé : ${simulation.refundDue.total.amount}`,
  );
  console.log(`    remboursement ${journey.refund.number} : ${journey.refund.total.amount} ${journey.refund.total.currency}`);
});

await step('adm : rembourserAssure avec la référence de son virement ; quittance REFUNDED', async () => {
  const reference = `VIR-REMB-${Date.now()}`;
  const { outputs } = await run(quittancement, 'rembourserAssure', 'adm', {
    policyId: journey.quarterly,
    invoiceId: journey.refund.id,
    method: 'BANK_TRANSFER',
    reference,
  });
  check(outputs.status === 'REFUNDED', `état : ${outputs.status}`);
  check(outputs.total === journey.refund.total.amount, `montant : ${outputs.total}`);
  const refunded = await read(`/api/v1/policies/${journey.quarterly}/invoices/${journey.refund.id}`);
  check(refunded.refundReference === reference && refunded.refundMethod === 'BANK_TRANSFER', `remboursement : ${JSON.stringify(refunded)}`);
});

/** Contrat émis pour Mamadou DIALLO : devis, acceptation par SMS, pièces, virement validé, émission. */
async function souscrire(answers) {
  const prepared = await run(souscription, 'preparerDevisAuto', 'agent', { ...preparation(), answers });
  const quoteId = prepared.outputs.quoteId;
  const before = await latestMessage('+224622123456');
  const requested = await run(souscription, 'emettreEtDemanderAcceptation', 'agent', { quoteId, channel: 'SMS' });
  const code = await nextCode(requested.outputs.recipient, before);
  await run(souscription, 'accepterDevis', 'agent', { quoteId, code });
  for (const [type, file] of PIECES) {
    await upload(quoteId, type, file);
  }
  const payment = await run(souscription, 'demanderPaiementVirement', 'agent', {
    quoteId,
    externalReference: `VIR-E2E-${Date.now()}`,
    payerName: CLIENT,
  });
  await run(souscription, 'validerVirement', 'adm', {
    paymentRequestId: payment.outputs.paymentRequestId,
    statementReference: `RELEVE-${Date.now()}`,
  });
  const { outputs } = await run(souscription, 'emettreContrat', 'agent', { quoteId });
  return outputs;
}

await step('agent : quatrième contrat ANNUEL émis aujourd’hui (devis, acceptation, pièces, virement validé, émission)', async () => {
  const outputs = await souscrire(ANSWERS);
  const policy = await read(`/api/v1/policies/${outputs.policyId}`);
  check(policy.term === 1 && policy.termStartsOn === today, `terme ${policy.term} depuis le ${policy.termStartsOn}`);
  check(policy._templates?.preparePolicyRenewal, 'le renouvellement n’est pas proposé (fenêtre de 400 jours en dev)');
  journey.annual = policy;
  journey.attestation = outputs.attestationNumber;
  console.log(`    contrat ${policy.number}, jusqu’au ${policy.endsOn} : ${policy.total.amount} ${policy.total.currency}`);
});

await step('agent : renouvelerContrat avec une remise de 5 % ; proposition PROPOSED, échéance du terme 2 émise', async () => {
  const policy = journey.annual;
  const { outputs } = await run(renouvellement, 'renouvelerContrat', 'agent', {
    policyId: policy.id,
    answers: { remise: -5 },
    note: 'Fidélité : remise de 5 %.',
  });
  check(outputs.term === 2 && outputs.mode === 'TACIT' && outputs.state === 'PROPOSED', `proposition : ${JSON.stringify(outputs)}`);
  check(outputs.startsOn === plusDays(policy.endsOn, 1), `terme 2 du ${outputs.startsOn} (échéance ${policy.endsOn})`);
  check(Number(outputs.premiumAfter) < Number(policy.total.amount), `prime ${policy.total.amount} → ${outputs.premiumAfter}`);
  const proposed = await read(`/api/v1/policies/${policy.id}`);
  const states = invoiceStates(proposed);
  check(states === '1/1 PAID, T2 1/1 ISSUED', `quittances : ${states}`);
  check(proposed.renewal?.state === 'PROPOSED' && proposed.renewal.id === outputs.renewalId, `contrat : ${JSON.stringify(proposed.renewal)}`);
  const renewals = await read('/api/v1/renewals?limit=200');
  const listed = renewals.items.find((item) => item.id === policy.id);
  check(listed?.renewal?.state === 'PROPOSED', `portefeuille à renouveler : ${JSON.stringify(listed)}`);
  journey.renewal = outputs;
  journey.renewalInvoice = proposed.invoices.find((invoice) => invoice.term === 2);
  console.log(`    terme 2 du ${outputs.startsOn} au ${outputs.endsOn} : ${outputs.premiumAfter} ${outputs.currency}`);
});

await step('agent : encaisserEcheance du terme 2 par virement ; adm le valide ; contrat renouvelé, nouvelle attestation', async () => {
  const path = `/api/v1/policies/${journey.annual.id}`;
  const due = journey.renewalInvoice;
  const { outputs } = await run(quittancement, 'encaisserEcheance', 'agent', {
    policyId: journey.annual.id,
    invoiceId: due.id,
    method: 'BANK_TRANSFER',
    externalReference: `VIR-E2E-${Date.now()}`,
    payerName: CLIENT,
  });
  check(Number(outputs.amount) === Number(journey.renewal.premiumAfter), `virement ${outputs.amount} ; terme 2 : ${journey.renewal.premiumAfter}`);
  await run(souscription, 'validerVirement', 'adm', {
    paymentRequestId: outputs.paymentRequestId,
    statementReference: `RELEVE-${Date.now()}`,
  });
  const renewed = await until(path, (policy) => policy.term === 2, 'contrat non renouvelé');
  check(
    renewed.termStartsOn === journey.renewal.startsOn && renewed.endsOn === journey.renewal.endsOn && renewed.status === 'IN_FORCE',
    `période : ${renewed.termStartsOn} → ${renewed.endsOn} (${renewed.status})`,
  );
  check(renewed.renewal === undefined || renewed.renewal.state === 'ACCEPTED', `proposition : ${JSON.stringify(renewed.renewal)}`);
  const history = await read(`${path}/transactions`);
  const renewal = history.items.find((transaction) => transaction.type === 'RENEWAL');
  check(renewal?.effectiveOn === journey.renewal.startsOn, `transaction RENEWAL : ${JSON.stringify(renewal)}`);
  const attestation = await read(`${path}/attestation`);
  check(attestation.number !== journey.attestation && attestation.endsOn === journey.renewal.endsOn, `attestation : ${attestation.number}`);
  check(attestation.status === 'NOT_YET_VALID', `attestation de la nouvelle période : ${attestation.status}`);
  const renewals = await read('/api/v1/renewals?limit=200');
  check(!renewals.items.some((item) => item.id === journey.annual.id), 'le contrat renouvelé reste à renouveler');
  console.log(`    attestation ${attestation.number} du ${journey.renewal.startsOn} ; ${journey.attestation} reste valide jusqu’au ${journey.annual.endsOn}`);
});

/** Passe des impayés jouée par l'administrateur à la date `on`, sur le seul contrat des impayés (route de dev). */
async function sweep(on) {
  const response = await fetch(`${API_URL}/dev/receivables/sweep?on=${on}&policyId=${journey.unpaid.id}`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${tokens.adm}` },
  });
  const body = await response.json();
  check(response.ok && body.failed === 0, `passe du ${on} : HTTP ${response.status} ${JSON.stringify(body)}`);
  return body;
}

/** Attend dans la boîte de développement un nouveau message de `recipient` qui contient `fragment`. */
async function messageWith(recipient, fragment, previous) {
  const deadline = Date.now() + TIMEOUT;
  for (;;) {
    const text = await latestMessage(recipient);
    if (text !== previous && text.includes(fragment)) {
      return text;
    }
    check(Date.now() < deadline, `aucun message « ${fragment} » pour ${recipient} ; dernier : « ${text || '(aucun)'} »`);
    await new Promise((resolve) => setTimeout(resolve, 250));
  }
}

const unpaidPath = () => `/api/v1/policies/${journey.unpaid.id}`;
const unpaidInvoice = async () => (await read(unpaidPath())).invoices.find((invoice) => invoice.id === journey.due2.id);

await step('agent : cinquième contrat TRIMESTRIEL émis aujourd’hui ; échéance 2/4 émise, sans relance ni procédure', async () => {
  const outputs = await souscrire({ ...ANSWERS, fractionnement: 'TRIMESTRIEL' });
  const policy = await read(`/api/v1/policies/${outputs.policyId}`);
  const states = invoiceStates(policy);
  check(states === '1/4 PAID, 2/4 ISSUED, 3/4 ISSUED, 4/4 ISSUED', `quittances : ${states}`);
  journey.unpaid = policy;
  journey.due2 = policy.invoices.find((invoice) => invoice.instalment === 2);
  check((journey.due2.reminders ?? []).length === 0 && journey.due2.dunning === undefined, `échéance 2/4 : ${JSON.stringify(journey.due2)}`);
  console.log(`    contrat ${policy.number} : échéance 2/4 ${journey.due2.number} du ${journey.due2.dueDate}`);
});

await step('adm : passe des impayés à J-30 de l’échéance 2/4 ; relance -30 et message PREMIUM_DUE_SOON au client', async () => {
  const on = plusDays(journey.due2.dueDate, -30);
  const before = await latestMessage('+224622123456');
  const result = await sweep(on);
  check(result.reminded === 1 && result.noticed === 0, `bilan : ${JSON.stringify(result)}`);
  const invoice = await unpaidInvoice();
  check(JSON.stringify(invoice.reminders) === JSON.stringify([{ offsetDays: -30, remindedOn: on }]), `relances : ${JSON.stringify(invoice.reminders)}`);
  const text = await messageWith('+224622123456', `est à payer au plus tard le`, before);
  check(text.includes(journey.due2.number) && text.includes(journey.unpaid.number), `message : ${text}`);
});

await step('adm : passe à J+1 ; relance J+1 et tâche « Prime à relancer » dans la corbeille de l’agent', async () => {
  const on = plusDays(journey.due2.dueDate, 1);
  const before = await latestMessage('+224622123456');
  const result = await sweep(on);
  check(result.reminded === 1 && result.noticed === 0, `bilan : ${JSON.stringify(result)}`);
  const invoice = await unpaidInvoice();
  const offsets = invoice.reminders.map((reminder) => reminder.offsetDays).join(', ');
  check(offsets === '-30, 1', `relances : ${offsets}`);
  await messageWith('+224622123456', 'reste impayée', before);
  const inbox = await read('/api/v1/tasks?limit=200');
  const task = inbox.items.find((item) => item.kind === 'PREMIUM_FOLLOW_UP' && item.subject?.id === journey.due2.id);
  check(task?.status === 'OPEN' && task.link === `/souscription/contrats/${journey.unpaid.id}`, `tâche d’appel : ${JSON.stringify(task)}`);
  journey.followUp = task;
  console.log(`    ${task.title}`);
});

await step('adm : passe à J+10 ; mise en demeure, avis FORMAL_NOTICE en PDF et message avec la date de suspension', async () => {
  const on = plusDays(journey.due2.dueDate, 10);
  const before = await latestMessage('+224622123456');
  const result = await sweep(on);
  check(result.noticed === 1 && result.suspended === 0, `bilan : ${JSON.stringify(result)}`);
  const policy = await read(unpaidPath());
  const invoice = policy.invoices.find((item) => item.id === journey.due2.id);
  journey.suspensionOn = plusDays(on, 30);
  check(
    invoice.dunning?.stage === 'FORMAL_NOTICE' && invoice.dunning.formalNoticeOn === on && invoice.dunning.suspensionOn === journey.suspensionOn,
    `procédure : ${JSON.stringify(invoice.dunning)}`,
  );
  const notice = policy.documents.find((document) => document.kind === 'FORMAL_NOTICE');
  check(notice && invoice._links.formalNotice?.href.endsWith(`/documents/${notice.id}`), `avis : ${JSON.stringify(notice)}`);
  const pdf = await fetch(`${API_URL}${invoice._links.formalNotice.href}`, { headers: { Authorization: `Bearer ${tokens.agent}` } });
  const bytes = new Uint8Array(await pdf.arrayBuffer());
  check(pdf.ok && String.fromCharCode(...bytes.slice(0, 4)) === '%PDF', `avis de mise en demeure : HTTP ${pdf.status}`);
  await messageWith('+224622123456', 'mise en demeure', before);
  // La passe est jouée à une date future : l'échéance n'est pas encore échue aujourd'hui, le portefeuille du jour ne
  // la montre donc pas (son étape y est couverte par les tests d'API, échéances antidatées).
  const portfolio = await read('/api/v1/receivables?limit=200');
  check(!portfolio.items.some((item) => item.invoice.id === journey.due2.id), 'échéance future au portefeuille du jour');
  console.log(`    ${notice.fileName}, suspension prévue le ${journey.suspensionOn}`);
});

await step('adm : passe à la date de suspension ; garantie SUSPENDED ce jour-là, transaction SUSPENSION UNPAID_PREMIUM', async () => {
  const on = journey.suspensionOn;
  const result = await sweep(on);
  check(result.suspended === 1 && result.cancelled === 0, `bilan : ${JSON.stringify(result)}`);
  const before = await read(`${unpaidPath()}/coverage?on=${plusDays(on, -1)}`);
  const coverage = await read(`${unpaidPath()}/coverage?on=${on}`);
  check(before.status === 'IN_FORCE' && coverage.status === 'SUSPENDED', `couverture : la veille ${before.status}, le ${on} ${coverage.status}`);
  const history = await read(`${unpaidPath()}/transactions`);
  const suspension = history.items.find((transaction) => transaction.type === 'SUSPENSION');
  check(suspension?.reason === 'UNPAID_PREMIUM' && suspension.effectiveOn === on, `transaction : ${JSON.stringify(suspension)}`);
  const invoice = await unpaidInvoice();
  journey.cancellationOn = plusDays(on, 10);
  check(
    invoice.dunning?.stage === 'SUSPENDED' && invoice.dunning.suspendedOn === on && invoice.dunning.cancellationOn === journey.cancellationOn,
    `procédure : ${JSON.stringify(invoice.dunning)}`,
  );
});

await step('adm : passe à la date de résiliation ; contrat CANCELLED, transaction CANCELLATION NON_PAYMENT, échéances 3 et 4 annulées', async () => {
  const on = journey.cancellationOn;
  const result = await sweep(on);
  check(result.cancelled === 1, `bilan : ${JSON.stringify(result)}`);
  const coverage = await read(`${unpaidPath()}/coverage?on=${on}`);
  check(coverage.status === 'CANCELLED', `couverture le ${on} : ${coverage.status}`);
  const history = await read(`${unpaidPath()}/transactions`);
  const types = history.items.map((transaction) => transaction.type).join(', ');
  check(types === 'NEW_BUSINESS, SUSPENSION, CANCELLATION', `transactions : ${types}`);
  const cancellation = history.items.find((transaction) => transaction.type === 'CANCELLATION');
  check(cancellation.reason === 'NON_PAYMENT' && cancellation.effectiveOn === on, `transaction : ${JSON.stringify(cancellation)}`);
  const policy = await read(unpaidPath());
  const states = invoiceStates(policy);
  check(states === '1/4 PAID, 2/4 ISSUED, 3/4 CANCELLED, 4/4 CANCELLED', `quittances : ${states}`);
  const invoice = policy.invoices.find((item) => item.id === journey.due2.id);
  check(invoice.dunning?.stage === 'CANCELLED' && invoice.dunning.outcome === 'POLICY_ENDED', `procédure : ${JSON.stringify(invoice.dunning)}`);
  const task = await read(`/api/v1/tasks/${journey.followUp.id}`);
  check(task.status === 'COMPLETED' && task.outcome === 'POLICY_ENDED', `tâche d’appel : ${JSON.stringify(task)}`);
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
