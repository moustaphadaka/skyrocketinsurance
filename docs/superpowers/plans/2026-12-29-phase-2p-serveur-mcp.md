# Phase 2, incrément P — serveur MCP (outils `read` et `low`) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Un agent IA connecté par OAuth au serveur MCP de SkyRocket trouve un produit, retrouve ou crée un client, construit et tarife un devis, compare les formules et suit ses pièces et son contrat. Il ne peut jamais faire plus que ce que les outils `read` et `low` permettent, même en appelant le cœur directement.

**Architecture:** La nouvelle application Maven `backend/agent-gateway` utilise le serveur MCP de Spring AI 2.1.1 (SDK Java MCP 2.2.1). Elle expose `/mcp` en HTTP « streamable », sur le port 8081. C'est une ressource OAuth protégée (RFC 9728) qui n'accepte que les jetons émis pour elle. Chaque outil appelle les APIs du cœur avec le jeton de l'appelant ; la passerelle n'a aucun secret ni droit propre. Le cœur reconnaît les jetons d'agent par leur `azp` et les limite au risque déclaré par le `x-agent-risk` des contrats OpenAPI. Un agent qui contourne la passerelle n'a donc pas plus de droits.

**Tech Stack:** Java 25, Spring Boot 4.2.1, Spring AI 2.1.1 (`spring-ai-starter-mcp-server-webmvc`), SDK MCP 2.2.1, Spring Security 7 (resource server), Jackson 3, Keycloak 26.8, SDK MCP TypeScript 1.32 et Playwright pour le parcours.

**Spec:** `docs/PLAN-DIRECTEUR.md` §9.7 (identité, délégation des agents), §9.8 (serveur MCP), annexe D (définition d'outil), §7 phase 2 (serveur MCP, outils `read` et `low`).

## Global Constraints

- Maven, jamais Gradle. Spring AI par son BOM `org.springframework.ai:spring-ai-bom:2.1.1`.
- Module `backend/agent-gateway`, paquet `com.skyrocket.gateway`, port 8081. Point MCP `/mcp`, transport HTTP « streamable » (`spring.ai.mcp.server.protocol=STREAMABLE`).
- « Phasage : outils `read` et `low` au P0 ; outils `high` et `critical` avec approbations au P1. » Aucun outil `high` ou `critical` n'est exposé.
- « Chaque outil appelle les APIs du cœur avec le jeton de l'appelant : jamais de droits supplémentaires. »
- « Outils orientés tâches, pas un outil par point d'accès ; annotations MCP (`readOnlyHint`, `destructiveHint`, `idempotentHint`, `openWorldHint`) ; résultats structurés accompagnés d'un court résumé en français ; erreurs transmises avec leurs pistes de résolution. »
- `_meta` de chaque outil, comme l'annexe D : `com.skyrocket/risk`, `com.skyrocket/requiresApproval` (toujours `false` ici), `com.skyrocket/operationId`.
- « Mode A — agent autonome […] : opérations `read` et `low` uniquement. » Un jeton d'agent est limité à `x-agent-risk` ≤ `low` dans le cœur. Au-delà, la réponse est 403 `AGENT_ACTION_NOT_ALLOWED`. Un agent arrêté (« arrêt d'urgence ») reçoit 403 `AGENT_DISABLED`.
- « Traçabilité : chaque appel enregistre l'humain, l'agent […], l'intention déclarée (en-tête facultatif `X-Agent-Intent`), l'outil MCP utilisé et l'identifiant de trace. » La passerelle envoie `X-Agent-Tool` ; le cœur journalise chaque appel d'agent.
- Descriptions, résumés et messages en français ; codes d'erreur bilingues comme le reste du cœur.
- Aucun secret dans le dépôt : la passerelle n'en a pas besoin.

## Review Focus

1. Un jeton d'agent appelle directement une opération `high` du cœur (`POST /api/v1/quotes/{id}/issue`) : 403 `AGENT_ACTION_NOT_ALLOWED`, rien n'est exécuté. Tests : tâches 1 et 6.
2. Un jeton du back-office (autre audience) ou sans audience est présenté à `/mcp` : 401 avec `WWW-Authenticate: Bearer resource_metadata="…/.well-known/oauth-protected-resource"`. Tests : tâche 2.
3. Chemins à paramètres : `/api/v1/quotes/{id}/issue` et `/api/v1/quotes/{id}` ne se confondent pas. Un chemin inconnu des contrats est refusé à un agent : on refuse en cas de doute. Tests : tâche 1.
4. Une erreur du cœur (412, 422, 409) arrive à l'agent avec son détail, ses champs en cause et ses pistes. Une panne (5xx, réseau) dit de réessayer. Tests : tâche 3.
5. `update_quote_risk` sur un devis modifié entre-temps : l'outil relit le devis pour son `ETag`, puis envoie `If-Match`. Un 412 est rendu comme « relisez le devis ». Tests : tâche 4.

