// Parcours d'un agent IA par le serveur MCP (§9.8, ADR-0011) sur la pile locale réelle : cœur, passerelle
// agent-gateway et Keycloak. Le client MCP TypeScript officiel découvre le serveur d'autorisation depuis le 401 de la
// passerelle (RFC 9728), l'utilisateur agent se connecte dans Chromium par code d'autorisation et PKCE S256 (client
// public skyrocket-mcp), puis l'agent enchaîne les outils : produit, client, devis, tarif, comparaison, pièces. Il
// n'a que des outils read et low ; le même jeton envoyé au cœur pour émettre le devis est refusé
// (AGENT_ACTION_NOT_ALLOWED). Un jeton d'une autre application est refusé par la passerelle. Le glossaire se lit en
// ressource MCP.
//
// Prérequis : la pile locale (PostgreSQL, Keycloak avec le realm à jour), le cœur en profil dev sur le port 8080, la
// passerelle sur le port 8081, et e2e:subscription passé sur la même pile (Mamadou DIALLO existe).
//
//   pnpm e2e:mcp
//   CHROMIUM_EXECUTABLE=/chemin/vers/chromium pnpm e2e:mcp
//
// Sortie : une ligne ✔ ou ✘ par étape ; code de sortie non nul au premier échec.
import { createHash, randomBytes, randomUUID } from 'node:crypto';
import { createServer } from 'node:http';
import { Client } from '@modelcontextprotocol/sdk/client/index.js';
import { StreamableHTTPClientTransport } from '@modelcontextprotocol/sdk/client/streamableHttp.js';
import { chromium } from 'playwright';

const GATEWAY_URL = process.env.E2E_GATEWAY_URL ?? 'http://localhost:8081';
const MCP_URL = `${GATEWAY_URL}/mcp`;
const CORE_URL = process.env.E2E_API_URL ?? 'http://localhost:8080';
const PASSWORD = process.env.E2E_PASSWORD ?? 'skyrocket';
const TIMEOUT = Number(process.env.E2E_TIMEOUT ?? 20000);
const CLIENT_ID = 'skyrocket-mcp';
const AUDIENCE = 'skyrocket-agent-gateway';
// Adresse de retour d'un client MCP local : elle n'est jamais servie, Playwright l'intercepte.
const REDIRECT_URI = 'http://127.0.0.1:53682/callback';
const PRODUCT = 'Auto Particulier Guinée';
const PHONE = '622 12 34 56';
const CLIENT = 'Mamadou DIALLO';
const TOOLS = [
  'search_products',
  'get_product_details',
  'find_customer',
  'create_customer',
  'create_quote',
  'get_quote',
  'update_quote_risk',
  'price_quote',
  'compare_plans',
  'list_required_documents',
  'get_document_status',
  'get_policy',
  'get_attestation',
];
// Réponses au questionnaire d'Auto Particulier, comme e2e:subscription : usage privé, 7 CV, essence, 5 000 000 GNF,
// Conakry, sans vol, antivol ni transport rémunéré, sans remise.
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

function base64url(bytes) {
  return Buffer.from(bytes).toString('base64url');
}

function claims(token) {
  return JSON.parse(Buffer.from(token.split('.')[1], 'base64url').toString('utf8'));
}

/** Texte du résumé d'un résultat d'outil (premier bloc de texte). */
function summary(result) {
  return result.content?.find((block) => block.type === 'text')?.text ?? '';
}

/** Appelle un outil ; un résultat en erreur fait échouer l'étape avec le texte de l'erreur. */
async function call(mcp, name, args) {
  const result = await mcp.callTool({ name, arguments: args, _meta: { 'com.skyrocket/intent': `parcours e2e : ${name}` } });
  check(!result.isError, `${name} en erreur : ${summary(result)}`);
  return result;
}

const discovery = {};
const session = {};
const journey = {};

