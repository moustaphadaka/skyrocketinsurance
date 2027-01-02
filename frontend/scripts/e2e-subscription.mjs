// Parcours des clients (§5.1) sur la pile locale réelle, dans Chromium et avec le vrai Keycloak : un agent
// (souscripteur) crée Mamadou DIALLO avec une pièce d'identité valide et le retrouve par un nom mal orthographié
// puis par son téléphone ; un courtier qui saisit le même client reçoit l'alerte de doublon, ouvre la fiche
// existante et y retire le consentement à la prospection, que l'historique garde après l'accord initial.
// Puis les devis (§5.1) : l'agent établit un devis Auto Particulier pour ce client, le tarife, compare les
// formules et l'émet (prix figé, validité) ; il le révise, change la puissance fiscale, tarife et émet la
// révision R2 ; la liste des devis montre R1 « Remplacé » et R2 « Émis ».
// Le devis se déclare par le questionnaire du produit (§5.1) : l'agent répond oui à l'antivol, la question « Marque
// et modèle de l'antivol » apparaît ; la tarification sans sa réponse est refusée sous elle, puis acceptée ; le
// devis émis montre la déclaration archivée et sa portée contractuelle.
// Enfin les règles de souscription et la remise bornée (§4.2, §3.6.3) : l'agent demande 12 % de remise, au-delà
// de sa délégation (10 %) — refus sous la question — puis 10 % ; une valeur vénale de 200 000 000 renvoie le devis
// au niveau 2, que l'agent (niveau 1) ne peut pas arbitrer ; le souscripteur du siège trouve la tâche dans sa
// corbeille, ouvre le devis et accorde le renvoi ; l'agent émet le devis.
// L'acceptation du client (§5.1, ADR-0034) : sur R2 émise, l'agent envoie le code par SMS, le lit dans la boîte de
// développement du backend (GET /dev/messages), saisit d'abord un code faux — refusé sous le champ, un essai
// compté — puis le bon : le devis passe « Accepté » et son dossier de preuve compte trois étapes, intégrité vérifiée.
// La transmission du courtier vers l'agent (§5.1 étape 9, ADR-0035) : le courtier établit son propre devis pour le
// client, le fait accepter par code et le transmet avec un message ; l'agent trouve « Dossier transmis » dans sa
// corbeille et demande un complément ; le courtier trouve « Complément demandé » dans la sienne et le fournit ;
// l'agent prend le dossier en charge et le courtier voit le devis « Prêt à émettre ».
// Le paiement Orange Money (§5.4, ADR-0036), par le simulateur du profil dev : l'agent fait le contrôle final de
// R2 ; sur le devis du courtier, il demande le paiement au téléphone du client ; le client refuse (échec simulé par
// POST /dev/payments/{référence}/failure) et le motif s'affiche sans recharger ; une nouvelle demande est confirmée
// par le simulateur : « Paiement confirmé » avec la transaction ; le courtier voit le paiement confirmé.
// Hors ligne (ADR-0037) : sur R2, l'agent déclare un chèque ; adm trouve « Paiement à valider » dans sa corbeille et
// le rejette (« Chèque sans provision ») ; l'agent ouvre sa caisse avec un fonds, encaisse R2 en espèces (reçu
// REC-…) et clôture avec un écart justifié ; adm trouve « Clôture de caisse » et l'approuve.
// Pièces du dossier (ADR-0012, spécimens de frontend/scripts/fixtures/specimens lus par l'adaptateur du profil dev) :
// les trois pièces d'Auto Particulier sont « À fournir » et l'émission est désactivée ; une pièce d'identité expirée
// est « Refusée » avec sa date ; la valide et le permis B sont « Validée » ; la carte grise au nom de l'épouse, dont le
// VIN est mal lu (un O pour un 0), est « À vérifier ». Console de revue (ADR-0040) : l'agent trouve « Pièce à vérifier »
// dans sa corbeille, ouvre la pièce dans la console (image et zones des champs), corrige le VIN, vérifie les contrôles
// rejoués et valide avec un motif ; la souscription montre la carte grise « Validée » avec le VIN corrigé et
// l'émission s'active ; dans la file d'audit (politique de dev : 100 %), il confirme la validation automatique de la
// pièce d'identité avec un motif.
// Émission (ADR-0038) : l'agent émet le contrat de R2 payé, télécharge ses conditions particulières ; le courtier lit
// le contrat sans pouvoir émettre. Attestation (ADR-0039) : la plaque RC-4521-AB saisie au questionnaire figure sur
// l'attestation du contrat ; sa page de vérification s'ouvre sans connexion (état, plaque, assureur, jamais le nom du
// client), une signature modifiée donne « Attestation introuvable » ; adm annule l'attestation avec un motif et la page
// publique affiche aussitôt « Attestation annulée ».
// Espace client (ADR-0042), avant l'annulation : Mamadou ouvre l'espace client de SKYROCKET, saisit son téléphone, lit
// le code dans la boîte de développement, fait confiance à l'appareil, voit son contrat et son attestation « Valide »,
// télécharge ses conditions particulières ; une nouvelle page rouvre la session sans code ; la déconnexion oublie
// l'appareil et la page suivante redemande un code.
// Avenant (ADR-0046) : enfin, l'agent change l'immatriculation depuis la page du contrat (« Modifier le contrat »,
// réponse préremplie, simulation qui annonce une nouvelle attestation, confirmation) : une nouvelle attestation à la
// nouvelle plaque remplace l'ancienne et l'historique montre l'avenant avec son changement.
// Renouvellement (ADR-0047) : la fenêtre de renouvellement du profil dev (400 jours) est ouverte ; l'agent prépare le
// renouvellement depuis la page du contrat (conditions de vente préremplies, simulation : terme 2, période suivante,
// tacite reconduction, primes TTC des deux termes) et le propose : la section dit « Proposée » avec la période et la
// prime du terme, l'échéance du terme 2 apparaît aux quittances et le contrat figure au portefeuille « À renouveler ».
// Commissions (ADR-0050) : dès l'émission, la page du contrat montre la commission de l'Agence générale de Kaloum
// (agent général, règle « à l'émission » de sa délégation) acquise le jour même ; la page « Commissions » de l'agent
// montre le bordereau du mois avec le numéro du contrat et un total non nul.
//
// Prérequis : pile remise à zéro (le client est créé une seule fois), PostgreSQL et Keycloak
// (infra/docker-compose), backend en profil dev sur le port 8080, builds de production
// (pnpm nx run-many -t build). Le script sert lui-même le shell (port 3000), la souscription (port 3004), la
// corbeille (port 3003) et la console de revue (port 3005), sauf si E2E_SHELL_URL désigne un shell déjà servi ; il sert
// aussi l'espace client (port 3006), sauf si E2E_PORTAL_URL désigne un espace client déjà servi.
//
//   pnpm e2e:subscription
//   CHROMIUM_EXECUTABLE=/chemin/vers/chromium pnpm e2e:subscription
//
// Sortie : une ligne ✔ ou ✘ par étape ; code de sortie non nul au premier échec.
import { readFile } from 'node:fs/promises';
import { chromium } from 'playwright';
import { dists, docaiReviewOrigin, openInbox, requireBuilds, serve, stop, subscriptionOrigin, tasksOrigin } from './browser-support.mjs';

const PASSWORD = process.env.E2E_PASSWORD ?? 'skyrocket';
const TIMEOUT = Number(process.env.E2E_TIMEOUT ?? 20000);
const CLIENT = 'Mamadou DIALLO';
const MARKETING = 'Communications commerciales';
const PRODUCT = 'Auto Particulier Guinée (0.1)';
const DISCOUNT = 'Remise commerciale (%)';
const LOCK_BRAND = 'Marque et modèle de l’antivol';
const PLATE_LABEL = 'Immatriculation (facultatif)';
const PLATE = 'RC-4521-AB';
const API_URL = process.env.E2E_API_URL ?? 'http://localhost:8080';
const CLIENT_PHONE = '+224622123456';
const DOCUMENTS = 'Pièces du dossier';
const IDENTITY = "Pièce d'identité";
const LICENCE = 'Permis de conduire';
const REGISTRATION = 'Carte grise';
const MISREAD_VIN = 'VF1RFBOOX56123456';
const VIN = 'VF1RFB00X56123456';
const SPECIMENS = new URL('./fixtures/specimens/', import.meta.url).pathname;