---

### Task 1: Cœur — politique d'accès des agents IA

**Files:**
- Create: `backend/core-platform/src/main/java/com/skyrocket/core/common/security/agent/AgentRisk.java`
- Create: `backend/core-platform/src/main/java/com/skyrocket/core/common/security/agent/AgentProperties.java`
- Create: `backend/core-platform/src/main/java/com/skyrocket/core/common/security/agent/OperationRiskCatalog.java`
- Create: `backend/core-platform/src/main/java/com/skyrocket/core/common/security/agent/AgentAccessFilter.java`
- Modify: `backend/shared-kernel/src/main/java/com/skyrocket/kernel/error/ErrorCode.java`, `backend/core-platform/src/main/java/com/skyrocket/core/common/security/SecurityConfig.java`, `backend/core-platform/src/main/resources/application.yml`
- Test: `backend/core-platform/src/test/java/com/skyrocket/core/common/security/agent/OperationRiskCatalogTest.java`, `AgentAccessTest.java`

**Interfaces:**
- Produces: `enum AgentRisk { READ, LOW, HIGH, CRITICAL }` (`static AgentRisk of(String)` lit `read`…`critical`). `record AgentProperties(Map<String, Client> clients)` sous `skyrocket.agents`, avec `record Client(boolean enabled, AgentRisk maxRisk)`. `OperationRiskCatalog.find(String method, String path) → Optional<Operation>`, où `record Operation(String operationId, AgentRisk risk)`. `ErrorCode.AGENT_ACTION_NOT_ALLOWED(403)`, `ErrorCode.AGENT_DISABLED(403)`. L'en-tête `X-Agent-Tool` est admis par CORS.

- [ ] **Step 1: Write the failing tests**

`OperationRiskCatalogTest` (catalogue chargé depuis `classpath:openapi/*.yaml`) :
- `une_operation_a_parametre_est_retrouvee` : `find("POST", "/api/v1/quotes/0b6f…/issue")` → `issueQuote`, `HIGH`.
- `le_chemin_le_plus_precis_l_emporte` : `find("GET", "/api/v1/quotes/0b6f…")` → `getQuote`, `READ` ; `find("POST", "/api/v1/quotes/0b6f…/pricing")` → `priceQuote`, `LOW`.
- `un_chemin_inconnu_n_est_pas_trouve` : `find("GET", "/api/v1/inconnu")` et `find("DELETE", "/api/v1/quotes")` → vides.
- `toutes_les_operations_des_contrats_sont_chargees` : le nombre d'opérations égale le nombre de `operationId:` des fichiers de `contracts/openapi`.

`AgentAccessTest` (MockMvc, jetons `jwt()` avec `azp`) :
- `un_agent_lit_le_catalogue` : `azp=skyrocket-mcp`, `GET /api/v1/catalog/products` → 200.
- `un_agent_ne_peut_pas_emettre_un_devis` : `azp=skyrocket-mcp`, `POST /api/v1/quotes/{id}/issue` avec `Idempotency-Key` → 403, `code` `AGENT_ACTION_NOT_ALLOWED`, `remediation` non vide. Le devis reste dans son état.
- `un_agent_arrete_est_refuse` : client `skyrocket-mcp-arrete` configuré `enabled: false` dans le profil de test → 403 `AGENT_DISABLED`, même en lecture.
- `un_chemin_inconnu_est_refuse_a_un_agent` : `GET /api/v1/inconnu` → 403 `AGENT_ACTION_NOT_ALLOWED`.
- `le_back_office_n_est_pas_concerne` : `azp=skyrocket-backoffice`, `POST /api/v1/quotes/{id}/issue` → pas de 403 d'agent (la réponse habituelle du cœur).