await step('Découverte : POST /mcp sans jeton → 401 et resource_metadata, puis le serveur d’autorisation', async () => {
  const response = await fetch(MCP_URL, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Accept: 'application/json, text/event-stream' },
    body: JSON.stringify({ jsonrpc: '2.0', id: 1, method: 'ping' }),
  });
  check(response.status === 401, `statut ${response.status} au lieu de 401`);
  const challenge = response.headers.get('www-authenticate') ?? '';
  const metadataUrl = /resource_metadata="([^"]+)"/.exec(challenge)?.[1];
  check(metadataUrl, `WWW-Authenticate sans resource_metadata : « ${challenge} »`);
  const metadata = await (await fetch(metadataUrl)).json();
  const resource = new URL(metadata.resource);
  const mcp = new URL(MCP_URL);
  check(
    resource.origin === mcp.origin && mcp.pathname.startsWith(resource.pathname),
    `ressource protégée « ${metadata.resource} » qui ne couvre pas ${MCP_URL}`,
  );
  check(metadata.authorization_servers?.length === 1, 'un seul serveur d’autorisation attendu');
  const issuer = metadata.authorization_servers[0];
  const configuration = await (await fetch(`${issuer}/.well-known/openid-configuration`)).json();
  check(configuration.issuer === issuer, `émetteur ${configuration.issuer} au lieu de ${issuer}`);
  check(configuration.code_challenge_methods_supported?.includes('S256'), 'PKCE S256 non annoncé');
  Object.assign(discovery, {
    resource: metadata.resource,
    issuer,
    authorize: configuration.authorization_endpoint,
    token: configuration.token_endpoint,
  });
});

await step('agent se connecte par code d’autorisation et PKCE S256 ; le jeton est pour la passerelle', async () => {
  const verifier = base64url(randomBytes(32));
  const challenge = base64url(createHash('sha256').update(verifier).digest());
  const state = base64url(randomBytes(16));
  const authorize = new URL(discovery.authorize);
  authorize.search = new URLSearchParams({
    response_type: 'code',
    client_id: CLIENT_ID,
    redirect_uri: REDIRECT_URI,
    scope: 'openid profile',
    state,
    code_challenge: challenge,
    code_challenge_method: 'S256',
    resource: discovery.resource,
  }).toString();
  const browser = await chromium.launch(
    process.env.CHROMIUM_EXECUTABLE ? { executablePath: process.env.CHROMIUM_EXECUTABLE } : {},
  );
  // Serveur de retour sur l'adresse de bouclage, comme un client MCP de bureau : la redirection de Keycloak y arrive
  // pour de vrai (une interception du navigateur ne voit pas toujours la requête qui suit une redirection).
  const callbackUrl = new URL(REDIRECT_URI);
  const callback = createServer();
  const returned = new Promise((resolve) => {
    callback.on('request', (request, response) => {
      const url = new URL(request.url, callbackUrl);
      if (url.pathname !== callbackUrl.pathname) {
        response.writeHead(404).end();
        return;
      }
      response.writeHead(200, { 'Content-Type': 'text/plain; charset=utf-8' }).end('Connexion terminée.');
      resolve(url);
    });
  });
  await new Promise((resolve, reject) => {
    callback.once('error', reject);
    callback.listen(Number(callbackUrl.port), callbackUrl.hostname, resolve);
  });
  let redirect;
  try {
    const context = await browser.newContext({ locale: 'fr-FR' });
    context.setDefaultTimeout(TIMEOUT);
    const page = await context.newPage();
    await page.goto(authorize.toString());
    await page.locator('#username').fill('agent');
    await page.locator('#password').fill(PASSWORD);
    await page.locator('#kc-login').click();
    redirect = await Promise.race([
      returned,
      new Promise((resolve) => setTimeout(() => resolve(null), TIMEOUT)),
    ]);
    if (!redirect) {
      const text = (await page.locator('body').innerText().catch(() => '')).replace(/\s+/g, ' ').slice(0, 300);
      throw new Error(`pas de retour vers le client MCP ; page ${page.url().split('?')[0]} : ${text}`);
    }
  } finally {
    await browser.close();
    callback.close();
  }
  check(redirect.searchParams.get('state') === state, 'state différent au retour');
  const code = redirect.searchParams.get('code');
  check(code, `retour sans code : ${redirect.search}`);
  const exchange = await fetch(discovery.token, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({
      grant_type: 'authorization_code',
      code,
      redirect_uri: REDIRECT_URI,
      client_id: CLIENT_ID,
      code_verifier: verifier,
      resource: discovery.resource,
    }),
  });
  const tokens = await exchange.json();
  check(exchange.ok && tokens.access_token, `échange du code refusé : ${JSON.stringify(tokens)}`);
  const payload = claims(tokens.access_token);
  const audiences = [payload.aud].flat();
  check(audiences.includes(AUDIENCE), `audience ${JSON.stringify(payload.aud)} sans ${AUDIENCE}`);
  check(payload.azp === CLIENT_ID, `azp ${payload.azp} au lieu de ${CLIENT_ID}`);
  session.token = tokens.access_token;
});