const servers = [];
let shellUrl = process.env.E2E_SHELL_URL;
if (!shellUrl) {
  requireBuilds();
  servers.push(await serve(dists.shell, 3000));
  servers.push(await serve(dists.subscription, Number(new URL(subscriptionOrigin()).port)));
  servers.push(await serve(dists.tasks, Number(new URL(tasksOrigin()).port)));
  servers.push(await serve(dists.docaiReview, Number(new URL(docaiReviewOrigin()).port)));
  shellUrl = 'http://localhost:3000';
}
let portalUrl = process.env.E2E_PORTAL_URL;
if (!portalUrl) {
  servers.push(await serve(dists.customerPortal, 3006));
  portalUrl = 'http://localhost:3006';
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
    // Première ligne et journal d'appel de Playwright : l'élément attendu y est nommé.
    const lines = String(error?.message ?? error).split('\n').filter((line) => line.trim() !== '');
    console.log(`    ${lines.slice(0, 4).join('\n    ')}`);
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

async function expectText(locator, expected, what) {
  const text = ((await locator.textContent()) ?? '').replace(/\s/g, ' ');
  for (const fragment of expected) {
    if (!text.includes(fragment)) {
      throw new Error(`${what} : « ${fragment} » absent de « ${text.trim().slice(0, 200)} »`);
    }
  }
}

/**
 * Saisit l'identité et le téléphone principal de Mamadou Diallo, avec le consentement au traitement des données et
 * au traitement automatisé des pièces.
 */
async function fillDiallo(page) {
  await page.getByRole('heading', { level: 1, name: 'Nouveau client' }).waitFor();
  await page.getByLabel('Prénom', { exact: true }).fill('Mamadou');
  await page.getByLabel('Nom', { exact: true }).fill('Diallo');
  await page.getByLabel('Téléphone 1', { exact: true }).fill('622 12 34 56');
  await page.getByLabel('Traitement des données personnelles (obligatoire)').check();
  await page.getByLabel('Traitement automatisé des pièces').check();
}

/** Ligne de la pièce `label` dans la section « Pièces du dossier » du devis affiché. */
function pieceRow(page, label) {
  return page
    .getByRole('region', { name: DOCUMENTS })
    .getByRole('listitem')
    .filter({ has: page.locator('strong', { hasText: label }) });
}

/** Envoie le spécimen `file` comme pièce `label`, attend son état `status` et vérifie les textes `expected`. */
async function sendPiece(page, label, file, status, expected) {
  const row = pieceRow(page, label);
  await row.getByLabel(`Envoyer la pièce : ${label}`).setInputFiles(`${SPECIMENS}${file}`);
  await row.getByText(status, { exact: true }).waitFor();
  await expectText(row, expected, `pièce ${label}`);
}

/** Cherche un texte depuis la recherche des clients et rend la ligne du client attendu. */
async function search(page, text) {
  await page.getByLabel('Rechercher un client (nom, téléphone, pièce)').fill(text);
  await page.getByRole('button', { name: 'Rechercher', exact: true }).click();
  const row = page.getByRole('table', { name: 'Clients trouvés' }).getByRole('row').filter({ hasText: CLIENT });
  await row.waitFor();
  return row;
}

/** Attend la page d'un devis et rend sa référence (« DEV-2026-000001 R1 »). */
async function quoteHeading(page, revision) {
  const heading = page.getByRole('heading', { level: 1, name: new RegExp(`^Devis DEV-\\d{4}-\\d{6} R${revision}$`) });
  await heading.waitFor();
  return ((await heading.textContent()) ?? '').trim().replace(/^Devis /, '');
}

/** Répond oui ou non à une question du questionnaire. */
async function yesNo(page, question, value) {
  await page.getByRole('group', { name: question, exact: true }).getByRole('radio', { name: value ? 'Oui' : 'Non' }).check();
}

/**
 * Répond au questionnaire d'Auto Particulier : usage privé, sans souhait de couverture vol ; plaque `plate` si
 * donnée ; 7 CV, essence, 5 000 000 GNF, antivol selon `antivol` ; Conakry, sans transport rémunéré ; remise
 * `discount` ; paiement annuel.
 */
async function answerQuestionnaire(page, { antivol = false, discount = '0', plate } = {}) {
  await page.getByLabel('Usage du véhicule').selectOption('PRIVE');
  await yesNo(page, 'Souhaitez-vous être couvert contre le vol ?', false);
  if (plate) {
    await page.getByLabel(PLATE_LABEL).fill(plate);
  }
  await page.getByLabel('Puissance fiscale').fill('7');
  await page.getByLabel('Énergie').selectOption('ESSENCE');
  await page.getByLabel('Valeur vénale').fill('5 000 000');
  await yesNo(page, 'Antivol agréé', antivol);
  await page.getByLabel('Zone de circulation').selectOption('CONAKRY');
  await yesNo(page, 'Le véhicule transporte-t-il des personnes contre rémunération ?', false);
  await page.getByLabel(DISCOUNT).fill(discount);
  await page.getByLabel('Fractionnement').selectOption('ANNUEL');
}

/** Texte des éléments qui décrivent un champ (aide, bornes, erreur), par son aria-describedby. */
async function describedText(page, field) {
  const ids = ((await field.getAttribute('aria-describedby')) ?? '').split(/\s+/).filter(Boolean);
  const texts = [];
  for (const id of ids) {
    texts.push((await page.locator(`[id="${id}"]`).textContent()) ?? '');
  }
  return texts.join(' ');
}

/** Dernier code d'acceptation envoyé à `recipient`, lu dans la boîte de développement du backend. */
async function lastCode(recipient) {
  const response = await fetch(`${API_URL}/dev/messages?recipient=${encodeURIComponent(recipient)}`);
  if (!response.ok) {
    throw new Error(`boîte de développement : HTTP ${response.status}`);
  }
  const [latest] = await response.json();
  const code = /code (\d{6})/.exec(latest?.text ?? '')?.[1];
  if (!code) {
    throw new Error(`aucun code dans le dernier message : « ${latest?.text ?? '(aucun)'} »`);
  }
  return code;
}

/** Codes de connexion à l'espace client envoyés à `recipient`, du plus récent au plus ancien (boîte de développement). */
async function portalCodes(recipient) {
  const response = await fetch(`${API_URL}/dev/messages?recipient=${encodeURIComponent(recipient)}`);
  if (!response.ok) {
    throw new Error(`boîte de développement : HTTP ${response.status}`);
  }
  return (await response.json())
    .map((message) => /code (\d{6}) pour vous connecter/.exec(message?.text ?? '')?.[1])
    .filter(Boolean);
}

/** Attend un nouveau code de connexion (l'envoi passe par la file d'envoi, en arrière-plan). */
async function nextPortalCode(recipient, known) {
  const deadline = Date.now() + TIMEOUT;
  while (Date.now() < deadline) {
    const codes = await portalCodes(recipient);
    if (codes.length > known) {
      return codes[0];
    }
    await new Promise((resolve) => setTimeout(resolve, 500));
  }
  throw new Error(`aucun code de connexion reçu au ${recipient}`);
}

/** Référence PAI-… de la demande de paiement la plus récente, lue dans le panneau. */
async function paymentReference(panel) {
  const sent = (await panel.getByText(/^Demande PAI-/).first().textContent()) ?? '';
  const reference = /^Demande (PAI-[0-9A-Z]{10}) /.exec(sent)?.[1];
  if (!reference) {
    throw new Error(`référence de paiement illisible : « ${sent} »`);
  }
  return reference;
}

/** Joue le client sur le simulateur d'Orange Money : `action` est « confirmation » ou « failure?reason=… ». */
async function simulate(reference, action) {
  const response = await fetch(`${API_URL}/dev/payments/${reference}/${action}`, { method: 'POST' });
  if (!response.ok) {
    throw new Error(`simulateur : HTTP ${response.status} pour ${reference}`);
  }
}

/** État affiché sous l'en-tête du devis. */
async function expectStatus(page, expected) {
  const status = page.locator('.subscription-quote-status');
  await status.getByText(expected, { exact: true }).waitFor();
  return status;
}

const sessions = [];
let page;
try {
  await step('agent ouvre Souscription depuis le shell et arrive sur la recherche des clients', async () => {
    const session = await signIn('agent', '/');
    sessions.push(session);
    page = session.page;
    await page.getByRole('navigation', { name: 'Modules' }).getByRole('link', { name: 'Souscription' }).click();
    await page.waitForURL((url) => url.pathname === '/souscription/clients');
    await page.getByRole('heading', { level: 1, name: 'Clients' }).waitFor();
  });

  await step(`agent crée ${CLIENT} avec une CNI guinéenne valide : la fiche montre KYC « Identifié »`, async () => {
    await page.getByRole('link', { name: 'Nouveau client' }).click();
    await fillDiallo(page);
    await page.getByLabel('Date de naissance (facultative)').fill('1985-03-12');
    await page.getByLabel('Sexe (facultatif)').selectOption('M');
    await page.getByLabel('Joignable par WhatsApp (téléphone 1)').check();
    await page.getByRole('button', { name: 'Ajouter une pièce' }).click();
    await page.getByLabel('Numéro (pièce 1)').fill('GN-1985-0312');
    await page.getByLabel('Valable jusqu’au (pièce 1)').fill('2030-03-12');
    await page.getByLabel('Division administrative').fill('GN-C-KAL');
    await page.getByLabel('Adresse (quartier, repère)').fill('Quartier Almamya');
    await page.getByLabel(MARKETING).check();
    await page.getByRole('button', { name: 'Créer le client' }).click();
    await page.getByRole('heading', { level: 1, name: CLIENT }).waitFor();
    await expectText(page.getByRole('region', { name: 'Connaissance du client' }), ['Identifié'], 'KYC');
    await expectText(page.getByRole('region', { name: 'Contacts' }), ['+224 622 12 34 56', 'WhatsApp'], 'contacts');
    await expectText(page.getByRole('region', { name: 'Pièces d’identité' }), ['Carte d’identité', 'GN19850312'], 'pièces');
  });

  await step('agent cherche « Mamadou Dialo » : le client sort par nom approché', async () => {
    await page.getByRole('link', { name: 'Retour à la recherche' }).click();
    const row = await search(page, 'Mamadou Dialo');
    await expectText(row, ['+224 622 12 34 56', '12 mars 1985', 'Identifié', 'nom approché'], 'résultat');
  });

  await step('agent cherche « 622 12 34 56 » : le client sort par son téléphone', async () => {
    const row = await search(page, '622 12 34 56');
    await expectText(row, ['téléphone'], 'résultat');
  });

  await step('courtier saisit le même client : l’alerte de doublon cite la fiche existante', async () => {
    const session = await signIn('courtier', '/souscription/clients/nouveau');
    sessions.push(session);
    page = session.page;
    await fillDiallo(page);
    await page.getByRole('button', { name: 'Créer le client' }).click();
    const alert = page.getByRole('alert').filter({ hasText: 'Ce client existe peut-être déjà' });
    await alert.waitFor();
    await expectText(alert, [CLIENT, '+224 622 12 34 56', 'téléphone'], 'alerte de doublon');
  });

  await step('courtier ouvre la fiche existante depuis l’alerte', async () => {
    await page.getByRole('link', { name: `Ouvrir la fiche de ${CLIENT}` }).click();
    await page.getByRole('heading', { level: 1, name: CLIENT }).waitFor();
    await page.waitForURL((url) => /^\/souscription\/clients\/[0-9a-f-]{36}$/.test(url.pathname));
  });

  await step('courtier retire le consentement à la prospection : l’historique montre l’accord puis le retrait', async () => {
    const current = page.getByRole('table', { name: 'Consentements en vigueur' }).getByRole('row').filter({ hasText: MARKETING });
    await expectText(current, ['Accordé'], 'consentement en vigueur');
    await current.getByRole('button', { name: 'Retirer' }).click();
    await page.getByRole('status').filter({ hasText: 'Consentement enregistré.' }).waitFor();
    await expectText(current, ['Refusé'], 'consentement en vigueur');
    const history = page.getByRole('table', { name: 'Historique des consentements' }).getByRole('row').filter({ hasText: MARKETING });
    if ((await history.count()) !== 2) {
      throw new Error(`historique : ${await history.count()} ligne(s) « ${MARKETING} » au lieu de 2`);
    }
    await expectText(history.nth(0), ['Accordé', 'agent'], 'historique, accord');
    await expectText(history.nth(1), ['Refusé', 'courtier'], 'historique, retrait');
  });

  let agent;
  let r1;
  await step(`agent ouvre la fiche de ${CLIENT} et crée un devis ${PRODUCT}`, async () => {
    agent = sessions[0].page;
    const row = await search(agent, '622 12 34 56');
    await row.getByRole('link', { name: CLIENT }).click();
    await agent.getByRole('heading', { level: 1, name: CLIENT }).waitFor();
    await agent.getByRole('link', { name: 'Nouveau devis' }).click();
    await agent.getByRole('heading', { level: 1, name: 'Nouveau devis' }).waitFor();
    await agent.getByLabel('Produit').selectOption({ label: PRODUCT });
    await agent.getByLabel('Formule').selectOption({ label: 'Tiers' });
    await agent.getByRole('group', { name: 'Votre besoin', exact: true }).waitFor();
    if ((await agent.getByLabel(LOCK_BRAND).count()) !== 0) {
      throw new Error(`« ${LOCK_BRAND} » posée avant la réponse à l’antivol`);
    }
    await answerQuestionnaire(agent, { antivol: true, plate: PLATE });
    await agent.getByLabel(LOCK_BRAND).waitFor();
    await agent.getByRole('button', { name: 'Enregistrer' }).click();
    r1 = await quoteHeading(agent, 1);
    await expectStatus(agent, 'Brouillon');
  });

  await step('agent tarife sans la marque de l’antivol : refus sous la question ; avec elle, le devis est tarifé', async () => {
    await agent.getByRole('button', { name: 'Tarifer' }).click();
    await agent.locator('.questionnaire-field-error').filter({ hasText: 'Champ obligatoire.' }).waitFor();
    const brand = agent.getByLabel(LOCK_BRAND);
    const described = await describedText(agent, brand);
    if (!described.includes('Champ obligatoire.')) {
      throw new Error(`erreur absente sous « ${LOCK_BRAND} » : « ${described} »`);
    }
    await expectStatus(agent, 'Brouillon');
    await brand.fill('Kryptos K2');
    await agent.getByRole('button', { name: 'Tarifer' }).click();
    await expectStatus(agent, 'Tarifé');
  });

  await step('le prix montre la prime TTC et l’échéancier ; la comparaison montre chaque formule', async () => {
    await expectText(agent.getByRole('region', { name: 'Prix du devis' }), ['Responsabilité civile', 'Prime TTC', 'Échéancier'], 'prix');
    await agent.getByRole('button', { name: 'Comparer les formules' }).click();
    const comparison = agent.getByRole('region', { name: 'Comparaison des formules' });
    await comparison.waitFor();
    await expectText(comparison, ['Tiers', 'Formule du devis', 'Tiers Plus', 'Tous Risques'], 'comparaison');
  });

  await step('agent émet : la référence R1 et la date de validité s’affichent ; la saisie est figée', async () => {
    await agent.getByRole('button', { name: 'Émettre le devis' }).click();
    const status = await expectStatus(agent, 'Émis');
    await expectText(status, ['Valable jusqu’au'], 'validité');
    await agent.getByRole('region', { name: 'Saisie' }).waitFor();
    if ((await agent.getByRole('button', { name: 'Enregistrer' }).count()) !== 0) {
      throw new Error('un devis émis reste modifiable');
    }
    await expectText(agent.getByRole('region', { name: 'Historique' }), ['Création', 'Tarification', 'Émission'], 'historique');
    await expectText(
      agent.getByRole('region', { name: 'Déclaration' }),
      ['Déclarée le', 'Analyse du besoin', 'Usage privé', 'Déclaration du risque', LOCK_BRAND, 'Kryptos K2', 'Portée contractuelle'],
      'déclaration',
    );
  });

  await step('agent révise : la révision R2 s’ouvre en brouillon et R1 est remplacée', async () => {
    await agent.getByRole('button', { name: 'Réviser' }).click();
    await quoteHeading(agent, 2);
    await expectStatus(agent, 'Brouillon');
    const previous = agent.getByRole('region', { name: 'Révisions' }).getByRole('row').filter({ hasText: r1 });
    await previous.getByText('Remplacé').waitFor();
  });

  await step('agent passe à 9 CV, tarife et émet R2 ; la liste des devis montre R1 « Remplacé » et R2 « Émis »', async () => {
    await agent.getByLabel('Puissance fiscale').fill('9');
    await agent.getByRole('button', { name: 'Tarifer' }).click();
    await expectStatus(agent, 'Tarifé');
    await agent.getByRole('button', { name: 'Émettre le devis' }).click();
    await expectStatus(agent, 'Émis');
    await agent.getByRole('navigation', { name: 'Souscription' }).getByRole('link', { name: 'Devis' }).click();
    const table = agent.getByRole('table', { name: 'Devis' });
    const r2 = r1.replace(/R1$/, 'R2');
    await table.getByRole('row').filter({ hasText: r2 }).getByText('Émis').waitFor();
    await expectText(table.getByRole('row').filter({ hasText: r1 }), ['Remplacé', CLIENT], 'liste, R1');
  });

  let code;
  await step('agent demande l’acceptation de R2 par SMS : le code part au +224 622 12 34 56', async () => {
    const r2 = r1.replace(/R1$/, 'R2');
    await agent.getByRole('table', { name: 'Devis' }).getByRole('link', { name: r2 }).click();
    await agent.getByRole('heading', { level: 1, name: `Devis ${r2}` }).waitFor();
    const panel = agent.getByRole('region', { name: 'Acceptation du client' });
    await panel.getByRole('radio', { name: 'SMS' }).check();
    await panel.getByRole('button', { name: 'Envoyer le code' }).click();
    await panel.getByText(/^Code envoyé par SMS au \+224 622 12 34 56 à /).waitFor();
    code = await lastCode(CLIENT_PHONE);
  });

  await step('un code faux est refusé sous le champ ; un essai est compté', async () => {
    const panel = agent.getByRole('region', { name: 'Acceptation du client' });
    const wrong = String((Number(code) + 1) % 1000000).padStart(6, '0');
    await panel.getByLabel('Code reçu par le client').fill(wrong);
    await panel.getByRole('button', { name: 'Valider l’acceptation' }).click();
    await panel.getByText('Code incorrect : encore 4 essais.').waitFor();
    await expectStatus(agent, 'Émis');
  });

  await step('le bon code accepte le devis ; le dossier de preuve compte trois étapes, intégrité vérifiée', async () => {
    const panel = agent.getByRole('region', { name: 'Acceptation du client' });
    await panel.getByLabel('Code reçu par le client').fill(code);
    await panel.getByRole('button', { name: 'Valider l’acceptation' }).click();
    await expectStatus(agent, 'Accepté');
    await panel.getByText(/par code envoyé par SMS au \+224 622 12 34 56, saisi par agent\.$/).waitFor();
    const file = agent.getByRole('region', { name: 'Dossier de preuve' });
    await file.getByText('Intégrité vérifiée').waitFor();
    const steps = file.getByRole('listitem', { name: /^Étape/ });
    const names = await steps.getByRole('heading').allTextContents();
    if (names.join(' / ') !== 'Documents présentés / Code envoyé / Consentement donné') {
      throw new Error(`étapes du dossier : ${names.join(' / ')}`);
    }
    await agent.getByRole('region', { name: 'Historique' }).getByText('Acceptation du client').waitFor();
  });

  let partyPath;
  await step('la fiche du client montre le code par SMS et le devis émis par WhatsApp ; agent passe le client au SMS', async () => {
    const quoteUrl = agent.url();
    await agent.getByRole('link', { name: 'Retour à la fiche du client' }).click();
    await agent.getByRole('heading', { level: 1, name: CLIENT }).waitFor();
    partyPath = new URL(agent.url()).pathname;
    await expectText(agent.getByRole('region', { name: 'Identité', exact: true }), ['Canal préféré', 'WhatsApp'], 'canal préféré');
    const sent = agent.getByRole('region', { name: 'Messages envoyés' });
    const issued = sent.getByRole('row').filter({ hasText: 'Devis émis' }).first();
    await issued.waitFor();
    await expectText(issued, ['WhatsApp', '•••••••••3456', 'SkyRocket : votre devis'], 'message du devis émis');
    const code = sent.getByRole('row').filter({ hasText: 'Code d’acceptation du devis' }).first();
    await expectText(code, ['SMS', 'Texte masqué après l’envoi'], 'message du code d’acceptation');
    await agent.getByRole('link', { name: 'Modifier', exact: true }).click();
    await agent.getByRole('group', { name: 'Canal préféré des messages' }).getByLabel('SMS').check();
    await agent.getByRole('button', { name: 'Enregistrer', exact: true }).click();
    // Le titre du formulaire (« Modifier Mamadou DIALLO ») contient aussi le nom : on attend le retour sur la fiche.
    await agent.waitForURL((url) => url.pathname === partyPath);
    await expectText(agent.getByRole('region', { name: 'Identité', exact: true }), ['Canal préféré', 'SMS'], 'canal préféré modifié');
    await agent.goto(quoteUrl);
    await quoteHeading(agent, 2);
  });

  let r2Path;
  await step('agent fait le contrôle final de R2 : le devis est « Prêt à émettre » ; le paiement se propose', async () => {
    r2Path = new URL(agent.url()).pathname;
    await agent.getByRole('button', { name: 'Contrôle final' }).click();
    await expectStatus(agent, 'Prêt à émettre');
    await agent.getByRole('region', { name: 'Historique' }).getByText('Contrôle final').waitFor();
    await agent.getByRole('region', { name: 'Paiement' }).getByRole('button', { name: 'Demander le paiement' }).waitFor();
  });

  let referred;
  await step('agent demande 12 % de remise : refus sous la question (sa délégation : 10 %) ; 10 % passe', async () => {
    await agent.getByRole('navigation', { name: 'Souscription' }).getByRole('link', { name: 'Clients' }).click();
    await agent.getByRole('heading', { level: 1, name: 'Clients' }).waitFor();
    const row = await search(agent, '622 12 34 56');
    await row.getByRole('link', { name: CLIENT }).click();
    await agent.getByRole('heading', { level: 1, name: CLIENT }).waitFor();
    await agent.getByRole('link', { name: 'Nouveau devis' }).click();
    await agent.getByRole('heading', { level: 1, name: 'Nouveau devis' }).waitFor();
    await agent.getByLabel('Produit').selectOption({ label: PRODUCT });
    await agent.getByLabel('Formule').selectOption({ label: 'Tiers' });
    await answerQuestionnaire(agent, { discount: '-12' });
    await agent.getByRole('button', { name: 'Enregistrer' }).click();
    referred = await quoteHeading(agent, 1);
    await agent.getByRole('button', { name: 'Tarifer' }).click();
    const field = agent.getByLabel(DISCOUNT);
    await agent.locator('.questionnaire-field-error').filter({ hasText: 'Remise de 12 % refusée' }).waitFor();
    const described = await describedText(agent, field);
    for (const fragment of ['Remise de 12 % refusée', 'AG-KALOUM']) {
      if (!described.includes(fragment)) {
        throw new Error(`erreur de remise : « ${fragment} » absent de « ${described} »`);
      }
    }
    await expectStatus(agent, 'Brouillon');
    await field.fill('-10');
    await agent.getByRole('button', { name: 'Tarifer' }).click();
    await expectStatus(agent, 'Tarifé');
  });

  await step('agent déclare 200 000 000 de valeur vénale : renvoi au niveau 2, sans « Accorder le renvoi » pour lui', async () => {
    await agent.getByLabel('Valeur vénale').fill('200 000 000');
    await agent.getByRole('button', { name: 'Tarifer' }).click();
    await expectStatus(agent, 'Renvoyé');
    await agent.getByText('Renvoyé au niveau 2 : en attente d’arbitrage.').waitFor();
    await expectText(
      agent.getByRole('table', { name: 'Règles de souscription' }),
      ['Renvoi niveau 2', 'Valeur vénale supérieure à 150 000 000 GNF', 'Avertissement', 'sans antivol agréé'],
      'règles',
    );
    for (const name of ['Accorder le renvoi', 'Émettre le devis']) {
      if ((await agent.getByRole('button', { name }).count()) !== 0) {
        throw new Error(`« ${name} » offert à l'agent sur un devis renvoyé au niveau 2`);
      }
    }
  });

  await step('souscripteur trouve le renvoi dans sa corbeille, ouvre le devis et l’accorde avec un commentaire', async () => {
    const session = await signIn('souscripteur', '/taches');
    sessions.push(session);
    const arbitrator = session.page;
    const title = `Renvoi du devis ${referred} (niveau 2)`;
    const row = (await openInbox(arbitrator)).getByRole('row').filter({ hasText: title });
    await row.waitFor();
    await row.getByRole('link', { name: title }).click();
    await quoteHeading(arbitrator, 1);
    const decision = arbitrator.getByRole('region', { name: 'Arbitrage du renvoi' });
    await decision.getByLabel('Commentaire').fill('Véhicule expertisé, valeur justifiée.');
    await decision.getByRole('button', { name: 'Accorder le renvoi' }).click();
    await expectStatus(arbitrator, 'Tarifé');
    await arbitrator.getByText(/^Renvoi de niveau 2 accordé par souscripteur le /).waitFor();
    await arbitrator.getByText('Commentaire : Véhicule expertisé, valeur justifiée.').waitFor();
  });

  await step('agent émet le devis arbitré ; l’historique montre le renvoi puis l’accord', async () => {
    await agent.reload();
    await quoteHeading(agent, 1);
    await expectStatus(agent, 'Tarifé');
    await agent.getByRole('button', { name: 'Émettre le devis' }).click();
    await expectStatus(agent, 'Émis');
    await expectText(
      agent.getByRole('region', { name: 'Historique' }),
      ['Renvoi pour arbitrage', 'Renvoi accordé', 'souscripteur', 'Émission'],
      'historique',
    );
  });

  let broker;
  let brokered;
  await step('courtier établit son devis pour le client, le tarife, l’émet et le fait accepter par code', async () => {
    broker = sessions[1].page;
    await broker.getByRole('navigation', { name: 'Souscription' }).getByRole('link', { name: 'Clients' }).click();
    await broker.getByRole('heading', { level: 1, name: 'Clients' }).waitFor();
    const row = await search(broker, '622 12 34 56');
    await row.getByRole('link', { name: CLIENT }).click();
    await broker.getByRole('heading', { level: 1, name: CLIENT }).waitFor();
    await broker.getByRole('link', { name: 'Nouveau devis' }).click();
    await broker.getByRole('heading', { level: 1, name: 'Nouveau devis' }).waitFor();
    await broker.getByLabel('Produit').selectOption({ label: PRODUCT });
    await broker.getByLabel('Formule').selectOption({ label: 'Tiers' });
    await answerQuestionnaire(broker);
    await broker.getByRole('button', { name: 'Enregistrer' }).click();
    brokered = await quoteHeading(broker, 1);
    await broker.getByRole('button', { name: 'Tarifer' }).click();
    await expectStatus(broker, 'Tarifé');
    await broker.getByRole('button', { name: 'Émettre le devis' }).click();
    await expectStatus(broker, 'Émis');
    const acceptance = broker.getByRole('region', { name: 'Acceptation du client' });
    await acceptance.getByRole('radio', { name: 'SMS' }).check();
    await acceptance.getByRole('button', { name: 'Envoyer le code' }).click();
    await acceptance.getByText(/^Code envoyé par SMS au \+224 622 12 34 56 à /).waitFor();
    await acceptance.getByLabel('Code reçu par le client').fill(await lastCode(CLIENT_PHONE));
    await acceptance.getByRole('button', { name: 'Valider l’acceptation' }).click();
    await expectStatus(broker, 'Accepté');
  });

  await step('courtier transmet le devis accepté à un agent avec un message : le devis est « Transmis »', async () => {
    const panel = broker.getByRole('region', { name: 'Transmission' });
    await panel.getByLabel('Message pour l’agent').fill('Client pressé : départ jeudi.');
    await panel.getByRole('button', { name: 'Transmettre à un agent' }).click();
    await expectStatus(broker, 'Transmis');
    await panel.getByText(/^Transmis le .+ par courtier\.$/).waitFor();
    await panel.getByText('Message du courtier : Client pressé : départ jeudi.').waitFor();
  });

  await step('agent trouve « Dossier transmis » dans sa corbeille, ouvre le devis et demande un complément', async () => {
    const title = `Dossier transmis : devis ${brokered} par courtier`;
    const row = (await openInbox(agent)).getByRole('row').filter({ hasText: title });
    await row.waitFor();
    await expectText(row, ['Dossier transmis'], 'tâche de transmission');
    await row.getByRole('link', { name: title }).click();
    await quoteHeading(agent, 1);
    await expectStatus(agent, 'Transmis');
    const panel = agent.getByRole('region', { name: 'Transmission' });
    await panel.getByText('Message du courtier : Client pressé : départ jeudi.').waitFor();
    await panel.getByRole('button', { name: 'Demander un complément' }).click();
    await panel.getByLabel('Complément attendu').fill('Photo de la carte grise ?');
    await panel.getByRole('button', { name: 'Envoyer la demande' }).click();
    await panel.getByText(/^Complément demandé par agent le .+ : Photo de la carte grise \?$/).waitFor();
    if ((await panel.getByRole('button', { name: 'Prendre en charge' }).count()) !== 0) {
      throw new Error('« Prendre en charge » offert pendant un complément attendu');
    }
  });

  await step('courtier trouve « Complément demandé » dans sa corbeille et fournit le complément', async () => {
    const title = `Complément demandé : devis ${brokered}`;
    const row = (await openInbox(broker)).getByRole('row').filter({ hasText: title });
    await row.waitFor();
    await row.getByRole('link', { name: title }).click();
    await quoteHeading(broker, 1);
    const panel = broker.getByRole('region', { name: 'Transmission' });
    await panel.getByText(/^Complément demandé par agent le .+ : Photo de la carte grise \?$/).waitFor();
    await panel.getByLabel('Complément', { exact: true }).fill('Carte grise envoyée par courriel.');
    await panel.getByRole('button', { name: 'Envoyer le complément' }).click();
    await panel.getByText(/^Complément fourni par courtier le .+ : Carte grise envoyée par courriel\.$/).waitFor();
  });

  await step('agent prend le dossier en charge : le devis est « Prêt à émettre »', async () => {
    await agent.reload();
    await quoteHeading(agent, 1);
    const panel = agent.getByRole('region', { name: 'Transmission' });
    await panel.getByText(/^Complément fourni par courtier le /).waitFor();
    await panel.getByRole('button', { name: 'Prendre en charge' }).click();
    await expectStatus(agent, 'Prêt à émettre');
    await panel.getByText(/^Pris en charge le .+ par agent : le devis est prêt à émettre\.$/).waitFor();
  });

  await step('courtier voit son devis « Prêt à émettre » ; l’historique trace chaque échange', async () => {
    await broker.reload();
    await quoteHeading(broker, 1);
    await expectStatus(broker, 'Prêt à émettre');
    await expectText(
      broker.getByRole('region', { name: 'Historique' }),
      ['Acceptation du client', 'Transmission à un agent', 'Complément demandé', 'Complément fourni', 'Prise en charge'],
      'historique',
    );
  });

  let firstPayment;
  await step('agent demande le paiement du devis du courtier au +224 622 12 34 56 : la demande attend le client', async () => {
    const panel = agent.getByRole('region', { name: 'Paiement' });
    const phone = panel.getByLabel('Téléphone Orange Money du payeur');
    await phone.waitFor();
    await expectText(
      panel,
      ['Montant à payer : ', 'Échéance 1 sur ', 'Compte marchand du distributeur : SkyRocket Guinée (OM-GN-DEV-0001)'],
      'proposition de paiement',
    );
    if ((await phone.inputValue()) !== CLIENT_PHONE) {
      throw new Error(`téléphone proposé : « ${await phone.inputValue()} »`);
    }
    await panel.getByRole('button', { name: 'Demander le paiement' }).click();
    await panel.getByText(/^En attente de la validation du client sur son téléphone/).waitFor();
    firstPayment = await paymentReference(panel);
    const received = await (await fetch(`${API_URL}/dev/payments?phone=${encodeURIComponent(CLIENT_PHONE)}`)).json();
    if (!received.some((item) => item.reference === firstPayment && item.state === 'PENDING')) {
      throw new Error(`demande ${firstPayment} absente du simulateur`);
    }
  });

  await step('le client refuse sur son téléphone (échec simulé) : le motif s’affiche sans recharger la page', async () => {
    await simulate(firstPayment, 'failure?reason=Solde%20insuffisant');
    const panel = agent.getByRole('region', { name: 'Paiement' });
    await panel.getByText(/^Paiement refusé le .+ : Solde insuffisant$/).waitFor();
    await panel.getByRole('button', { name: 'Envoyer une nouvelle demande' }).waitFor();
  });

  await step('nouvelle demande, confirmée par le simulateur : « Paiement confirmé » avec la transaction', async () => {
    const panel = agent.getByRole('region', { name: 'Paiement' });
    await panel.getByRole('button', { name: 'Envoyer une nouvelle demande' }).click();
    await panel.getByText(/^En attente de la validation du client sur son téléphone/).waitFor();
    const second = await paymentReference(panel);
    if (second === firstPayment) {
      throw new Error('la nouvelle demande reprend la référence de la première');
    }
    await simulate(second, 'confirmation');
    await panel.getByText(/^Paiement confirmé le .+, transaction .+, encaissé sur le compte SkyRocket Guinée/).waitFor();
    await expectText(panel.getByRole('list', { name: 'Demandes précédentes' }), [firstPayment, 'Refusée'], 'demandes précédentes');
  });

  await step('courtier voit le paiement confirmé, sans rien à demander', async () => {
    await broker.reload();
    await quoteHeading(broker, 1);
    const panel = broker.getByRole('region', { name: 'Paiement' });
    await panel.getByText(/^Paiement confirmé le /).waitFor();
    if ((await panel.getByRole('button').count()) !== 0) {
      throw new Error('le courtier a des actions de paiement');
    }
  });

  await step('agent déclare un chèque sur R2 : la demande attend un administrateur autre que lui', async () => {
    await agent.goto(`${shellUrl}${r2Path}`);
    await quoteHeading(agent, 2);
    const panel = agent.getByRole('region', { name: 'Paiement' });
    await panel.getByRole('radio', { name: 'Chèque' }).check();
    await expectText(panel, ['Compte bancaire du distributeur : SkyRocket Guinée (GN-BANK-DEV-0001)'], 'compte du chèque');
    await panel.getByLabel('Numéro du chèque').fill('0012345');
    await panel.getByLabel('Banque émettrice').fill('Ecobank Guinée');
    await panel.getByRole('button', { name: 'Déclarer le chèque' }).click();
    await panel.getByText(/^Chèque n° 0012345 \(Ecobank Guinée\) déclaré le .+ par agent/).waitFor();
    await panel.getByText('En attente de la confirmation de réception par un administrateur autre que le déclarant.').waitFor();
    if ((await panel.getByRole('button', { name: 'Confirmer la réception' }).count()) !== 0) {
      throw new Error('le déclarant peut confirmer son propre chèque');
    }
  });

  let admin;
  await step('adm trouve « Paiement à valider » dans sa corbeille, ouvre R2 et rejette le chèque sans provision', async () => {
    const session = await signIn('adm', '/taches');
    sessions.push(session);
    admin = session.page;
    const r2 = r1.replace(/R1$/, 'R2');
    const row = (await openInbox(admin, 'Toutes')).getByRole('row').filter({ hasText: `devis ${r2}` }).filter({ hasText: 'Paiement à valider' });
    await row.first().waitFor();
    await row.first().getByRole('link').click();
    await quoteHeading(admin, 2);
    const panel = admin.getByRole('region', { name: 'Paiement' });
    await panel.getByRole('button', { name: 'Rejeter' }).click();
    await panel.getByLabel('Motif du rejet').fill('Chèque sans provision');
    await panel.getByRole('button', { name: 'Confirmer le rejet' }).click();
    await panel.getByText(/^Paiement rejeté le .+ : Chèque sans provision$/).waitFor();
  });

  await step('agent ouvre sa caisse avec 50 000 FG de fonds', async () => {
    await agent.getByRole('navigation', { name: 'Souscription' }).getByRole('link', { name: 'Caisse' }).click();
    const mine = agent.getByRole('region', { name: 'Ma caisse' });
    await mine.getByLabel('Fonds de caisse').fill('50 000');
    await mine.getByRole('button', { name: 'Ouvrir la caisse' }).click();
    await mine.getByText('Aucun encaissement dans cette caisse.').waitFor();
    await mine.getByText(/^Caisse ouverte depuis le /).waitFor();
  });

  let receipt;
  await step('agent encaisse R2 en espèces : reçu REC-… ; la caisse liste le reçu', async () => {
    await agent.goto(`${shellUrl}${r2Path}`);
    await quoteHeading(agent, 2);
    const panel = agent.getByRole('region', { name: 'Paiement' });
    await panel.getByText(/^Paiement rejeté le .+ : Chèque sans provision$/).waitFor();
    await panel.getByRole('radio', { name: 'Espèces' }).check();
    await panel.getByLabel('Nom du payeur (facultatif)').fill('Aïssatou Bah');
    await panel.getByRole('button', { name: 'Encaisser les espèces' }).click();
    const line = panel.getByText(/^Reçu REC-\d{4}-\d{6} : .+ encaissés en espèces le .+ par agent, payés par Aïssatou Bah\.$/);
    await line.waitFor();
    receipt = /REC-\d{4}-\d{6}/.exec((await line.textContent()) ?? '')?.[0];
    await agent.getByRole('navigation', { name: 'Souscription' }).getByRole('link', { name: 'Caisse' }).click();
    const receipts = agent.getByRole('region', { name: 'Ma caisse' }).getByRole('table', { name: 'Reçus' });
    await expectText(receipts, [receipt, 'Aïssatou Bah', r1.replace(/R1$/, 'R2')], 'reçus de la caisse');
  });

  await step('agent clôture sa caisse avec 1 000 FG de moins, écart justifié : la caisse attend l’approbation', async () => {
    const mine = agent.getByRole('region', { name: 'Ma caisse' });
    const expected = mine.locator('dt', { hasText: 'Attendu en caisse' }).locator('xpath=following-sibling::dd');
    const amount = Number(((await expected.textContent()) ?? '').replace(/\D/g, ''));
    await mine.getByLabel('Montant compté').fill(String(amount - 1000));
    await expectText(mine, ['Écart avec le montant attendu : -1 000 FG'], 'écart affiché');
    await mine.getByLabel('Justification de l’écart').fill('Billet de 1 000 rendu en trop.');
    await mine.getByLabel('Bordereau de dépôt (facultatif)').fill('BRD-DEV-0001');
    await mine.getByRole('button', { name: 'Clôturer la caisse' }).click();
    await mine.getByText(/^Caisse close le .+ : en attente d’approbation par un administrateur\.$/).waitFor();
    await expectText(agent.getByRole('table', { name: 'Mes caisses précédentes' }), ['Close, à approuver', '-1 000 FG'], 'caisses précédentes');
  });

  await step('adm trouve « Clôture de caisse » dans sa corbeille et approuve la clôture', async () => {
    const row = (await openInbox(admin, 'Toutes')).getByRole('row').filter({ hasText: 'Clôture de caisse : agent' });
    await row.first().waitFor();
    await row.first().getByRole('link').click();
    const region = admin.getByRole('region', { name: /^Caisse de agent du / });
    await expectText(region, ['Billet de 1 000 rendu en trop.', 'BRD-DEV-0001', receipt], 'caisse à approuver');
    await region.getByLabel('Commentaire (facultatif)').fill('Conforme au bordereau.');
    await region.getByRole('button', { name: 'Approuver la clôture' }).click();
    await region.getByText(/^Approuvée le .+ par adm\.$/).waitFor();
  });

  await step('R2 attend ses pièces : trois pièces « À fournir » et l’émission désactivée', async () => {
    await agent.goto(`${shellUrl}${r2Path}`);
    await quoteHeading(agent, 2);
    for (const label of [IDENTITY, LICENCE, REGISTRATION]) {
      await pieceRow(agent, label).getByText('À fournir', { exact: true }).waitFor();
    }
    const panel = agent.getByRole('region', { name: 'Émission' });
    await panel.getByText(`Pièces à valider avant l’émission : ${IDENTITY}, ${LICENCE}, ${REGISTRATION}.`).waitFor();
    if (!(await panel.getByRole('button', { name: 'Émettre le contrat' }).isDisabled())) {
      throw new Error('l’émission est possible sans les pièces');
    }
  });

  await step('agent envoie une pièce d’identité expirée : « Refusée », avec la date d’expiration', async () => {
    await sendPiece(agent, IDENTITY, 'identite-expiree.png', 'Refusée', ['a expiré le 31/05/2024']);
  });

  await step('agent envoie la pièce d’identité valide, puis le permis B : les deux sont « Validée »', async () => {
    await sendPiece(agent, IDENTITY, 'identite-valide.png', 'Validée', ['DIALLO', 'GN1234567']);
    await sendPiece(agent, LICENCE, 'permis-b.png', 'Validée', ['GN-PC-2009-118']);
  });

  await step('la carte grise au nom de l’épouse, VIN mal lu, est « À vérifier » : lecture incertaine', async () => {
    await sendPiece(agent, REGISTRATION, 'carte-grise-conjoint.png', 'À vérifier', ['Lecture incertaine (numéro de châssis)']);
  });

  await step('agent trouve « Pièce à vérifier » dans sa corbeille et ouvre la carte grise dans la console de revue', async () => {
    const panel = await openInbox(agent);
    await panel.getByRole('link', { name: /^Pièce à vérifier : Carte grise du devis / }).click();
    await agent.waitForURL((url) => /^\/revue-pieces\/devis\/[^/]+\/pieces\/[^/]+$/.test(url.pathname));
    await agent.getByRole('heading', { level: 1, name: REGISTRATION }).waitFor();
  });

  await step('la console montre l’image et la zone de chaque champ ; le VIN corrigé passe aux contrôles rejoués', async () => {
    await agent.getByRole('img', { name: REGISTRATION }).waitFor();
    const zones = agent.locator('svg.review-zones rect');
    await zones.first().waitFor({ state: 'attached' });
    if ((await zones.count()) !== 8) {
      throw new Error(`${await zones.count()} zones au lieu de 8`);
    }
    const vin = agent.getByLabel('VIN', { exact: true });
    if ((await vin.inputValue()) !== MISREAD_VIN) {
      throw new Error(`VIN lu : ${await vin.inputValue()}`);
    }
    await vin.hover();
    await agent.locator('svg.review-zones rect[data-field="vin"][data-active="true"]').waitFor({ state: 'attached' });
    await vin.fill(VIN);
    await agent.getByRole('button', { name: 'Vérifier les corrections' }).click();
    const preview = agent.getByRole('region', { name: 'Contrôles rejoués' });
    await preview.waitFor();
    await expectText(preview, ['Avec ces corrections, la pièce serait : À vérifier', 'AISSATOU BAH', 'un agent vérifiera le lien'], 'contrôles rejoués');
    await preview
      .getByRole('listitem')
      .filter({ has: agent.getByText('VIN', { exact: true }) })
      .getByText('Conforme', { exact: true })
      .waitFor();
  });

  await step('agent valide la carte grise depuis la console, motif obligatoire : la correction est retenue', async () => {
    await agent.getByRole('radio', { name: 'Valider la pièce' }).check();
    await agent.getByRole('button', { name: 'Enregistrer la décision' }).click();
    await agent.getByText('Le motif est obligatoire.').waitFor();
    await agent.getByLabel('Motif de la décision').fill('VIN relu sur la carte ; véhicule au nom de l’épouse du client.');
    await agent.getByRole('button', { name: 'Enregistrer la décision' }).click();
    await agent.getByText('Décision enregistrée.').waitFor();
    await agent.getByText(`VIN : ${MISREAD_VIN} → ${VIN}`).waitFor();
  });

  await step('la souscription montre la carte grise « Validée » avec le VIN corrigé et l’émission s’active', async () => {
    await agent.goto(`${shellUrl}${r2Path}`);
    await quoteHeading(agent, 2);
    const row = pieceRow(agent, REGISTRATION);
    await row.getByText('Validée', { exact: true }).waitFor();
    await expectText(row, [VIN, 'Motif : VIN relu sur la carte', 'par agent'], 'carte grise validée');
    const button = agent.getByRole('region', { name: 'Émission' }).getByRole('button', { name: 'Émettre le contrat' });
    for (let i = 0; i < 20 && (await button.isDisabled()); i += 1) {
      await agent.waitForTimeout(250);
    }
    if (await button.isDisabled()) {
      throw new Error('l’émission reste désactivée avec les pièces validées');
    }
  });

  await step('la file d’audit de la console liste la pièce d’identité et le permis validés automatiquement', async () => {
    await agent.getByRole('navigation', { name: 'Modules' }).getByRole('link', { name: 'Revue des pièces' }).click();
    await agent.getByRole('heading', { level: 1, name: 'Revue des pièces' }).waitFor();
    await agent.getByRole('tab', { name: 'Audit' }).click();
    const table = agent.getByRole('table', { name: 'Validations à auditer' });
    await table.waitFor();
    await expectText(table, [IDENTITY, LICENCE], 'file d’audit');
  });

  await step('agent confirme à l’audit la validation de la pièce d’identité ; elle quitte la file', async () => {
    await agent.getByRole('table', { name: 'Validations à auditer' }).getByRole('link', { name: IDENTITY }).click();
    await agent.getByRole('heading', { level: 2, name: 'Audit de la validation' }).waitFor();
    await agent.getByRole('radio', { name: 'Confirmer la validation' }).check();
    await agent.getByLabel('Motif de l’audit').fill('Photo, nom et date de naissance conformes.');
    await agent.getByRole('button', { name: 'Enregistrer l’audit' }).click();
    await agent.getByText('Audit enregistré.').waitFor();
    await agent.getByText('Validation confirmée par agent : Photo, nom et date de naissance conformes.').waitFor();
    await agent.getByRole('link', { name: /Retour à la file/ }).click();
    const table = agent.getByRole('table', { name: 'Validations à auditer' });
    await table.getByRole('link', { name: LICENCE }).waitFor();
    // La file affichée peut venir du cache le temps de son rechargement : on laisse 5 s à la pièce auditée pour partir.
    try {
      await table.getByRole('link', { name: IDENTITY }).waitFor({ state: 'detached', timeout: 5_000 });
    } catch {
      throw new Error('la pièce d’identité auditée est encore dans la file');
    }
  });

  let policyNumber;
  let policyPath;
  await step('agent émet le contrat de R2 payé en espèces : il arrive sur le contrat en vigueur, quittance payée', async () => {
    await agent.goto(`${shellUrl}${r2Path}`);
    await quoteHeading(agent, 2);
    const panel = agent.getByRole('region', { name: 'Émission' });
    await panel.getByText(/^Prime réglée : paiement PAI-\S+ de .+ confirmé le /).waitFor();
    await panel.getByRole('button', { name: 'Émettre le contrat' }).click();
    await panel.getByText(/^L’émission est définitive/).waitFor();
    await panel.getByRole('button', { name: 'Confirmer l’émission' }).click();
    const heading = agent.getByRole('heading', { level: 1, name: /^Contrat POL-\d{4}-\d{6}$/ });
    await heading.waitFor();
    policyNumber = ((await heading.textContent()) ?? '').trim().replace(/^Contrat /, '');
    await expectText(agent.locator('.subscription-policy-status'), ['En vigueur', 'par agent'], 'état du contrat');
    await expectText(agent.getByRole('region', { name: 'Période' }), ['12 mois'], 'période du contrat');
    const invoices = agent.getByRole('table', { name: 'Quittances' });
    await expectText(invoices, ['Payée', 'Espèces', '1 sur 1'], 'quittances');
    if (!/QUI-\d{4}-\d{6}/.test((await invoices.textContent()) ?? '')) {
      throw new Error('la quittance n’a pas de numéro QUI-…');
    }
    await expectText(
      agent.getByRole('region', { name: 'Documents' }),
      ['Conditions particulières', 'Quittance de prime', 'Attestation d’assurance', `${policyNumber}-conditions-particulieres.pdf`],
      'documents du contrat',
    );
    policyPath = new URL(agent.url()).pathname;
  });

  await step('la page du contrat montre la commission de l’agent général, acquise à l’émission', async () => {
    const table = agent.getByRole('table', { name: 'Commissions' });
    await table.waitFor();
    await expectText(
      table,
      ['Agence générale de Kaloum · Agent général', 'À l’émission', 'Acquise le'],
      'commissions du contrat',
    );
  });

  await step('la page « Commissions » montre le bordereau du mois de l’agent avec le contrat et un total non nul', async () => {
    await agent.getByRole('link', { name: 'Commissions', exact: true }).click();
    const statement = agent.getByRole('region', { name: /^Bordereau de commissions — / });
    await statement.waitFor();
    await expectText(
      statement,
      ['Agence générale de Kaloum · Agent général', policyNumber, 'À l’émission', 'Total'],
      'bordereau du mois',
    );
    const total = ((await statement.locator('tfoot td').first().textContent()) ?? '').replace(/\D/g, '');
    if (!/[1-9]/.test(total)) {
      throw new Error(`total du bordereau « ${total} »`);
    }
    await agent.goto(`${shellUrl}${policyPath}`);
    await agent.getByRole('heading', { level: 1, name: `Contrat ${policyNumber}` }).waitFor();
  });

  let verificationUrl;
  let attestationNumber;
  await step('la page du contrat montre l’attestation d’assurance avec la plaque et son lien de vérification', async () => {
    const panel = agent.getByRole('region', { name: 'Attestation d’assurance' });
    await panel.getByText(/^ATT-\d{4}-\d{6}$/).waitFor();
    attestationNumber = ((await panel.getByText(/^ATT-\d{4}-\d{6}$/).textContent()) ?? '').trim();
    await expectText(panel, [PLATE, 'par agent', 'inclus'], 'attestation du contrat');
    const status = ((await panel.locator('.subscription-attestation-status').textContent()) ?? '').trim();
    if (!/^(Valide|Pas encore en vigueur)/.test(status)) {
      throw new Error(`état de l’attestation « ${status} »`);
    }
    if ((await panel.getByRole('button', { name: 'Annuler l’attestation' }).count()) !== 0) {
      throw new Error('l’agent peut annuler l’attestation');
    }
    const link = panel.getByRole('link', { name: /^Vérifier en ligne/ });
    verificationUrl = (await link.getAttribute('href')) ?? '';
    if (!verificationUrl.startsWith(`${API_URL}/verify/attestations/`) || !/\?s=[\w-]{22}$/.test(verificationUrl)) {
      throw new Error(`adresse de vérification « ${verificationUrl} »`);
    }
  });

  let publicPage;
  await step('la vérification s’ouvre sans connexion : état, plaque et assureur, sans le nom du client', async () => {
    const context = await browser.newContext({ locale: 'fr-FR' });
    context.setDefaultTimeout(TIMEOUT);
    publicPage = await context.newPage();
    sessions.push({ context, page: publicPage });
    publicPage.on('pageerror', (error) => errors.push(`public : ${error.message}`));
    const response = await publicPage.goto(verificationUrl);
    if (response?.status() !== 200 || !(response.headers()['cache-control'] ?? '').includes('no-store')) {
      throw new Error(`réponse ${response?.status()} (Cache-Control « ${response?.headers()['cache-control']} »)`);
    }
    await publicPage.getByRole('heading', { level: 1, name: /^Attestation (valide|pas encore en vigueur)$/ }).waitFor();
    const body = (await publicPage.locator('body').textContent()) ?? '';
    for (const fragment of [attestationNumber, PLATE, 'Période de garantie', 'Assureur']) {
      if (!body.includes(fragment)) {
        throw new Error(`« ${fragment} » absent de la page publique`);
      }
    }
    for (const secret of ['DIALLO', policyNumber]) {
      if (body.includes(secret)) {
        throw new Error(`la page publique montre « ${secret} »`);
      }
    }
  });

  await step('une signature modifiée d’un caractère donne « Attestation introuvable » (404)', async () => {
    const tampered = verificationUrl.slice(0, -1) + (verificationUrl.endsWith('A') ? 'B' : 'A');
    const response = await publicPage.goto(tampered);
    if (response?.status() !== 404) {
      throw new Error(`réponse ${response?.status()}`);
    }
    await publicPage.getByRole('heading', { level: 1, name: 'Attestation introuvable' }).waitFor();
  });

  let customer;
  let portalContext;
  let codesBefore = 0;
  await step('le client ouvre l’espace client de SKYROCKET : la marque de l’assureur et la connexion par téléphone', async () => {
    portalContext = await browser.newContext({ locale: 'fr-FR' });
    portalContext.setDefaultTimeout(TIMEOUT);
    customer = await portalContext.newPage();
    sessions.push({ context: portalContext, page: customer });
    customer.on('pageerror', (error) => errors.push(`client : ${error.message}`));
    await customer.goto(`${portalUrl}/SKYROCKET/connexion`);
    await customer.getByLabel('Numéro de téléphone').waitFor();
    const brand = await (await fetch(`${API_URL}/api/v1/portal/SKYROCKET/brand`)).json();
    await expectText(customer.locator('header'), [brand.name], 'en-tête de l’espace client');
    if ((await customer.title()) !== `${brand.name} — Espace client`) {
      throw new Error(`titre « ${await customer.title()} »`);
    }
    codesBefore = (await portalCodes(CLIENT_PHONE)).length;
  });

  await step('il saisit son téléphone, lit le code reçu, fait confiance à l’appareil : son contrat est listé', async () => {
    await customer.getByLabel('Numéro de téléphone').fill('622 12 34 56');
    await customer.getByRole('button', { name: 'Recevoir un code' }).click();
    await customer.getByText('Si ce numéro est celui d’un client, un code vient d’y être envoyé.').waitFor();
    const code = await nextPortalCode(CLIENT_PHONE, codesBefore);
    await customer.getByLabel('Code reçu').fill(code);
    await customer.getByLabel('Faire confiance à cet appareil').check();
    await customer.getByRole('button', { name: 'Se connecter' }).click();
    await customer.getByRole('heading', { level: 1, name: 'Mes contrats' }).waitFor();
    const item = customer.getByRole('listitem').filter({ hasText: policyNumber });
    await expectText(item, ['Auto Particulier', PLATE, 'En vigueur', 'valide'], 'contrat listé');
  });

  await step('son contrat montre l’attestation « Valide » et le lien de vérification publique', async () => {
    await customer.getByRole('link', { name: policyNumber }).click();
    await customer.getByRole('heading', { level: 1, name: `Contrat ${policyNumber}` }).waitFor();
    const attestation = customer.getByRole('region', { name: 'Attestation d’assurance' });
    await attestation.getByText('Valide', { exact: true }).waitFor();
    const link = attestation.getByRole('link', { name: 'Vérifier l’attestation' });
    if ((await link.getAttribute('href')) !== verificationUrl) {
      throw new Error(`lien de vérification « ${await link.getAttribute('href')} »`);
    }
    await expectText(customer.getByRole('table', { name: 'Quittances' }), ['Payée'], 'quittances');
    await expectText(customer.getByRole('table', { name: 'Paiements' }), ['Espèces'], 'paiements');
  });

  await step('il télécharge ses conditions particulières : un PDF au nom du contrat', async () => {
    const [download] = await Promise.all([
      customer.waitForEvent('download'),
      customer.getByRole('button', { name: 'Télécharger : Conditions particulières' }).click(),
    ]);
    const name = download.suggestedFilename();
    if (name !== `${policyNumber}-conditions-particulieres.pdf`) {
      throw new Error(`fichier téléchargé « ${name} »`);
    }
    const pdf = await readFile(await download.path());
    if (pdf.subarray(0, 5).toString('latin1') !== '%PDF-' || pdf.length < 1000) {
      throw new Error(`le fichier téléchargé n’est pas un PDF (${pdf.length} octets)`);
    }
  });

  await step('une nouvelle page du même appareil rouvre la session sans code', async () => {
    const codes = (await portalCodes(CLIENT_PHONE)).length;
    const again = await portalContext.newPage();
    again.on('pageerror', (error) => errors.push(`client : ${error.message}`));
    await again.goto(`${portalUrl}/SKYROCKET/contrats`);
    await again.getByRole('heading', { level: 1, name: 'Mes contrats' }).waitFor();
    await again.getByRole('link', { name: policyNumber }).waitFor();
    await again.close();
    if ((await portalCodes(CLIENT_PHONE)).length !== codes) {
      throw new Error('la réouverture a envoyé un code');
    }
  });

  await step('la déconnexion oublie l’appareil : la page suivante redemande un code', async () => {
    await customer.getByRole('button', { name: 'Se déconnecter' }).click();
    await customer.getByLabel('Numéro de téléphone').waitFor();
    const next = await portalContext.newPage();
    await next.goto(`${portalUrl}/SKYROCKET/contrats`);
    await next.getByLabel('Numéro de téléphone').waitFor();
    if (await next.getByRole('heading', { level: 1, name: 'Mes contrats' }).isVisible()) {
      throw new Error('la session a été rouverte après la déconnexion');
    }
    await next.close();
  });

  await step('adm annule l’attestation avec un motif ; la vérification publique affiche aussitôt « Attestation annulée »', async () => {
    await admin.goto(`${shellUrl}${policyPath}`);
    const panel = admin.getByRole('region', { name: 'Attestation d’assurance' });
    await panel.getByRole('button', { name: 'Annuler l’attestation' }).click();
    await panel.getByText(/^L’annulation est définitive/).waitFor();
    await panel.getByLabel('Motif de l’annulation').fill('Émise sur le mauvais véhicule');
    await panel.getByRole('button', { name: 'Confirmer l’annulation' }).click();
    await panel.locator('.subscription-attestation-status').getByText('Annulée', { exact: true }).waitFor();
    await expectText(panel, ['Émise sur le mauvais véhicule', 'par adm'], 'attestation annulée');
    await publicPage.goto(verificationUrl);
    await publicPage.getByRole('heading', { level: 1, name: 'Attestation annulée' }).waitFor();
    const body = (await publicPage.locator('body').textContent()) ?? '';
    if (!body.includes('Annulée le') || body.includes('mauvais véhicule')) {
      throw new Error('la page publique annulée ne montre pas la date ou montre le motif');
    }
  });

  await step('agent télécharge les conditions particulières : un PDF au nom du contrat', async () => {
    const documents = agent.getByRole('region', { name: 'Documents' });
    const [download] = await Promise.all([
      agent.waitForEvent('download'),
      documents.getByRole('button', { name: 'Télécharger Conditions particulières' }).click(),
    ]);
    const name = download.suggestedFilename();
    if (name !== `${policyNumber}-conditions-particulieres.pdf`) {
      throw new Error(`fichier téléchargé « ${name} »`);
    }
    const pdf = await readFile(await download.path());
    if (pdf.subarray(0, 5).toString('latin1') !== '%PDF-' || pdf.length < 1000) {
      throw new Error(`le fichier téléchargé n’est pas un PDF (${pdf.length} octets)`);
    }
  });

  await step('R2 est « Converti en contrat », sans panneau de paiement, et renvoie à son contrat', async () => {
    await agent.goto(`${shellUrl}${r2Path}`);
    await quoteHeading(agent, 2);
    await agent.getByText(new RegExp(`^Converti en contrat ${policyNumber} le .+ par agent\\.`)).waitFor();
    if ((await agent.getByRole('region', { name: 'Paiement' }).count()) !== 0) {
      throw new Error('le devis converti propose encore le paiement');
    }
    await agent.getByRole('link', { name: `Ouvrir le contrat ${policyNumber}` }).click();
    await agent.getByRole('heading', { level: 1, name: `Contrat ${policyNumber}` }).waitFor();
  });

  await step('courtier ne peut pas émettre son devis payé ; il lit le contrat depuis la fiche du client', async () => {
    await broker.reload();
    await quoteHeading(broker, 1);
    await broker.getByRole('region', { name: 'Paiement' }).getByText(/^Paiement confirmé le /).waitFor();
    if ((await broker.getByRole('region', { name: 'Émission' }).count()) !== 0) {
      throw new Error('le courtier peut émettre un contrat');
    }
    await broker.getByRole('link', { name: 'Retour à la fiche du client' }).click();
    const policies = broker.getByRole('region', { name: 'Contrats' });
    await policies.getByRole('link', { name: policyNumber }).click();
    await broker.getByRole('heading', { level: 1, name: `Contrat ${policyNumber}` }).waitFor();
    const documents = broker.getByRole('region', { name: 'Documents' });
    if ((await documents.getByRole('button', { name: /^Télécharger / }).count()) !== 3) {
      throw new Error('le courtier ne voit pas les trois documents du contrat');
    }
    await broker.getByRole('region', { name: 'Attestation d’assurance' }).getByText('Annulée', { exact: true }).waitFor();
  });

  await step('le client passé au SMS reçoit le contrat émis par SMS : la fiche le montre avec le lien de vérification', async () => {
    await agent.goto(`${shellUrl}${partyPath}`);
    await agent.getByRole('heading', { level: 1, name: CLIENT }).waitFor();
    const sent = agent.getByRole('region', { name: 'Messages envoyés' });
    const issued = sent.getByRole('row').filter({ hasText: 'Contrat émis' }).first();
    await issued.waitFor();
    await expectText(issued, ['SMS', policyNumber, '/verify/'], 'message du contrat émis');
    const paid = sent.getByRole('row').filter({ hasText: 'Paiement confirmé' }).first();
    await expectText(paid, ['SMS'], 'message du paiement confirmé');
  });

  await step('agent change l’immatriculation par avenant depuis la page du contrat : nouvelle attestation à la nouvelle plaque', async () => {
    const NEW_PLATE = 'RC-9876-CD';
    await agent.goto(`${shellUrl}${policyPath}`);
    await agent.getByRole('heading', { level: 1, name: `Contrat ${policyNumber}` }).waitFor();
    const manage = agent.getByRole('region', { name: 'Gestion du contrat' });
    await manage.getByRole('button', { name: 'Modifier le contrat' }).click();
    const date = manage.getByLabel('Date d’effet');
    const start = (await date.getAttribute('min')) ?? '';
    const today = new Date().toISOString().slice(0, 10);
    await date.fill(start > today ? start : today);
    await manage.getByLabel('Motif').selectOption({ label: 'Changement de véhicule' });
    const plate = manage.getByLabel('Immatriculation');
    if ((await plate.inputValue()) !== PLATE) {
      throw new Error(`immatriculation préremplie « ${await plate.inputValue()} »`);
    }
    await plate.fill(NEW_PLATE);
    await manage.getByRole('button', { name: 'Simuler l’avenant' }).click();
    const simulated = manage.getByRole('region', { name: 'Avenant simulé' });
    await simulated.waitFor();
    await expectText(simulated, ['Immatriculation', PLATE, NEW_PLATE, 'Nouvelle attestation (immatriculation modifiée)'], 'avenant simulé');
    await manage.getByRole('button', { name: 'Confirmer l’avenant' }).click();
    await agent.getByText('Avenant enregistré.').waitFor();
    const attestation = agent.getByRole('region', { name: 'Attestation d’assurance' });
    await attestation.getByText(NEW_PLATE).waitFor();
    const status = ((await attestation.locator('.subscription-attestation-status').textContent()) ?? '').trim();
    if (!/^(Valide|Pas encore en vigueur)/.test(status)) {
      throw new Error(`état de la nouvelle attestation « ${status} »`);
    }
    const number = ((await attestation.getByText(/^ATT-\d{4}-\d{6}$/).textContent()) ?? '').trim();
    if (number === attestationNumber) {
      throw new Error(`l’attestation garde son numéro ${number}`);
    }
    const history = agent.getByRole('table', { name: 'Historique du contrat' });
    const row = history.getByRole('row').filter({ hasText: 'Avenant' }).last();
    await expectText(row, ['Changement de véhicule', `Immatriculation : ${PLATE} → ${NEW_PLATE}`], 'avenant à l’historique');
  });
  await step('agent prépare le renouvellement depuis la page du contrat : période, prime TTC et échéance du terme 2', async () => {
    await agent.goto(`${shellUrl}${policyPath}`);
    await agent.getByRole('heading', { level: 1, name: `Contrat ${policyNumber}` }).waitFor();
    const renewal = agent.getByRole('region', { name: 'Renouvellement' });
    await renewal.getByText(/^Le renouvellement est ouvert : le contrat arrive à échéance le /).waitFor();
    await renewal.getByRole('button', { name: 'Préparer le renouvellement' }).click();
    await renewal.getByRole('region', { name: 'Conditions de vente' }).getByLabel(/^Remise commerciale/).waitFor();
    await renewal.getByRole('button', { name: 'Simuler le renouvellement' }).click();
    const simulated = renewal.getByRole('region', { name: 'Renouvellement simulé' });
    await simulated.waitFor();
    await expectText(
      simulated,
      ['Terme proposé', 'Terme 2', 'Tacite reconduction', 'Prime TTC du terme actuel', 'Prime TTC du terme proposé', 'FG'],
      'renouvellement simulé',
    );
    await renewal.getByRole('button', { name: 'Proposer le renouvellement' }).click();
    await agent.getByText(/^Proposition de renouvellement émise : le paiement de la première échéance du terme 2/).waitFor();
    await renewal.getByText('Proposée', { exact: true }).waitFor();
    await expectText(renewal, ['Période proposée', 'Prime TTC du terme', 'renouvelle le contrat'], 'proposition de renouvellement');
    const invoices = agent.getByRole('table', { name: 'Quittances' });
    await invoices.getByRole('row').filter({ hasText: 'Renouvellement — échéance 1 sur' }).first().waitFor();
    await agent.getByRole('link', { name: 'À renouveler' }).click();
    const listed = agent.getByRole('table', { name: 'À renouveler' }).getByRole('row').filter({ hasText: policyNumber }).first();
    await listed.waitFor();
    await expectText(listed, ['Terme 1', 'Proposée'], 'portefeuille à renouveler');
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
