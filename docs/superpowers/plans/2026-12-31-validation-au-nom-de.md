# Validation par l'administrateur « au nom de » — plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Toute validation attendue d'une personne précise peut être faite par un administrateur du locataire (`TENANT_ADMIN`), au nom de cette personne. Il saisit un motif et son code personnel, défini à l'avance et conservé haché. Le recours est tracé, et la personne remplacée est prévenue. Les validations couvertes :
- l'acceptation du devis par le client ;
- les renvois et les transmissions ;
- les visas de la Direction juridique et de l'assureur porteur ;
- les délégations, paiements déclarés et caisses à double validation.

**Architecture:**
- **Socle dans `org`** :
  - `AdminCodeService` gère le code personnel : définition, changement, remise à zéro, vérification, blocage.
  - `AdminValidation.authorize` vérifie le rôle, le motif et le code, puis rend un `OnBehalfGrant`.
  - `AdminValidation.notice` ouvre la tâche d'information `INFORMATION_NOTICE`.
- **Chaque service métier** (`quote`, `product.studio`, `org` pour les délégations, `billing`) prend un `OnBehalfRequest` facultatif. Sans lui, rien ne change. Avec lui, le service :
  1. appelle `authorize` en premier ;
  2. lève seulement le contrôle que la colonne « Ce que le recours lève » de la conception désigne ;
  3. garde les contrôles d'état et l'ETag ;
  4. trace avec `grant.details(...)` ;
  5. prévient la personne remplacée.