- [ ] **Step 2: Run them, watch them fail** — `./mvnw -B -q -pl core-platform test -Dtest='OperationRiskCatalogTest,AgentAccessTest' -Dsurefire.failIfNoSpecifiedTests=false`. Expected: compilation failure (classes absentes).

- [ ] **Step 3: Implement**
- `OperationRiskCatalog` lit chaque YAML avec `tools.jackson.dataformat.yaml`. Pour chaque chemin et chaque méthode, il retient `operationId` et `x-agent-risk`. Les gabarits sont compilés en regex (`{x}` → `[^/]+`), et les correspondances triées du plus de segments littéraux au moins.
- `AgentAccessFilter` (`OncePerRequestFilter`, ajouté après `TenantResolutionFilter` et avant `IdempotencyFilter`) ne s'applique qu'aux jetons `JwtAuthenticationToken` dont l'`azp` est dans `skyrocket.agents.clients`. Un client arrêté reçoit 403 `AGENT_DISABLED`. Une opération inconnue, ou de risque supérieur à `maxRisk`, reçoit 403 `AGENT_ACTION_NOT_ALLOWED`, avec la piste `ASK_A_HUMAN` : « Faites réaliser cette action par un utilisateur dans l'application SkyRocket. » Sinon, le filtre journalise en INFO `agent=… user=… tool=… intent=… operation=… trace=…` et laisse passer. Les réponses passent par `ProblemFactory`.
- `application.yml` : `skyrocket.agents.clients.skyrocket-mcp: { enabled: true, max-risk: low }`.

- [ ] **Step 4: Run them, watch them pass**, puis toute la suite `core-platform`.

- [ ] **Step 5: Commit** — `feat(security): agents IA limités au risque déclaré par les contrats`

---

### Task 2: Passerelle `agent-gateway` — application, sécurité OAuth, client Keycloak

**Files:**
- Modify: `backend/pom.xml` (module `agent-gateway`, BOM Spring AI dans `dependencyManagement`)
- Create: `backend/agent-gateway/pom.xml`, `src/main/java/com/skyrocket/gateway/GatewayApplication.java`, `GatewayProperties.java`, `security/GatewaySecurityConfig.java`, `src/main/resources/application.yml`
- Modify: `infra/docker-compose/keycloak/realm-skyrocket.json` (client `skyrocket-mcp`)
- Test: `backend/agent-gateway/src/test/java/com/skyrocket/gateway/GatewaySecurityTest.java`, `support/TestTokens.java`

**Interfaces:**
- Produces: `record GatewayProperties(String publicUrl, String coreUrl, String issuerUri, String audience)` sous `skyrocket.gateway`. `GatewaySecurityConfig.validators(GatewayProperties)` (émetteur et audience) sert aussi au décodeur des tests. `TestTokens.token(String sub, String azp, List<String> audience, List<String> roles, UUID tenant) → String`, signé par une clé RSA de test, avec un `JwtDecoder` de test.
- Le client Keycloak `skyrocket-mcp` est public : code d'autorisation avec PKCE S256 obligatoire, redirections `http://localhost:*` et `http://127.0.0.1:*`. Il porte le mappeur `tenant_id` des autres clients et une audience `skyrocket-agent-gateway`.

- [ ] **Step 1: Write the failing tests** (`@SpringBootTest(webEnvironment = RANDOM_PORT)`, client HTTP du JDK) :
- `sans_jeton_la_reponse_indique_les_metadonnees` : `POST /mcp` → 401, et `WWW-Authenticate` contient `resource_metadata="http://localhost:<port>/.well-known/oauth-protected-resource"`.
- `les_metadonnees_nomment_keycloak` : `GET /.well-known/oauth-protected-resource` → 200, `resource` = URL publique, `authorization_servers` = [émetteur], `bearer_methods_supported` = [header].
- `un_jeton_d_une_autre_audience_est_refuse` : un jeton sans l'audience `skyrocket-agent-gateway` → 401.
- `un_jeton_de_la_passerelle_ouvre_une_session_mcp` : `initialize` → 200, `serverInfo.name` = `skyrocket`, et `instructions` en français.

- [ ] **Step 2: Run, watch fail** — `./mvnw -B -q -pl agent-gateway -am test -Dtest=GatewaySecurityTest -Dsurefire.failIfNoSpecifiedTests=false`.