await step('Un jeton d’une autre application est refusé par la passerelle (401, resource_metadata)', async () => {
  const other = await fetch(`${discovery.issuer}/protocol/openid-connect/token`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({ grant_type: 'password', client_id: 'skyrocket-dev-cli', username: 'agent', password: PASSWORD }),
  });
  const { access_token: token } = await other.json();
  check(token, 'jeton skyrocket-dev-cli non obtenu');
  const response = await fetch(MCP_URL, {
    method: 'POST',
    headers: {
      Authorization: `Bearer ${token}`,
      'Content-Type': 'application/json',
      Accept: 'application/json, text/event-stream',
    },
    body: JSON.stringify({ jsonrpc: '2.0', id: 1, method: 'ping' }),
  });
  check(response.status === 401, `statut ${response.status} au lieu de 401`);
  check((response.headers.get('www-authenticate') ?? '').includes('resource_metadata='), 'resource_metadata absent');
});

const mcp = new Client({ name: 'skyrocket-e2e', version: '0.1.0' });

await step('Le client MCP se connecte ; tools/list ne contient que des outils read et low', async () => {
  const transport = new StreamableHTTPClientTransport(new URL(MCP_URL), {
    requestInit: { headers: { Authorization: `Bearer ${session.token}` } },
  });
  await mcp.connect(transport);
  check(mcp.getServerVersion()?.name === 'skyrocket', `serveur ${mcp.getServerVersion()?.name}`);
  const { tools } = await mcp.listTools();
  const names = tools.map((tool) => tool.name);
  for (const expected of TOOLS) {
    check(names.includes(expected), `outil ${expected} absent de ${names.join(', ')}`);
  }
  for (const tool of tools) {
    const risk = tool._meta?.['com.skyrocket/risk'];
    check(risk === 'read' || risk === 'low', `${tool.name} annoncé avec le risque ${risk}`);
    check(tool._meta?.['com.skyrocket/requiresApproval'] === false, `${tool.name} sans requiresApproval false`);
  }
});

await step(`search_products puis get_product_details : ${PRODUCT} et son questionnaire`, async () => {
  const found = await call(mcp, 'search_products', { query: 'auto particulier' });
  const product = found.structuredContent.products.find((item) => item.name === PRODUCT);
  check(product, `${PRODUCT} absent : ${summary(found)}`);
  const details = await call(mcp, 'get_product_details', { productCode: product.code });
  const offer = details.structuredContent;
  const text = JSON.stringify(offer);
  for (const code of Object.keys(ANSWERS)) {
    check(text.includes(`"${code}"`), `question ${code} absente de l'offre`);
  }
  const plan = offer.plans.find((item) => item.name === 'Tiers');
  check(plan, `formule Tiers absente : ${summary(details)}`);
  check(summary(details).includes('Devis par questionnaire'), `résumé : ${summary(details)}`);
  check(offer.versionNumber === product.version, `version ${offer.versionNumber} au lieu de ${product.version}`);
  Object.assign(journey, { product: product.code, version: offer.versionNumber, plan: plan.code });
});

await step(`find_customer « ${PHONE} » retrouve ${CLIENT}`, async () => {
  const result = await call(mcp, 'find_customer', { query: PHONE });
  const customer = result.structuredContent.customers.find((item) => item.displayName === CLIENT);
  check(customer, `${CLIENT} absent : ${summary(result)}`);
  check(summary(result).includes(CLIENT), `résumé : ${summary(result)}`);
  journey.partyId = customer.id;
});

await step('create_quote crée un brouillon ; la même clé d’idempotence rejoue le même devis', async () => {
  const tomorrow = new Date(Date.now() + 24 * 3600 * 1000).toISOString().slice(0, 10);
  const key = randomUUID();
  const args = {
    partyId: journey.partyId,
    productCode: journey.product,
    version: journey.version,
    plan: journey.plan,
    answers: ANSWERS,
    effectiveDate: tomorrow,
    idempotencyKey: key,
  };
  const created = await call(mcp, 'create_quote', args);
  const quote = created.structuredContent;
  check(/DEV-\d{4}-\d{6,}/.test(summary(created)), `résumé sans numéro : ${summary(created)}`);
  check(quote.status === 'DRAFT', `état ${quote.status}`);
  check(quote.actions.includes('price_quote'), `actions : ${JSON.stringify(quote.actions)}`);
  const replayed = await call(mcp, 'create_quote', args);
  check(replayed.structuredContent.id === quote.id, 'la relance a créé un autre devis');
  journey.quoteId = quote.id;
});