- **Annonce** : les vues annoncent `…OnBehalf` (liens du devis, du paiement, de la caisse et de la délégation ; gabarits HAL-FORMS de l'atelier), seulement quand l'action normale est refusée à un administrateur.
- **Écrans** : une fenêtre partagée `OnBehalfDialog` (`@skyrocket/design-system`) et un bouton secondaire sur chaque écran.

**Tech Stack:** Java 25, Spring Boot 4.2, Spring Modulith, PostgreSQL 18 (RLS), Flyway, spring-security-crypto (BCrypt, déjà sur le classpath), React 19, Vitest et MSW. Maven, pas Gradle.

**Spec:** `docs/superpowers/specs/2026-12-31-validation-au-nom-de-design.md`

## Global Constraints

**Code de l'administrateur**
- De 6 à 12 chiffres (`^[0-9]{6,12}$`), saisi deux fois à l'écran.
- Seule l'empreinte est conservée : BCrypt (coût 12) de l'hexadécimal de `HMAC-SHA256(clé, tenantId + ":" + username + ":" + code)`.
- La clé vient de `skyrocket.admin-validation.code-key: ${SKYROCKET_ADMIN_CODE_KEY:}` (base64, 32 octets au moins). Sans clé, la définition et la vérification répondent 503 `ADMIN_VALIDATION_UNAVAILABLE`.
- Blocage :
  - 5 échecs de suite bloquent le code 15 minutes (`max-attempts: 5`, `lock-duration: 15m`), puis remettent le compteur à zéro ;
  - pendant le blocage, la réponse est 429 `ADMIN_CODE_LOCKED`, sans vérifier le code ;
  - un bon code remet le compteur à zéro.
- Un échec est compté dans sa propre transaction (`REQUIRES_NEW`), même si l'action est ensuite annulée.
- Le code ne figure jamais dans la base en clair, ni dans l'audit, les journaux, un message d'erreur, l'empreinte d'idempotence, un `toString`, une URL ou un en-tête.

**Demande « au nom de »**
- Corps JSON : `"onBehalf": { "reason": "…", "code": "…" }`, à côté des champs habituels.
- Le motif est obligatoire et compte de 10 à 500 caractères une fois `strip()` appliqué. Pointeurs d'erreur : `/onBehalf/reason` et `/onBehalf/code`.

**Ordre des contrôles**
1. Rôle `TENANT_ADMIN` (403 `ACCESS_DENIED`).
2. Motif (400).
3. Code : 409 `ADMIN_CODE_NOT_SET`, 429 `ADMIN_CODE_LOCKED`, ou 400 `INVALID_CODE` avec les essais restants.
4. Contrôles d'état et ETag habituels (409 ou 412).
5. Recours utile : 409 `ON_BEHALF_NOT_NEEDED` si l'action normale est permise. L'acceptation client y échappe : elle est toujours possible sur un devis `ISSUED` non expiré.

**Traces**
- Détails d'audit ajoutés à l'événement habituel : `onBehalf: true`, `onBehalfOf` (un rôle, ou `CLIENT`), `onBehalfReason`, `fourEyesLifted`.
- La clé `reason` reste celle de l'action (motif de rejet).
- Issue des tâches fermées : `<ISSUE>_ON_BEHALF`, par exemple `APPROVED_ON_BEHALF`.

**Quatre yeux**
- Le recours lève la séparation des tâches quand c'est elle qui bloque l'administrateur. `fourEyesLifted` vaut alors `true`.

**Prévenir**
- Le client reçoit le modèle `QUOTE_ACCEPTED_ON_BEHALF` sur son canal préféré. Le message ne contient pas le motif.
- Un valideur interne reçoit une tâche `INFORMATION_NOTICE` dans la file du rôle remplacé, sans l'administrateur qui a agi.

**Messages et migrations**
- Messages bilingues fr/en (`LocalizedMessage.of`), `templates.json` gardé dans son style (pas de réécriture `json.dumps`).
- Migrations `V2026_12_31_*`, RLS `tenant_isolation` sur toute table nouvelle.

**Contrats**
- Contrats OpenAPI à jour, `cd tools/spectral && npm run -s lint` vert, client régénéré (`pnpm --filter @skyrocket/api-client generate`) et `check-generated` vert.

## Review Focus

1. **Échec compté malgré une annulation.** Un code faux saisi dans une action dont la transaction est annulée compte quand même un échec. Test `un_echec_est_compte_meme_si_la_transaction_appelante_est_annulee` (tâche 1).
2. **Fuite du code.** Le code ne fuit ni dans l'audit, ni dans la réponse d'erreur, ni dans l'empreinte d'idempotence. Tests `le_code_n_apparait_dans_aucune_entree_d_audit` (tâche 1), `l_empreinte_de_la_requete_ignore_le_code_de_l_administrateur` (tâche 2) et `la_reponse_d_erreur_ne_contient_pas_le_code` (tâche 4).
3. **ETag périmé après un bon code.** Un bon code suivi d'un ETag périmé donne 412, sans action ni échec compté. Test `une_version_perimee_refuse_l_action_sans_compter_d_echec` (tâche 5).
4. **Admin qui cumule le rôle remplacé.** Un administrateur qui a aussi le rôle remplacé (par exemple `LEGAL_REVIEWER`) ne voit pas le recours, et un recours forcé répond `ON_BEHALF_NOT_NEEDED`. Test `un_administrateur_juriste_n_a_pas_de_recours` (tâche 6).
5. **Devis expiré.** Un devis émis mais expiré n'a pas d'acceptation au nom du client : ni lien `acceptOnBehalf`, ni acceptation. Test `un_devis_expire_ne_s_accepte_pas_au_nom_du_client` (tâche 4).

---

### Task 1: Code personnel de l'administrateur

**Files:**
- Modify: `backend/shared-kernel/src/main/java/com/skyrocket/kernel/error/ErrorCode.java`
- Create: `backend/core-platform/src/main/resources/db/migration/org/V2026_12_31_1000__code_de_validation.sql`
- Create: `backend/core-platform/src/main/resources/db/migration/task/V2026_12_31_1005__information.sql`
- Create: `backend/core-platform/src/main/java/com/skyrocket/core/org/AdminValidationProperties.java`, `AdminCodes.java`, `AdminCodeService.java`, `AdminCodeStatus.java`
- Modify: `backend/core-platform/src/main/java/com/skyrocket/core/task/TaskKind.java`
- Modify: `backend/core-platform/src/main/resources/application.yml`, `application-dev.yml`, `src/test/java/com/skyrocket/core/support/IntegrationTest.java`
- Modify: `contracts/openapi/task.yaml` (enum du type de tâche), `frontend/apps/mfe-tasks/src/i18n.ts`
- Test: `backend/core-platform/src/test/java/com/skyrocket/core/org/AdminCodeServiceTest.java`

**Interfaces:**
- Produces :
  - `ErrorCode.ADMIN_CODE_NOT_SET(409, false, "Code de validation non défini", "Validation code not set")` ;
  - `ErrorCode.ADMIN_CODE_LOCKED(429, true, "Code de validation bloqué", "Validation code locked")` ;
  - `ErrorCode.ON_BEHALF_NOT_NEEDED(409, false, "Validation au nom d'un autre inutile", "On-behalf validation not needed")` ;
  - `ErrorCode.ADMIN_VALIDATION_UNAVAILABLE(503, true, "Validation au nom d'un autre indisponible", "On-behalf validation unavailable")`.
- Produces : `TaskKind.INFORMATION_NOTICE(72, LocalizedMessage.of("prendre connaissance de l'information puis la marquer comme lue", "read the information then mark it as read"))`, avec `manual()` vrai.
- Produces : `public record AdminCodeStatus(boolean defined, Instant lockedUntil, Instant updatedAt)`.
- Produces (`AdminCodeService`, `@Service` public) :
  - `AdminCodeStatus status(Actor actor)` ;
  - `AdminCodeStatus define(Actor actor, String code, String currentCode)` ;
  - `void reset(Actor actor, String username)` ;
  - `void verify(Actor actor, String code, String pointer)`, visible dans le paquetage seulement.

- [ ] **Step 1: Write the failing tests** in `AdminCodeServiceTest` (extends `IntegrationTest`, `callAs(tenant, …)` comme `QuoteAcceptanceTest`). Acteurs : `ADMIN = new Actor("sub-awa", "awa", Set.of("TENANT_ADMIN"))`, `OTHER_ADMIN = new Actor("sub-ibra", "ibra", Set.of("TENANT_ADMIN"))`, `AGENT` (`UNDERWRITER`).
  - `un_administrateur_definit_son_code_et_seule_l_empreinte_est_conservee` :
    - `define(ADMIN, "48213907", null)` rend `defined() == true` ;
    - la ligne `org.admin_validation_code` a un `code_hash` qui commence par `"$2"` et ne contient pas `"48213907"`.
  - `un_code_mal_forme_ou_trivial_est_refuse` :
    - `"12345"` et `"12a456"` donnent `VALIDATION_FAILED` sur `/code` `INVALID_FORMAT` ;
    - `"111111"`, `"123456"` et `"987654"` donnent `/code` `WEAK_CODE`.
  - `changer_son_code_exige_le_code_actuel` :
    - sans `currentCode` : `/currentCode` `REQUIRED` ;
    - avec un code actuel faux : `/currentCode` `INVALID_CODE`, dont le message dit « encore 4 essais » ;
    - avec le bon : le nouveau code est accepté par `verify`, l'ancien est refusé.
  - `cinq_codes_faux_bloquent_le_code_quinze_minutes` :
    - quatre `verify` faux rendent `INVALID_CODE` (4 essais restants, puis 3, 2 et 1) ;
    - le cinquième lève `ADMIN_CODE_LOCKED`, avec `lockedUntil` entre maintenant + 14 et 16 minutes ;
    - le bon code lève encore `ADMIN_CODE_LOCKED`.
  - `un_bon_code_remet_le_compteur_a_zero` : deux faux, un bon, puis quatre faux de suite sans blocage.
  - `un_echec_est_compte_meme_si_la_transaction_appelante_est_annulee` : `verify` faux dans un `TransactionTemplate` marqué `setRollbackOnly()` laisse `failed_attempts = 1`.
  - `un_autre_administrateur_remet_le_code_a_zero_mais_pas_le_sien` :
    - `reset(ADMIN, "awa")` lève `SEPARATION_OF_DUTIES` ;
    - `reset(OTHER_ADMIN, "awa")` met `status(ADMIN).defined()` à `false` ;
    - une tâche `INFORMATION_NOTICE` est ouverte dans la file `TENANT_ADMIN`, avec `"ibra"` dans `excludedUsernames`.
  - `un_code_inconnu_ne_se_remet_pas_a_zero` : `RESOURCE_NOT_FOUND`.
  - `le_code_n_apparait_dans_aucune_entree_d_audit` : après une définition, un changement et un échec, aucune entrée `admin_code.*` n'a de détails dont le JSON contient `"48213907"` ou le nouveau code.
  - `un_non_administrateur_ne_definit_pas_de_code` : `AGENT` lève `ACCESS_DENIED`.
  - `sans_cle_la_validation_est_indisponible` : test sans Spring, `new AdminCodes(new AdminValidationProperties(null, null, null), null, null, null, Clock.systemUTC())`. Son `requireAvailable()` lève `ADMIN_VALIDATION_UNAVAILABLE`.

- [ ] **Step 2: Run** `cd backend && ./mvnw -B -q test -pl core-platform -am -Dtest='AdminCodeServiceTest' -Dsurefire.failIfNoSpecifiedTests=false`. Expected : échec de compilation.

- [ ] **Step 3: Implement.**
  - **Migration org.** Table `org.admin_validation_code` :
    - `id uuid primary key default uuidv7()` ;
    - `tenant_id uuid not null references org.tenant (id)`, `username text not null`, `unique (tenant_id, username)` ;
    - `code_hash text not null check (code_hash like '$2%')` ;
    - `failed_attempts integer not null default 0 check (failed_attempts >= 0)`, `locked_until timestamptz` ;
    - `created_at`, `updated_at` (`timestamptz not null`), `updated_by text not null` ;
    - RLS `tenant_isolation` comme `quote.acceptance_code`, puis `grant select, insert, update, delete`.
  - **Migration task.** La contrainte `task_kind_check` reprend la liste de `V2026_12_30_1010__relance_prime.sql`, plus `INFORMATION_NOTICE`.
  - **Propriétés.** `AdminValidationProperties` : record `@ConfigurationProperties("skyrocket.admin-validation")` `(String codeKey, Integer maxAttempts, Duration lockDuration)`, valeurs par défaut 5 et 15 min.
  - **Configuration.** Bloc `admin-validation` dans `application.yml`. Clé de développement générée par `openssl rand -base64 32` dans `application-dev.yml`. Une autre clé dans `IntegrationTest`.
  - **`AdminCodes`** (`@Component`, paquetage, constructeur `AdminCodes(AdminValidationProperties, JdbcClient, PlatformTransactionManager, AuditTrail, Clock)`, `void requireAvailable()`) :
    - empreinte et vérification (`BCryptPasswordEncoder(12)` sur l'hexadécimal du HMAC) ;
    - accès `JdbcClient` ;
    - `recordFailure` dans un `TransactionTemplate` `PROPAGATION_REQUIRES_NEW`, en un seul `update … set failed_attempts = failed_attempts + 1 … returning`, qui pose `locked_until` et remet le compteur à zéro au 5ᵉ échec. L'audit `admin_code.failed` (`attemptsLeft`, `locked`) se fait dans la même transaction.
  - **`AdminCodeService`.**
    - Audits `admin_code.defined`, `admin_code.changed` et `admin_code.reset` (détail `username`), objet `ADMIN_CODE` et `id` de la ligne.
    - `define` et `reset` ouvrent une `INFORMATION_NOTICE` (file `TENANT_ADMIN`, sans l'acteur), titrée « Code de validation de awa défini » ou « … remis à zéro par ibra ».
    - Code faible : un seul chiffre répété, ou des chiffres qui montent ou descendent de 1 du début à la fin.
  - **`TaskKind`.** `manual()` renvoie vrai aussi pour `INFORMATION_NOTICE`.
  - **Contrat et écran des tâches.** Enum de `task.yaml`, puis les libellés fr « Information » et en « Information » dans `mfe-tasks/src/i18n.ts`.

- [ ] **Step 4: Run** la même commande, puis `pnpm --filter @skyrocket/api-client generate` et `cd frontend && pnpm -s --filter @skyrocket/mfe-tasks test`. Expected : PASS.

- [ ] **Step 5: Commit** `git commit -m "Code de validation personnel de l'administrateur"`, avec les fichiers listés par chemin.

### Task 2: Autorisation « au nom de » et empreinte d'idempotence

**Files:**
- Create: `backend/core-platform/src/main/java/com/skyrocket/core/org/OnBehalfRequest.java`, `OnBehalfGrant.java`, `OnBehalfNotice.java`, `AdminValidation.java`
- Modify: `backend/core-platform/src/main/java/com/skyrocket/core/common/web/idempotency/IdempotencyFilter.java`
- Test: `backend/core-platform/src/test/java/com/skyrocket/core/org/AdminValidationTest.java`, `src/test/java/com/skyrocket/core/common/web/idempotency/IdempotencyTest.java`

**Interfaces:**
- Consumes : `AdminCodeService.verify(Actor, String, String)` (tâche 1).
- Produces : `public record OnBehalfRequest(String reason, String code)`.
  - `toString()` rend `OnBehalfRequest[reason=…, code=***]`.
  - `public static OnBehalfRequest from(JsonNode body)` lit `body.onBehalf`. Il rend `null` sans corps ou sans champ, et un 400 sur `/onBehalf` s'il ne s'agit pas d'un objet.
- Produces : `public final class OnBehalfGrant`.
  - Constructeur visible dans le paquetage seulement ; accesseurs `String admin()` et `String reason()`.
  - `Map<String, Object> details(String onBehalfOf, boolean fourEyesLifted)` rend un `LinkedHashMap` : `onBehalf=true`, `onBehalfOf`, `onBehalfReason` et `fourEyesLifted`.
- Produces : `public record OnBehalfNotice(String onBehalfOf, LocalizedMessage action, String subjectType, UUID subjectId, String subjectLabel, String link)`.
- Produces (`AdminValidation`, `@Service` public) :
  - `OnBehalfGrant authorize(Actor actor, OnBehalfRequest request)` ;
  - `static void requireNeeded(boolean normallyAllowed)` ;
  - `void notice(Actor actor, OnBehalfGrant grant, OnBehalfNotice notice)`.

- [ ] **Step 1: Write the failing tests.**
  - `AdminValidationTest` :
    - `un_administrateur_avec_son_code_et_un_motif_obtient_l_autorisation` : `admin()` vaut `"awa"`, `reason()` est le motif après `strip()`.
    - `un_non_administrateur_est_refuse_meme_avec_un_code` : `ACCESS_DENIED`.
    - `le_motif_est_obligatoire_et_borne` : `"   "` donne `/onBehalf/reason` `REQUIRED`, `"trop court"` (10 caractères) passe, `"court"` donne `TOO_SHORT`, 501 caractères donnent `TOO_LONG`.
    - `sans_code_defini_l_administrateur_est_invite_a_le_definir` : `ADMIN_CODE_NOT_SET`.
    - `un_code_faux_donne_les_essais_restants_sous_onBehalf_code`.
    - `l_avis_ouvre_une_tache_d_information_sans_l_administrateur` : une tâche `INFORMATION_NOTICE`, file `LEGAL_REVIEWER`, `excludedUsernames` contient `"awa"`, le titre français contient « au nom de la Direction juridique » et compte au plus 300 caractères avec un libellé de 400 caractères.
    - `le_recours_est_refuse_quand_l_action_normale_est_permise` : `requireNeeded(true)` lève `ON_BEHALF_NOT_NEEDED`, `requireNeeded(false)` ne lève rien.
    - `la_demande_ne_montre_jamais_le_code` : `new OnBehalfRequest("motif valable", "48213907").toString()` ne contient pas `48213907`.
  - `IdempotencyTest` :
    - `l_empreinte_de_la_requete_ignore_le_code_de_l_administrateur` : `requestHash` d'un corps `{"comment":"ok","onBehalf":{"reason":"motif valable","code":"48213907"}}` égale celle du même corps avec `"11111111"`.
    - Elle diffère si le motif change.

- [ ] **Step 2: Run** `cd backend && ./mvnw -B -q test -pl core-platform -Dtest='AdminValidationTest,IdempotencyTest' -Dsurefire.failIfNoSpecifiedTests=false`. Expected : FAIL (compilation).

- [ ] **Step 3: Implement.**
  - **`authorize`** suit l'ordre des Global Constraints jusqu'au code compris. Il passe le pointeur `/onBehalf/code` à `verify`.
  - **Libellés des rôles** (privés à `AdminValidation`) :

    | Rôle | Français | Anglais |
    |---|---|---|
    | `LEGAL_REVIEWER` | « la Direction juridique » | “the legal department” |
    | `RISK_CARRIER` | « l'assureur porteur » | “the risk carrier” |
    | `UNDERWRITER` | « la souscription » | “underwriting” |
    | `TENANT_ADMIN` | « un autre administrateur » | “another administrator” |

  - **`notice`** :
    - titre « {action} au nom de {rôle} : {libellé} — par {admin} », libellé tronqué pour rester sous 300 caractères ;
    - file = `onBehalfOf`, `excludedUsernames = Set.of(grant.admin())`, lien = `notice.link()`.
  - **`IdempotencyFilter.requestHash`** :
    - si le corps contient `"onBehalf"`, il le lit en JSON, retire `/onBehalf/code` et hache la forme réécrite ;
    - un corps illisible est haché tel quel.

- [ ] **Step 4: Run** la même commande. Expected : PASS.

- [ ] **Step 5: Commit** `git commit -m "Autorisation « au nom de » et empreinte d'idempotence sans le code"`.

### Task 3: API du code de validation et client front

**Files:**
- Modify: `backend/core-platform/src/main/java/com/skyrocket/core/org/MeController.java`, `UserController.java`
- Modify: `contracts/openapi/organization.yaml`
- Modify: `frontend/packages/api-client/src/client.ts`, `src/types.ts`, `src/index.ts`, `src/generated/organization.ts` (régénéré)
- Test: `backend/core-platform/src/test/java/com/skyrocket/core/org/AdminCodeApiTest.java`, `frontend/packages/api-client/src/client.test.ts`

**Interfaces:**
- Consumes : `AdminCodeService` (tâche 1).
- Produces, en HTTP :
  - `GET /api/v1/me/validation-code` → 200 `AdminCodeStatus` `{ defined, lockedUntil?, updatedAt? }` ;
  - `PUT /api/v1/me/validation-code`, corps `AdminCodeInput` `{ code, currentCode? }`, → 200 `AdminCodeStatus` ;
  - `DELETE /api/v1/users/{username}/validation-code` → 204.

  Ces routes ne sont pas des `POST`, donc le filtre d'idempotence ne s'y applique pas.
- Produces, côté client : `getMyValidationCode(): Promise<AdminCodeStatus>`, `setMyValidationCode(input: AdminCodeInput): Promise<AdminCodeStatus>`, `resetValidationCode(username: string): Promise<void>`. Les types `AdminCodeStatus` et `AdminCodeInput` sont exportés.
- Produces : `export interface OnBehalf { reason: string; code: string }` dans `types.ts`, exporté. Les tâches 4 à 7 s'en servent.

- [ ] **Step 1: Write the failing tests.**
  - `AdminCodeApiTest` (MockMvc et JWT comme `UserApiTest`) :
    - `l_administrateur_definit_puis_change_son_code` : `PUT`, puis `GET` qui rend `defined: true`, puis `PUT` avec `currentCode`.
    - `un_code_actuel_faux_rend_les_essais_restants` : 400, `errors[0].pointer == "/currentCode"`, le corps ne contient pas le code envoyé.
    - `la_remise_a_zero_par_un_autre_administrateur_rend_204_mais_pas_pour_soi` : 204 pour un autre administrateur, 403 `SEPARATION_OF_DUTIES` pour soi.
    - `un_souscripteur_n_a_pas_de_code` : 403 sur les trois routes.
  - `client.test.ts` : les trois méthodes appellent le bon chemin, avec la bonne méthode et le bon corps (MSW).

- [ ] **Step 2: Run** `-Dtest='AdminCodeApiTest,ContractConformanceTest'` et `pnpm --filter @skyrocket/api-client test`. Expected : FAIL.

- [ ] **Step 3: Implement.** Points, réponses et schémas dans `organization.yaml` (exemples sans vrai code, `code` en `format: password`). Puis `generate`, Spectral (`lint`) et `check-generated`.

- [ ] **Step 4: Run** les mêmes commandes. Expected : PASS.

- [ ] **Step 5: Commit** `git commit -m "API du code de validation de l'administrateur"`.

### Task 4: Acceptation du devis au nom du client

**Files:**
- Modify: `backend/core-platform/src/main/java/com/skyrocket/core/quote/QuoteService.java`, `QuoteAcceptance.java`, `Quote.java`, `QuoteController.java`, `QuoteViews.java`
- Create: `backend/core-platform/src/main/java/com/skyrocket/core/quote/QuoteAcceptedOnBehalf.java`
- Modify: `backend/core-platform/src/main/java/com/skyrocket/core/notification/internal/ClientNotifications.java`, `src/main/resources/messaging/templates.json`
- Modify: `contracts/openapi/quote.yaml`, `frontend/packages/api-client/src/client.ts` (corps de `acceptQuote`), `src/generated/quote.ts`
- Modify: `frontend/apps/mfe-subscription/src/quotes/AcceptancePanel.tsx`, `src/i18n.ts`
- Test: `backend/core-platform/src/test/java/com/skyrocket/core/quote/QuoteAcceptanceOnBehalfTest.java`, `QuoteAcceptanceApiTest.java`, `notification/ClientNotificationsTest.java`, `frontend/apps/mfe-subscription/src/quotes/quote-acceptance.test.tsx`

**Interfaces:**
- Consumes : `AdminValidation.authorize`, `OnBehalfGrant.details` (tâche 2).
- Produces :
  - `Quote.Acceptance(String channel, String recipient, Instant codeSentAt, Instant acceptedAt, String acceptedBy, String onBehalfReason)`. Les trois premiers champs et le dernier peuvent être `null`.
  - `public Quote acceptOnBehalf(Actor actor, UUID id, OnBehalfRequest onBehalf, ClientContext context, LongConsumer precondition)`.
  - Événement `public record QuoteAcceptedOnBehalf(UUID quoteId, UUID partyId, String reference, String admin, Instant acceptedAt)`.
- Contrat, schéma `QuoteAcceptance` :
  - `required: [method, acceptedAt, acceptedBy]` ;
  - `method` : enum `[CODE, ADMIN_ON_BEHALF]` ;
  - `channel`, `recipient` et `codeSentAt` sont facultatifs ; `onBehalfReason` est ajouté.
- Lien `acceptOnBehalf` vers `/acceptance`. `POST /acceptance` accepte `{ onBehalf }` à la place de `{ code }`.
- Côté client : `acceptQuote(id, etag, request: { code: string } | { onBehalf: OnBehalf }, idempotencyKey?)`.

- [ ] **Step 1: Write the failing tests.**
  - `QuoteAcceptanceOnBehalfTest` (même installation que `QuoteAcceptanceTest`, plus `ADMIN` avec un code défini) :
    - `l_administrateur_accepte_au_nom_du_client_sans_code_envoye` :
      - le devis est `ACCEPTED` ;
      - `acceptance().onBehalfReason()` égale le motif, et `channel()` est `null` ;
      - l'audit `quote.accepted` a `onBehalf=true`, `onBehalfOf=CLIENT` et `clientReachable=true`.
    - `le_dossier_de_preuve_dit_que_le_client_n_a_pas_saisi_de_code` :
      - l'étape `CONSENT_GIVEN` a `method=ADMIN_ON_BEHALF`, `admin=awa` et le motif ;
      - elle porte les documents du devis, car aucun code n'a été demandé ;
      - `evidence(...).integrity()` reste valide.
    - `un_code_en_attente_est_remplace` : après `requestAcceptance` puis l'acceptation au nom du client, le code envoyé n'est plus `PENDING`.
    - `le_client_est_prevenu_sans_le_motif` : `sent("QUOTE_ACCEPTED_ON_BEHALF")` a un seul message, qui contient la référence du devis et `"awa"` mais pas le motif.
    - `un_client_sans_canal_est_accepte_et_l_audit_le_note` : client sans téléphone → `ACCEPTED`, `clientReachable=false`, aucun message.
    - `un_devis_expire_ne_s_accepte_pas_au_nom_du_client` : `INVALID_STATE_TRANSITION`, et `allowedActions` ne contient pas `acceptOnBehalf`.
    - `un_souscripteur_ne_voit_pas_l_acceptation_au_nom_du_client` : `allowedActions(AGENT, issued)` ne contient pas `acceptOnBehalf`.
  - `QuoteAcceptanceApiTest` :
    - `l_acceptation_au_nom_du_client_passe_par_le_meme_point` : 200, `acceptance.method == "ADMIN_ON_BEHALF"`.
    - `la_reponse_d_erreur_ne_contient_pas_le_code` : un code faux donne 400 sur `/onBehalf/code`, et le corps de la réponse ne contient pas le code envoyé.
  - `quote-acceptance.test.tsx` : un devis `ACCEPTED` avec `method: 'ADMIN_ON_BEHALF'` affiche « Accepté le … par awa au nom du client — motif : … ».

- [ ] **Step 2: Run** `-Dtest='QuoteAcceptance*Test,ClientNotificationsTest,ContractConformanceTest'` et `pnpm -s vitest run src/quotes/quote-acceptance.test.tsx` (dans `mfe-subscription`). Expected : FAIL.

- [ ] **Step 3: Implement.**
  - **Service.** `acceptOnBehalf` suit l'ordre des Global Constraints. `requireState(current, "accept", ISSUED)` s'applique sur l'état du jour (expiré = refusé).
  - **Code en attente.** `acceptance.replacePending(id)`.
  - **Preuve.** `QuoteAcceptance.consentOnBehalf(actor, accepted, party, grant, context)` enregistre l'étape `CONSENT_GIVEN` : `method`, `admin`, `onBehalfReason`, `partyName`, et `documents(quote)` si `!evidence.exists`.
  - **Audit et message.** `clientReachable = !QuoteAcceptance.channels(party).isEmpty()`. Publier `QuoteAcceptedOnBehalf`.
  - **`ClientNotifications`.** Écouter l'événement avec le modèle `QUOTE_ACCEPTED_ON_BEHALF` (version 1, `sensitive: false`, entrée `whatsapp` `quote_accepted_on_behalf` comme `QUOTE_ISSUED`) :
    - fr : « SkyRocket : votre devis {{reference}} a été accepté en votre nom par {{admin}}, administrateur de votre assureur, le {{date}}. Si vous n'êtes pas d'accord, contactez votre conseiller. »
    - en : “SkyRocket: your quote {{reference}} was accepted on your behalf by {{admin}}, an administrator of your insurer, on {{date}}. If you do not agree, contact your adviser.”
  - **Actions.** `issuedActions` ajoute `acceptOnBehalf` pour `TENANT_ADMIN`. `QuoteViews` associe `acceptOnBehalf` à `/acceptance`. La vue calcule `method` d'après `onBehalfReason`.
  - **Contrôleur.** Avec un `onBehalf` dans le corps, il appelle `acceptOnBehalf`, sinon `accept`.
  - **Contrat et écran.** Contrat, `generate`, `check-generated`, puis la phrase d'acceptation au nom du client dans `AcceptancePanel` (fr/en).

- [ ] **Step 4: Run** les mêmes commandes. Expected : PASS.

- [ ] **Step 5: Commit** `git commit -m "Acceptation du devis au nom du client par l'administrateur"`.

### Task 5: Renvois et transmissions au nom de la souscription

**Files:**
- Modify: `backend/core-platform/src/main/java/com/skyrocket/core/quote/QuoteService.java`, `QuoteController.java`, `QuoteViews.java`, `contracts/openapi/quote.yaml`
- Modify: `frontend/packages/api-client/src/client.ts`, `src/generated/quote.ts`
- Test: `backend/core-platform/src/test/java/com/skyrocket/core/quote/QuoteOnBehalfDecisionsTest.java`, `QuoteTransferApiTest.java`, `frontend/packages/api-client/src/client.test.ts`

**Interfaces:**
- Consumes : tâche 2.
- Produces : `OnBehalfRequest onBehalf` s'ajoute juste avant `LongConsumer precondition` dans :
  - `approveReferral(Actor, UUID, String comment, OnBehalfRequest onBehalf, LongConsumer)` ;
  - `rejectReferral(…, String comment, OnBehalfRequest, LongConsumer)` ;
  - `claimTransfer(Actor, UUID, OnBehalfRequest, LongConsumer)` ;
  - `rejectTransfer(Actor, UUID, String reason, OnBehalfRequest, LongConsumer)`.

  Les appelants actuels passent `null`.
- Produces : liens `approveReferralOnBehalf`, `rejectReferralOnBehalf`, `claimTransferOnBehalf` et `rejectTransferOnBehalf`, vers les mêmes chemins que l'action normale.
- Côté client, un paramètre `onBehalf?: OnBehalf` s'ajoute avant `idempotencyKey` dans `approveQuoteReferral`, `rejectQuoteReferral`, `claimQuoteTransfer` et `rejectQuoteTransfer`. Le corps devient `{ comment?, reason?, onBehalf? }`.

- [ ] **Step 1: Write the failing tests** in `QuoteOnBehalfDecisionsTest` :
  - `l_administrateur_accorde_un_renvoi_hors_de_sa_delegation` :
    - le devis passe ;
    - l'audit `quote.referral_approved` porte `onBehalfOf=UNDERWRITER` et `fourEyesLifted=false` ;
    - la tâche `QUOTE_REFERRAL` est fermée en `APPROVED_ON_BEHALF` ;
    - une `INFORMATION_NOTICE` est ouverte dans la file `UNDERWRITER`.
  - `un_arbitre_qui_peut_accorder_n_a_pas_de_recours` : un administrateur qui est aussi `UNDERWRITER` de niveau suffisant n'a pas `approveReferralOnBehalf`, et un appel forcé lève `ON_BEHALF_NOT_NEEDED`.
  - `l_administrateur_auteur_de_la_transmission_la_prend_en_charge_quatre_yeux_leves` : transmise par `ADMIN`, prise en charge par `ADMIN` au nom de la souscription ; `fourEyesLifted=true`, issue `CLAIMED_ON_BEHALF`.
  - `un_complement_attendu_empeche_toujours_la_prise_en_charge` : `INVALID_STATE_TRANSITION` (ou l'erreur existante du complément attendu), même au nom de la souscription.
  - `une_version_perimee_refuse_l_action_sans_compter_d_echec` : le bon code et une précondition qui lève 412 laissent le devis inchangé et `failed_attempts == 0`.
  - `un_souscripteur_ne_voit_pas_l_action_au_nom_de` : aucun lien `…OnBehalf` pour `AGENT`.
  - `QuoteTransferApiTest.le_refus_au_nom_de_passe_par_le_meme_point` : 200, avec `onBehalf` dans le corps.

- [ ] **Step 2: Run** `-Dtest='QuoteOnBehalfDecisionsTest,QuoteTransfer*Test,QuoteServiceTest,ContractConformanceTest'`. Expected : FAIL.

- [ ] **Step 3: Implement.**
  - **Arbitrage.** `requireArbitrator` est remplacé, sous recours, par `requireNeeded(arbitration(actor, current).allowed())`.
  - **Transmissions.** `transferHandled` garde ses contrôles d'état. Sous recours, il saute le rôle `UNDERWRITER` et la règle « pas l'auteur ». `fourEyesLifted` vaut `actor.username().equals(transfer.transferredBy())`. Le recours sert si `!actor.has(UNDERWRITER) || fourEyesLifted`.
  - **Actions annoncées.** `allowedActions` et `transferActions` ajoutent les actions `…OnBehalf` d'après les mêmes conditions. Mettre à jour `QuoteViews` et le contrat (liens et corps).
  - **Contrôleurs.** Ils lisent `OnBehalfRequest.from(body)`.
  - **Client.** Mettre à jour le client, puis `generate` et `check-generated`.

- [ ] **Step 4: Run** les mêmes commandes et `pnpm --filter @skyrocket/api-client test`. Expected : PASS.

- [ ] **Step 5: Commit** `git commit -m "Renvois et transmissions au nom de la souscription"`.

### Task 6: Circuit produit au nom des valideurs

**Files:**
- Modify: `backend/core-platform/src/main/java/com/skyrocket/core/product/studio/lifecycle/LifecyclePolicy.java`, `ActionTemplates.java`
- Create: `backend/core-platform/src/main/java/com/skyrocket/core/product/studio/lifecycle/OnBehalfDecision.java`
- Modify: `backend/core-platform/src/main/java/com/skyrocket/core/product/studio/ActionInput.java`, `ProductStudioService.java`, `ProductStudioController.java` (gabarits de la vue), `contracts/openapi/product-studio.yaml`
- Test: `backend/core-platform/src/test/java/com/skyrocket/core/product/studio/lifecycle/LifecyclePolicyOnBehalfTest.java`, `src/test/java/com/skyrocket/core/product/studio/StudioOnBehalfTest.java`

**Interfaces:**
- Produces : `public record OnBehalfDecision(StudioAction action, boolean allowed, String onBehalfOf, boolean fourEyesLifted)`.
- Produces : `public static OnBehalfDecision decideOnBehalf(StudioAction action, VersionState state, Actor actor)`. La décision est permise si toutes ces conditions tiennent :
  - l'acteur a `TENANT_ADMIN` ;
  - `decide(...)` est refusé avec `ACCESS_DENIED` ou `SEPARATION_OF_DUTIES` ;
  - la même règle passe sans les rôles ni l'exclusion : état, porteur tiers, contrôles, empreintes.

  `onBehalfOf` est le rôle de la règle (`LEGAL_REVIEWER`, `RISK_CARRIER`, ou `TENANT_ADMIN` pour la publication). `fourEyesLifted` vaut vrai si l'exclusion visait l'acteur.
- Produces : `ActionInput(String comment, String reason, String commercialStart, OnBehalfRequest onBehalf)`.
- Gabarits : `ActionTemplates.forAllowed(List<Decision>, List<OnBehalfDecision>, String versionHref, String language)` ajoute, après les gabarits normaux, `"<templateName>OnBehalf"`. Ce gabarit a la même cible et les mêmes propriétés, et le titre « {titre} au nom de {rôle}… » (fr/en).

- [ ] **Step 1: Write the failing tests.**
  - `LifecyclePolicyOnBehalfTest` (Java pur, `VersionState` construit comme dans les tests existants de `LifecyclePolicy`) :
    - `l_administrateur_vise_au_nom_de_la_direction_juridique` : `APPROVE_LEGAL` sur une version `SUBMITTED` rend `allowed`, `onBehalfOf=LEGAL_REVIEWER` et `fourEyesLifted=false`.
    - `l_administrateur_auteur_vise_quatre_yeux_leves` : la version est créée et soumise par l'administrateur ; `fourEyesLifted=true`.
    - `un_administrateur_juriste_n_a_pas_de_recours` : `TENANT_ADMIN` et `LEGAL_REVIEWER` donnent `allowed=false`.
    - `le_recours_ne_leve_ni_l_etat_ni_les_controles_ni_les_empreintes` :
      - `APPROVE_LEGAL` sur une version `DRAFT` est refusé ;
      - `PUBLISH` avec des empreintes différentes est refusé ;
      - `APPROVE_CARRIER` sans porteur tiers est refusé.
    - `la_publication_au_nom_d_un_autre_administrateur_apres_son_propre_visa` : `onBehalfOf=TENANT_ADMIN`, `fourEyesLifted=true`.
    - `la_soumission_n_a_jamais_de_recours` : `SUBMIT` refusé pour contrôles en échec ⇒ `allowed=false`.
  - `StudioOnBehalfTest` (intégration) :
    - `le_visa_juridique_au_nom_de_passe_et_previent_la_direction_juridique` :
      - la version est `LEGALLY_APPROVED` ;
      - l'audit porte `onBehalfOf=LEGAL_REVIEWER` ;
      - `PRODUCT_LEGAL_REVIEW` est fermée en `APPROVED_ON_BEHALF` ;
      - une `INFORMATION_NOTICE` est dans la file `LEGAL_REVIEWER` ;
      - la vue suivante n'a plus de gabarit `approveLegalOnBehalf`.
    - `la_vue_annonce_le_gabarit_au_nom_de_seulement_a_l_administrateur` : `approveLegalOnBehalf` est présent pour `ADMIN` et absent pour `PRODUCT_DESIGNER`.
    - `le_rejet_au_nom_de_exige_toujours_son_motif` : sans `reason`, la réponse est 400 `/reason`.

- [ ] **Step 2: Run** `-Dtest='LifecyclePolicy*Test,StudioOnBehalfTest,ProductStudio*Test,ContractConformanceTest'`. Expected : FAIL.

- [ ] **Step 3: Implement.**
  - **Transition.** `transition` appelle `authorize` quand `input.onBehalf() != null` :
    - il utilise `decideOnBehalf` à la place de `decide`, et `requireNeeded(decide(...).allowed())` ;
    - il trace avec `grant.details(onBehalfOf, fourEyesLifted)` ;
    - il ferme les tâches avec l'issue suffixée `_ON_BEHALF` (adapter `StudioTasks.after`) ;
    - il appelle `notice` avec le lien de la version.
  - **Contrat.** Mettre à jour `product-studio.yaml` (corps `onBehalf`, exemple de gabarit), puis `generate` et `check-generated`.

- [ ] **Step 4: Run** les mêmes commandes. Expected : PASS.

- [ ] **Step 5: Commit** `git commit -m "Circuit produit : visas au nom de la DJ et du porteur"`.

### Task 7: Double validation au nom d'un autre administrateur (délégations, paiements, caisse)

**Files:**
- Create: `backend/core-platform/src/main/resources/db/migration/org/V2026_12_31_1010__decision_au_nom_de.sql`, `src/main/resources/db/migration/billing/V2026_12_31_1020__validation_au_nom_de.sql`
- Modify: `org/DelegationService.java`, `DelegationController.java`, `Delegation.java`, `DelegationRepository.java`
- Modify: `billing/PaymentService.java`, `PaymentController.java`, `PaymentViews.java`, `CashDesk.java`, `CashSessionController.java`, `CashViews.java`, et leurs dépôts et records
- Modify: `contracts/openapi/organization.yaml`, `billing.yaml`, `frontend/packages/api-client/src/client.ts`, `src/generated/*`
- Test: `backend/core-platform/src/test/java/com/skyrocket/core/org/DelegationOnBehalfTest.java`, `src/test/java/com/skyrocket/core/billing/OfflinePaymentOnBehalfTest.java`, `CashDeskOnBehalfTest.java`

**Interfaces:**
- Consumes : tâche 2.
- Produces :
  - `DecisionRequest(String reason, OnBehalfRequest onBehalf)` ;
  - `PaymentService.confirm(Actor, UUID, String statementReference, OnBehalfRequest onBehalf, LongConsumer)` et `reject(Actor, UUID, String reason, OnBehalfRequest onBehalf, LongConsumer)` ;
  - `CashDesk.approve(Actor, UUID, String comment, OnBehalfRequest onBehalf, LongConsumer)`.
- Produces : colonne `on_behalf_reason text check (length(on_behalf_reason) <= 500)` sur `org.delegation`, `billing.payment_request` et `billing.cash_session`. Elle est exposée en `onBehalfReason` dans `DelegationView`, la vue du paiement et la vue de la caisse.
- Liens :
  - délégation en attente vue par celui qui l'a proposée : `approveOnBehalf` et `rejectOnBehalf` à la place de `approve` et `reject` ;
  - paiement déclaré vu par le déclarant administrateur : `confirmOnBehalf` et `rejectOnBehalf` ;
  - caisse close vue par son caissier administrateur : `approveOnBehalf`.

  `DelegationView.of` prend désormais l'`Actor`.
- Côté client : `onBehalf?: OnBehalf` s'ajoute avant `idempotencyKey` dans `approveDelegation`, `rejectDelegation`, `confirmPaymentRequest`, `rejectPaymentRequest` et `approveCashSession`.

- [ ] **Step 1: Write the failing tests.** Un test par module, même forme.
  - `DelegationOnBehalfTest` :
    - `le_proposant_approuve_au_nom_d_un_autre_administrateur` : `APPROVED`, `onBehalfReason` égale le motif, audit `fourEyesLifted=true` et `onBehalfOf=TENANT_ADMIN`, `INFORMATION_NOTICE` pour `TENANT_ADMIN` sans le proposant.
    - `un_autre_administrateur_n_a_pas_de_recours` : `ON_BEHALF_NOT_NEEDED`.
    - `le_rejet_au_nom_de_garde_son_motif_de_rejet` : `/reason` reste obligatoire, et les deux motifs sont distincts dans l'audit (`reason` et `onBehalfReason`).
  - `OfflinePaymentOnBehalfTest` :
    - `le_declarant_valide_son_virement_au_nom_d_un_autre_administrateur` : `CONFIRMED`, quatre yeux levés, et `PAYMENT_VALIDATION` fermée avec l'issue habituelle suffixée `_ON_BEHALF`.
    - `un_paiement_deja_regle_reste_refuse` : le contrôle d'état reste en place.
  - `CashDeskOnBehalfTest` :
    - `le_caissier_administrateur_approuve_sa_caisse_au_nom_d_un_autre` : `APPROVED`, `onBehalfReason` renseigné.
    - `une_caisse_ouverte_ne_s_approuve_pas_meme_au_nom_de` : `INVALID_STATE_TRANSITION`.

- [ ] **Step 2: Run** `-Dtest='*OnBehalfTest,DelegationApiTest,PaymentApiTest,CashApiTest,ContractConformanceTest'`. Expected : FAIL.

- [ ] **Step 3: Implement.**
  - **Recours.** Le contrôle levé est la règle « pas soi-même » de chaque service. Elle est levée seulement si elle s'applique (sinon `requireNeeded`).
  - **Avis.** Chaque recours appelle `notice` (file `TENANT_ADMIN`) avec le lien de l'écran de l'objet.
  - **Migrations et vues.** Migrations, dépôts et vues, puis contrats, `generate`, `check-generated` et client.

- [ ] **Step 4: Run** les mêmes commandes et `pnpm --filter @skyrocket/api-client test`. Expected : PASS.

- [ ] **Step 5: Commit** `git commit -m "Double validation au nom d'un autre administrateur"`.

### Task 8: Fenêtre partagée « au nom de »

**Files:**
- Create: `frontend/packages/design-system/src/OnBehalfDialog.tsx`, `src/on-behalf-dialog.test.tsx`
- Modify: `frontend/packages/design-system/src/index.ts`, `frontend/packages/i18n/src/resources.ts`

**Interfaces:**
- Produces : `export function OnBehalfDialog(props: { title: string; actingFor: string; onConfirm: (onBehalf: { reason: string; code: string }) => Promise<void>; onClose: () => void; codePageHref?: string })`.
  - Champs : motif (`textarea`, de 10 à 500 caractères) et code (`input type="password" inputMode="numeric" autoComplete="off"`).
  - `onConfirm` rejeté : la fenêtre lit l'erreur de façon structurelle, `(error as { problem?: { title?: string; detail?: string; code?: string; errors?: { pointer: string; detail: string }[] } }).problem`. Elle affiche l'erreur de `/onBehalf/reason` sous le motif, celle de `/onBehalf/code` sous le code (essais restants), et `detail` pour `ADMIN_CODE_LOCKED`.
  - Pour `ADMIN_CODE_NOT_SET`, elle affiche un lien « Définir mon code » vers `codePageHref`.
  - Le champ code est vidé après chaque échec.
- Produces : l'espace de noms `onBehalf` de `commonResources` (fr/en) : `title`, `actingFor` (« Vous agissez au nom de : {{who}} »), `reason`, `code`, `confirm`, `cancel`, `reasonTooShort`, `setCode`.

- [ ] **Step 1: Write the failing tests** in `on-behalf-dialog.test.tsx` :
  - `confirme_avec_le_motif_et_le_code` : `onConfirm` reçoit `{ reason: 'Client sans téléphone, accord en agence', code: '48213907' }`.
  - `refuse_un_motif_trop_court_sans_appeler_le_serveur`.
  - `affiche_les_essais_restants_sous_le_code_et_vide_le_champ` : erreur `{ problem: { errors: [{ pointer: '/onBehalf/code', detail: 'Code incorrect : encore 3 essais.' }] } }`.
  - `propose_de_definir_son_code_quand_il_manque`.
  - `rappelle_au_nom_de_qui_on_agit` : « Vous agissez au nom de : Direction juridique ».

- [ ] **Step 2: Run** `cd frontend && pnpm -s --filter @skyrocket/design-system test`. Expected : FAIL.
- [ ] **Step 3: Implement** la fenêtre (accessible : `role="dialog"`, `aria-labelledby`, focus au motif, Échap ferme).
- [ ] **Step 4: Run** la même commande. Expected : PASS.
- [ ] **Step 5: Commit** `git commit -m "Fenêtre partagée de validation au nom de"`.

### Task 9: Souscription : boutons « au nom de »

**Files:**
- Modify: `frontend/apps/mfe-subscription/src/quotes/AcceptancePanel.tsx`, `QuotePage.tsx` (renvoi), le panneau Transmission, `PaymentPanel.tsx`, `src/cash/CashSession.tsx`, l'historique du devis, `src/i18n.ts`
- Test: `frontend/apps/mfe-subscription/src/quotes/quote-acceptance.test.tsx`, les tests du renvoi, de la transmission, du paiement et de la caisse (fichiers existants voisins)

**Interfaces:**
- Consumes : `OnBehalfDialog` (tâche 8), les méthodes du client avec `onBehalf` (tâches 4, 5 et 7), et les liens `…OnBehalf` des vues.

- [ ] **Step 1: Write the failing tests.** Un par écran, avec MSW qui vérifie le corps `{ onBehalf: { reason, code } }` et `If-Match`.
  - `l_administrateur_accepte_au_nom_du_client` : le bouton « Valider au nom du client… » est visible seulement avec le lien `acceptOnBehalf`, la fenêtre envoie le corps, et la phrase d'acceptation au nom du client s'affiche.
  - `le_renvoi_s_accorde_et_se_refuse_au_nom_de_la_souscription`.
  - `la_transmission_se_prend_en_charge_au_nom_de_la_souscription`.
  - `le_virement_se_valide_au_nom_d_un_autre_administrateur`.
  - `la_caisse_s_approuve_au_nom_d_un_autre_administrateur`.
  - `le_paiement_valide_au_nom_de_montre_son_motif` : un paiement avec `onBehalfReason` affiche « validé au nom d'un autre administrateur — motif : … », et de même pour la caisse.
  - `sans_lien_au_nom_de_aucun_bouton` (vue d'un souscripteur).
  - `l_historique_affiche_qui_a_agi_au_nom_de_qui_et_pourquoi` : une entrée dont les détails ont `onBehalf: true` affiche « par awa au nom de la souscription — motif : … », plus « contrôle à quatre yeux levé » si `fourEyesLifted`.
- [ ] **Step 2: Run** `cd frontend/apps/mfe-subscription && pnpm -s vitest run src/quotes src/cash`. Expected : FAIL.
- [ ] **Step 3: Implement.** Le bouton secondaire est placé à côté du bouton normal, et sa présence suit le lien. `codePageHref` vaut `/admin/code-de-validation`.
- [ ] **Step 4: Run** la même commande. Expected : PASS.
- [ ] **Step 5: Commit** `git commit -m "Souscription : validations au nom de"`.

### Task 10: Atelier, administration et corbeille

**Files:**
- Modify: `frontend/apps/mfe-product-studio/src/studio/ActionsBar.tsx`, `ActionDialog.tsx`, `HistoryPanel.tsx`, `src/i18n.ts`
- Modify: `frontend/apps/mfe-admin/src/App.tsx` (route `code-de-validation`), `src/delegations/DecisionActions.tsx`, `src/users/*` (action « Remettre à zéro le code »), `src/i18n.ts`
- Create: `frontend/apps/mfe-admin/src/users/ValidationCodePage.tsx` et son test
- Modify: `frontend/apps/shell/src/navigation.ts` (entrée « Mon code de validation » du menu Administration, rôle `TENANT_ADMIN`)
- Test: `frontend/apps/mfe-product-studio/src/studio/version-page.test.tsx`, `frontend/apps/mfe-admin/src/users/validation-code.test.tsx`, le test des délégations

**Interfaces:**
- Atelier : un gabarit dont le nom finit par `OnBehalf` est rendu en bouton secondaire. `ActionDialog` lui ajoute les champs de `OnBehalfDialog` et envoie `{ …propriétés, onBehalf }` à la même cible.
- Admin : `getMyValidationCode`, `setMyValidationCode` et `resetValidationCode` (tâche 3).

- [ ] **Step 1: Write the failing tests.**
  - Atelier :
    - `le_visa_au_nom_de_la_dj_envoie_le_commentaire_et_onBehalf` ;
    - `l_historique_de_la_version_montre_le_recours`.
  - Admin :
    - `definir_son_code_demande_deux_saisies_identiques` ;
    - `changer_son_code_demande_le_code_actuel` ;
    - `le_code_bloque_affiche_l_heure_de_fin` ;
    - `remettre_a_zero_le_code_d_un_autre_administrateur` (absent sur sa propre fiche) ;
    - `le_proposant_approuve_sa_delegation_au_nom_d_un_autre_administrateur` : la liste montre ensuite « approuvée au nom d'un autre administrateur — motif : … ».
- [ ] **Step 2: Run** `pnpm -s vitest run` dans `mfe-product-studio` et dans `mfe-admin`. Expected : FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** les mêmes commandes, puis `cd frontend && pnpm verify` et `CHROMIUM_EXECUTABLE=/opt/pw-browsers/chromium pnpm -s budget`. Expected : PASS.
- [ ] **Step 5: Commit** `git commit -m "Atelier et administration : validations au nom de, page du code"`.

### Task 11: ADR, documentation et vérifications complètes

**Files:**
- Create: `docs/adr/0049-validation-au-nom-de.md`
- Modify: `infra/docker-compose/README.md` (ligne `SKYROCKET_ADMIN_CODE_KEY`), `docs/ETAT-AVANCEMENT.md`, `docs/adr/README.md` si l'index y est tenu

- [ ] **Step 1: Write** l'ADR-0049. Il couvre :
  - la règle : toute validation future offre le recours, par le composant `org` ;
  - le stockage et la rotation de la clé : changer la clé invalide tous les codes, qui sont à redéfinir ;
  - la levée des quatre yeux ;
  - ce qui n'est pas couvert : la connexion à l'espace client et les étapes automatiques.
- [ ] **Step 2: Run**, sans autre test Maven en parallèle :
  - `cd backend && ./mvnw -B -q verify` ;
  - `cd frontend && pnpm verify` ;
  - `pnpm -s --filter @skyrocket/api-client check-generated` ;
  - `cd tools/spectral && npm run -s lint`.

  Expected : tout passe. Les parcours E2E existants sont joués par la CI.
- [ ] **Step 3: Commit** `git commit -m "ADR-0049 et documentation de la validation au nom de"`, puis `git push -u origin claude/suite-plan-directeur`.