- [ ] **Step 3: Implement**
- Dépendances : `spring-boot-starter-web`, `spring-boot-starter-oauth2-resource-server`, `spring-boot-starter-actuator`, `spring-ai-starter-mcp-server-webmvc` ; en test, `spring-boot-starter-test` et `spring-security-test`.
- Chaîne de sécurité sans session : `/mcp/**` authentifié ; `/.well-known/**` et `/actuator/health/**` publics. Les métadonnées de ressource protégée sont celles de Spring Security 7, comme dans le cœur. L'émetteur et l'audience sont validés.
- `application.yml` : port 8081, `spring.ai.mcp.server.name=skyrocket`, la version, le protocole `STREAMABLE`, et des `instructions` qui décrivent le parcours en français. `skyrocket.gateway.core-url=http://localhost:8080`.
- Realm : client `skyrocket-mcp`, ajouté au JSON.

- [ ] **Step 4: Run, watch pass.** `./mvnw -B -q verify` du module.

- [ ] **Step 5: Commit** — `feat(gateway): passerelle MCP protégée par OAuth`

---

### Task 3: Cadre des outils et outils du catalogue

**Files:**
- Create: `backend/agent-gateway/src/main/java/com/skyrocket/gateway/core/CoreClient.java`, `core/CoreProblem.java`, `tool/ToolSpec.java`, `tool/ToolResults.java`, `tool/CallerToken.java`, `tool/CatalogTools.java`
- Test: `backend/agent-gateway/src/test/java/com/skyrocket/gateway/support/CoreStub.java`, `support/McpTestClient.java`, `tool/CatalogToolsTest.java`, `tool/ToolResultsTest.java`