await step('price_quote donne la prime totale en GNF', async () => {
  const result = await call(mcp, 'price_quote', { quoteId: journey.quoteId });
  const text = summary(result);
  check(/prime totale [\d  ]+ GNF/.test(text), `résumé sans prime en GNF : ${text}`);
  check(result.structuredContent.premium?.currency === 'GNF', `prime : ${JSON.stringify(result.structuredContent.premium)}`);
  check(!result.structuredContent.actions.includes('issue'), 'une action d’émission est proposée à l’agent');
  check(result.structuredContent.userActions.includes('issue'), `actions utilisateur : ${JSON.stringify(result.structuredContent.userActions)}`);
});

await step('compare_plans liste chaque formule et sa prime', async () => {
  const result = await call(mcp, 'compare_plans', { quoteId: journey.quoteId });
  check(result.structuredContent.plans.length >= 2, `formules : ${summary(result)}`);
  check(/Tiers : [\d  ]+ GNF/.test(summary(result)), `résumé : ${summary(result)}`);
});

await step('list_required_documents dit ce que le produit exige et ce qui manque', async () => {
  const result = await call(mcp, 'list_required_documents', { quoteId: journey.quoteId });
  check(/\d+ pièces? exigées?/.test(summary(result)), `résumé : ${summary(result)}`);
  check(summary(result).includes('il manque'), `résumé : ${summary(result)}`);
});

await step('Le même jeton envoyé au cœur pour émettre le devis : 403 AGENT_ACTION_NOT_ALLOWED', async () => {
  const response = await fetch(`${CORE_URL}/api/v1/quotes/${journey.quoteId}/issue`, {
    method: 'POST',
    headers: {
      Authorization: `Bearer ${session.token}`,
      'Content-Type': 'application/json',
      'Idempotency-Key': randomUUID(),
      'If-Match': '"1"',
    },
    body: '{}',
  });
  const problem = await response.json();
  check(response.status === 403, `statut ${response.status} : ${JSON.stringify(problem)}`);
  check(problem.code === 'AGENT_ACTION_NOT_ALLOWED', `code ${problem.code}`);
  check(problem.remediation?.some((item) => item.action === 'ASK_A_HUMAN'), 'piste ASK_A_HUMAN absente');
});

await step('Ressources : gabarits annoncés, glossary://terms lu en JSON', async () => {
  const { resourceTemplates } = await mcp.listResourceTemplates();
  const templates = resourceTemplates.map((template) => template.uriTemplate);
  check(templates.includes('catalog://products/{code}'), `gabarits : ${templates.join(', ')}`);
  check(templates.includes('jurisdiction://{country}/rules'), `gabarits : ${templates.join(', ')}`);
  const read = await mcp.readResource({ uri: 'glossary://terms' });
  const terms = JSON.parse(read.contents[0].text).terms;
  check(terms.length > 0, 'glossaire vide');
  check(terms.some((term) => term.apiTerm === 'quote' && term.fr === 'Devis'), 'le terme quote (Devis) manque au glossaire');
});

await step('Prompts : souscrire_assurance_auto guide d’outil en outil ; un argument manquant est refusé (-32602)', async () => {
  const { prompts } = await mcp.listPrompts();
  const names = prompts.map((prompt) => prompt.name);
  check(names.includes('souscrire_assurance_auto') && names.includes('comparer_formules'), `prompts : ${names.join(', ')}`);
  const souscrire = prompts.find((prompt) => prompt.name === 'souscrire_assurance_auto');
  check(souscrire.arguments.every((argument) => argument.required), 'un argument de souscrire_assurance_auto est facultatif');
  const args = {
    client: PHONE,
    productCode: journey.product,
    versionNumber: journey.version,
    plan: journey.plan,
    effectiveDate: new Date().toISOString().slice(0, 10),
    answers: JSON.stringify(ANSWERS),
  };
  const { messages } = await mcp.getPrompt({ name: 'souscrire_assurance_auto', arguments: args });
  const text = messages[0]?.content?.text ?? '';
  for (const expected of ['`find_customer`', '`create_quote`', '`price_quote`', PHONE, "À faire par un utilisateur dans l'application"]) {
    check(text.includes(expected), `« ${expected} » absent du prompt`);
  }
  const { plan, ...incomplete } = args;
  try {
    await mcp.getPrompt({ name: 'souscrire_assurance_auto', arguments: incomplete });
  } catch (error) {
    check(error.code === -32602, `code ${error.code} : ${error.message}`);
    check(error.message.includes('plan'), `message : ${error.message}`);
    return;
  }
  throw new Error('le prompt a été rendu sans la formule');
});

await mcp.close().catch(() => {});
process.exit(failed ? 1 : 0);