**Interfaces:**
- Produces :
  - `CoreClient.get(String path, Map<String,String> query)`, `post(String path, Object body, String idempotencyKey)` et `put(String path, Object body, String ifMatch)`, qui rendent `CoreResponse(int status, JsonNode body, String etag)`. Ils lèvent `CoreProblem(int status, JsonNode problem)` sur un 4xx ou un 5xx, et `CoreProblem.unavailable()` sur une erreur réseau.
  - En-têtes envoyés : `Authorization` (jeton de l'appelant), `X-Agent-Tool`, `X-Agent-Intent` si donné, `Accept-Language: fr`, `Accept: application/json`.
  - `ToolSpec` (nom, titre, description, schéma d'entrée JSON, risque, operationId, quatre indications) `.toSpecification(BiFunction<CallContext, Map<String,Object>, CallToolResult>)` → `McpServerFeatures.SyncToolSpecification`, avec `annotations` et `_meta`.
  - `ToolResults.success(String summary, Object data)` et `ToolResults.error(CoreProblem)`.
  - `CallerToken` lit le jeton de la requête MCP en cours : contexte de transport, ou contexte de sécurité.
- `McpTestClient` (SDK MCP Java, transport HTTP « streamable », en-tête `Authorization`) et `CoreStub` (`com.sun.net.httpserver`, réponses programmées, requêtes notées) servent aux tâches 4 et 5.

- [ ] **Step 1: Write the failing tests**
- `CatalogToolsTest` :
  - `les_outils_du_catalogue_sont_annonces_avec_leur_risque` : `tools/list` contient `search_products`, avec `readOnlyHint` vrai, `destructiveHint` faux, `idempotentHint` vrai, `openWorldHint` faux, `_meta` `com.skyrocket/risk=read`, `requiresApproval=false` et `operationId=listCatalogProducts`. Aucun outil n'a de risque `high` ni `critical`.
  - `search_products_appelle_le_coeur_avec_le_jeton_de_l_appelant` : le bouchon reçoit `Authorization: Bearer <le même jeton>` et `X-Agent-Tool: search_products`. Le résultat a un texte « 1 produit publié : Auto Particulier Guinée (AUTO-PART-GN, version 0.1). » et un `structuredContent.products[0].code`.
  - `get_product_details_rend_formules_garanties_et_questions` : le bouchon sert l'offre. Le résumé nomme les formules, et `structuredContent` contient `plans`, `coverages` et `questionnaire`.
- `ToolResultsTest` :
  - `une_erreur_du_coeur_garde_detail_champs_et_pistes` : un problème 422 avec `errors` et `remediation` donne `isError` vrai. Le texte contient le détail, chaque `pointer : message` et chaque piste ; `structuredContent` est le problème.
  - `une_panne_dit_de_reessayer` : un 503 ou une erreur réseau donne `isError` vrai et un texte qui contient « réessayez ».

- [ ] **Step 2: Run, watch fail.**
- [ ] **Step 3: Implement** les classes ci-dessus. Les outils sont des beans `List<SyncToolSpecification>`, relevés par l'autoconfiguration de Spring AI. Le jeton vient de l'en-tête de la requête HTTP MCP (extracteur de contexte de transport) ; la passerelle ne garde aucun jeton.
- [ ] **Step 4: Run, watch pass.**
- [ ] **Step 5: Commit** — `feat(gateway): outils du catalogue et cadre des outils MCP`

---

### Task 4: Outils clients et devis

**Files:**
- Create: `backend/agent-gateway/src/main/java/com/skyrocket/gateway/tool/CustomerTools.java`, `tool/QuoteTools.java`
- Test: `backend/agent-gateway/src/test/java/com/skyrocket/gateway/tool/CustomerToolsTest.java`, `tool/QuoteToolsTest.java`

**Interfaces:**
- Consumes: `CoreClient`, `ToolSpec`, `ToolResults`, `McpTestClient`, `CoreStub` (tâche 3).
- Produces: outils `find_customer` (low, `searchParties`), `create_customer` (low, `createParty`), `create_quote` (low, `createQuote`), `update_quote_risk` (low, `updateQuote`), `price_quote` (low, `priceQuote`) et `compare_plans` (low, `compareQuotePlans`). Les outils qui créent acceptent un `idempotencyKey` facultatif, décrit comme « la même valeur rejoue le même appel sans doublon » ; sans valeur, la clé est tirée au hasard.

- [ ] **Step 1: Write the failing tests**
- `find_customer_cherche_par_telephone_ou_nom` : la requête `q` est transmise et le résumé dit « 1 client trouvé : Mamadou DIALLO (…) ».
- `create_customer_transmet_la_cle_d_idempotence` : la même `idempotencyKey` est envoyée en `Idempotency-Key`. Un 409 de doublon du cœur revient avec ses pistes.
- `create_quote_rend_le_numero_et_les_actions` : le résumé contient le numéro `DEV-…`, et `structuredContent` garde `id`, `status` et `premium` quand ils existent.
- `update_quote_risk_relit_le_devis_puis_envoie_if_match` : un `GET` donne l'`ETag` `"3"`, puis un `PUT` part avec `If-Match: "3"` et le risque fusionné.
- `update_quote_risk_sur_un_devis_modifie_dit_de_relire` : un 412 du cœur donne `isError` vrai, et le texte contient « relisez le devis ».
- `price_quote_resume_la_prime_totale` : le résumé contient la prime totale et la devise (`… GNF`).
- `compare_plans_liste_chaque_formule_et_sa_prime`.
- [ ] **Step 2: Run, watch fail.**
- [ ] **Step 3: Implement.** Schémas d'entrée en JSON Schema, champs tirés des contrats `party.yaml` et `quote.yaml`. Les descriptions disent quand appeler l'outil et ce qu'il ne fait pas (aucune obligation pour le client, aucune émission).
- [ ] **Step 4: Run, watch pass.**
- [ ] **Step 5: Commit** — `feat(gateway): outils clients et devis`

---

### Task 5: Outils pièces et contrats ; ressources MCP

**Files:**
- Create: `backend/agent-gateway/src/main/java/com/skyrocket/gateway/tool/DocumentTools.java`, `tool/PolicyTools.java`, `resource/SkyrocketResources.java`
- Test: `backend/agent-gateway/src/test/java/com/skyrocket/gateway/tool/DocumentAndPolicyToolsTest.java`, `resource/SkyrocketResourcesTest.java`

**Interfaces:**
- Consumes: tâche 3.
- Produces :
  - Outils `list_required_documents` (low, `getQuoteDocuments`) et `get_document_status` (read, `getQuoteDocuments`) : pièces exigées, déposées, état, consigne.
  - Outils `get_policy` (read, `getPolicy`) et `get_attestation` (read, `getPolicyAttestation`).
  - Ressources `catalog://products/{code}` (offre de la version publiée), `glossary://terms` (`listGlossaryTerms`) et `jurisdiction://{country}/rules` (`getJurisdictionPack`).
- [ ] **Step 1: Write the failing tests**
- `list_required_documents_dit_ce_qui_manque` : le résumé « 2 pièces exigées, 1 déposée (Pièce d'identité : Validée) ; il manque : Carte grise ».
- `get_attestation_rend_le_lien_de_verification`.
- `les_ressources_sont_annoncees_et_lues` : `resources/templates/list` contient les trois gabarits. Lire `glossary://terms` appelle `/api/v1/glossary` et rend du JSON.
- [ ] **Step 2: Run, watch fail.**
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run, watch pass.**
- [ ] **Step 5: Commit** — `feat(gateway): outils pièces et contrats, ressources MCP`

---

### Task 6: Parcours de bout en bout, CI, ADR-0011 et documentation

**Files:**
- Create: `frontend/scripts/e2e-mcp.mjs`, `docs/adr/0011-serveur-mcp.md`
- Modify: `frontend/package.json` (`e2e:mcp`, devDependency `@modelcontextprotocol/sdk`), `.github/workflows/ci.yml`, `infra/docker-compose/README.md`, `backend/core-platform/src/main/resources/discovery/llms.txt`, `docs/adr/README.md`, `docs/PLAN-DIRECTEUR.md`, `docs/ETAT-AVANCEMENT.md`

- [ ] **Step 1: Write the journey** `e2e-mcp.mjs`. Étapes :
  1. Découverte : `POST /mcp` sans jeton → 401 et `resource_metadata`, puis les métadonnées → serveur d'autorisation Keycloak.
  2. Connexion de l'utilisateur `agent` par code d'autorisation et PKCE S256 dans Chromium. La redirection est interceptée par Playwright, puis le code est échangé contre un jeton.
  3. Client MCP TypeScript : `tools/list` contient les outils `read` et `low`, aucun `high` ou `critical`.
  4. `search_products` → `get_product_details` (Auto Particulier Guinée) → `find_customer` (« 622 12 34 56 ») → `create_quote` → `price_quote` (prime totale en GNF) → `compare_plans` → `list_required_documents`.
  5. Avec le même jeton, `POST /api/v1/quotes/{id}/issue` envoyé directement au cœur → 403 `AGENT_ACTION_NOT_ALLOWED`.
  6. `resources/read glossary://terms`.
- [ ] **Step 2: Run it**, sur la pile locale (cœur, passerelle, Keycloak avec le realm à jour). Expected: chaque étape ✔.
- [ ] **Step 3: CI.** Le job e2e démarre la passerelle après le cœur (`spring-boot:run` du module, attente de `/actuator/health`) et lance `pnpm e2e:mcp` après `e2e:offline`. Il affiche le journal de la passerelle en cas d'échec.
- [ ] **Step 4: Docs.**
  - ADR-0011 : passerelle dédiée et sans droits propres ; jeton de l'appelant ; limite des agents dans le cœur ; reports.
  - README de la pile locale : démarrer la passerelle, client `skyrocket-mcp`, connexion d'un client MCP.
  - `llms.txt` : l'adresse du serveur MCP.
  - Plan directeur 0.29, état d'avancement.
- [ ] **Step 5: Commit** — `test(e2e): parcours d'un agent IA par MCP ; docs: ADR-0011`

---

## Closing checks

- `cd backend && ./mvnw -B -q verify` → exit 0
- Spectral et `pnpm -s check-generated` → OK
- `cd frontend && pnpm verify && pnpm budget` → exit 0
- Parcours de bout en bout, `e2e:mcp` compris → tous ✔
- Site de documentation → se génère

## Reportés (hors de cet incrément)

- Outils `high` et `critical` avec approbation (202 `APPROVAL_REQUIRED`, CIBA, élicitation) : P1.
- `explain_coverage` (pas encore de conditions générales publiées avec citations), `check_eligibility` (pas d'API d'éligibilité), `create_document_upload_link`, `simulate_endorsement` et sinistres : leurs APIs n'existent pas encore.
- Outils de l'atelier produit (`create_product_draft`, `add_coverage`, `import_rate_table`, `run_product_tests`, `diff_product_versions`).
- Ressource `terms://` ; prompts MCP (dérivés des workflows Arazzo, incrément suivant).
- Registre des agents en base, quotas, détection d'anomalies, enregistrement dynamique des clients (DCR) ; échange de jeton RFC 8693 avec la revendication `act`.
- Évaluation agentique (≥ 20 scénarios exécutés par un modèle, seuil ≥ 90 %).
