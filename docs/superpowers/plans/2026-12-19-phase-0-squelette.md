# Phase 0 — Squelette de bout en bout : plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** livrer les fondations techniques de la phase 0 (§15.2 du plan directeur) : un squelette déployable localement qui traverse shell → microfrontend → API → base, multi-locataire, bilingue et « agent-ready », avec ses règles d'API, ses ADR et son intégration continue.

**Architecture:** monolithe modulaire Spring Boot 4 (`core-platform`, Spring Modulith) adossé à un noyau partagé (`shared-kernel`), PostgreSQL 18 avec un schéma par module et isolation des locataires par RLS, Keycloak pour l'identité. Les contrats OpenAPI 3.1 de `contracts/` sont la source de vérité, contrôlés par des règles Spectral maison. Frontend pnpm + Nx : un shell Rsbuild/Module Federation 2 charge le microfrontend `mfe-product-studio`, qui affiche le catalogue publié.

**Tech Stack:** Java 25, Maven 3.10 (POM parent multi-modules, wrapper), Spring Boot 4.2.1, Spring Modulith 2.2.0, Flyway, Testcontainers 2.0.5 (PostgreSQL 18), ArchUnit 1.5.1 ; Keycloak 26.8 ; Node 22, pnpm, Nx 24, React 19, TypeScript strict, Rsbuild 2 + Module Federation 2, TanStack Query 5, oidc-client-ts 3, i18next, Vitest, Testing Library, MSW ; Spectral 6 ; GitHub Actions.

**Spec:** `docs/PLAN-DIRECTEUR.md` (§8, §9, §10, §12, §13, §14, §15.2 phase 0, annexes A et F).

## Global Constraints

- Backend : Java 25 (LTS), Spring Boot 4 (4.2.1), Spring Modulith, Flyway, PostgreSQL 18 au minimum (`uuidv7()` natif).
- Build backend : **Maven** multi-modules avec wrapper (décision de la direction du 19 décembre 2026, remplace Gradle du §8.4) ; versions centralisées dans le POM parent.
- Monolithe modulaire : un module = un paquet direct de `com.skyrocket.core`, dépendances vérifiées par Spring Modulith ; un schéma PostgreSQL par module, sans jointure ni clé étrangère entre schémas.
- Multi-locataire : colonne `tenant_id` + RLS (`FORCE ROW LEVEL SECURITY`) ; l'application se connecte avec un rôle non propriétaire ; sans locataire, aucune ligne (échec fermé).
- APIs : `/api/v1`, propriétés en camelCase, énumérations en `UPPER_SNAKE_CASE`, montants en chaîne décimale avec leur devise (`{ "amount": "1685000", "currency": "GNF" }`), listes paginées par curseur (`items`, `nextCursor`), liens `_links` (HAL).
- Erreurs RFC 9457 (`application/problem+json`) avec `type` = `https://api.skyrocket.example/problems/{slug}`, `title`, `status`, `detail`, `instance`, `code` stable, `retryable`, `errors[{pointer, code, message}]`, `remediation[{action, description, method?, href?}]`, `traceId`.
- Contrats : `x-agent-risk` obligatoire (`read`, `low`, `high`, `critical`), `operationId` camelCase verbe + nom, description d'au moins 80 caractères, exemples, erreurs documentées en *Problem Details*, `Idempotency-Key` sur les `POST` non idempotents, pagination par curseur sur les listes.
- Découverte : `/.well-known/api-catalog` (RFC 9727, `application/linkset+json`), `/.well-known/oauth-protected-resource` (RFC 9728), `/llms.txt`, `/openapi/{module}.json`, `/openapi/all.json`, `/api/v1/glossary`.
- Bilinguisme : français et anglais ; le français est la langue par défaut et de référence.
- GNF : pas de décimale ; total de quittance arrondi à la centaine, mode `HALF_UP` (décision n°21, mode à confirmer ⚠️).
- Frontend : aucun import direct entre microfrontends ; un microfrontend en panne ne fait pas tomber le shell ; budgets : shell ≤ 150 Ko compressés au chargement initial, ≤ 250 Ko par microfrontend.
- Rôles (realm Keycloak) : `PRODUCT_DESIGNER` (DT), `LEGAL_REVIEWER` (DJ), `TENANT_ADMIN` (ADM), `UNDERWRITER` (AG), `BROKER` (CO), `CLAIMS_HANDLER` (GS), `RISK_CARRIER`, `PLATFORM_ADMIN`.
- Identifiants : UUID v7.

## Review Focus

1. Connexion du pool réutilisée par une requête sans locataire après une requête avec locataire : elle ne doit voir aucune ligne (test dans la tâche 4).
2. `limit` hors bornes (0, 1000) ou `cursor` illisible : réponse 400 `VALIDATION_FAILED`, jamais 500 (test dans la tâche 4).
3. `Accept-Language` non pris en charge (`pu`) ou régional (`en-US`) : repli sur le français, `en-US` servi en anglais (test dans la tâche 5).
4. Revendication `tenant_id` absente ou qui n'est pas un UUID : 403 `TENANT_CONTEXT_MISSING`, jamais 500 (test dans la tâche 5).
5. Microfrontend distant indisponible : le shell reste utilisable et affiche un message localisé (test dans la tâche 8).

---

### Task 1: Règles d'API agent-ready, Spectral et premiers contrats

**Files:**
- Create: `docs/api-guidelines.md`, `tools/spectral/package.json`, `tools/spectral/.spectral.yaml`, `tools/spectral/functions/descriptionMinLength.js` (si une fonction maison est nécessaire), `tools/spectral/test/fixtures/valid.yaml`, `tools/spectral/test/fixtures/invalid.yaml`, `tools/spectral/test/run-tests.mjs`
- Create: `contracts/openapi/platform.yaml` (découverte, glossaire), `contracts/openapi/catalog.yaml` (catalogue), `contracts/README.md`

**Interfaces:**
- Produces: règles Spectral nommées `skyrocket-operation-id-verb-noun`, `skyrocket-operation-description-min-length`, `skyrocket-agent-risk-required`, `skyrocket-agent-risk-values`, `skyrocket-error-responses-problem-json`, `skyrocket-response-examples`, `skyrocket-post-idempotency-key`, `skyrocket-list-cursor-pagination` ; commande `npm test` dans `tools/spectral` ; contrats `platform.yaml` (`getApiCatalog`, `getProtectedResourceMetadata`, `getLlmsTxt`, `getModuleOpenApi`, `getAllOpenApi`, `listGlossaryTerms`) et `catalog.yaml` (`listCatalogProducts`, `getCatalogProductVersion`), schémas `Problem`, `GlossaryTerm`, `GlossaryTermPage`, `CatalogProduct`, `CatalogProductPage`, `CatalogProductVersion`.

- [ ] **Step 1: Write the failing test** — `run-tests.mjs` lance Spectral sur chaque fixture et vérifie : `valid.yaml` → 0 erreur ; `invalid.yaml` → au moins une erreur pour chacune des 8 règles ci-dessus ; puis lint de `contracts/openapi/*.yaml` → 0 erreur.
- [ ] **Step 2: Run test to verify it fails** — Run: `cd tools/spectral && npm install && npm test` — Expected: FAIL (règles absentes, fixture invalide non détectée).
- [ ] **Step 3: Implement** `.spectral.yaml` (étend `spectral:oas`), puis les contrats. `listCatalogProducts` : `GET /api/v1/catalog/products`, paramètres `cursor`, `limit` (1–200, défaut 50), en-tête `Accept-Language` ; `getCatalogProductVersion` : `GET /api/v1/catalog/products/{code}/versions/{version}` ; `listGlossaryTerms` : `GET /api/v1/glossary` (`cursor`, `limit` 1–200, défaut 200). Erreurs 400/401/403/404 en `application/problem+json` (`$ref: Problem`).
- [ ] **Step 4: Run test to verify it passes** — Run: `cd tools/spectral && npm test` — Expected: PASS, « 0 errors » sur les contrats.
- [ ] **Step 5: Commit** — `feat(contracts): règles Spectral agent-ready et contrats plateforme et catalogue`

### Task 2: Build Maven et noyau partagé

**Files:**
- Create: `backend/pom.xml` (parent), `backend/.mvn/wrapper/maven-wrapper.properties`, `backend/mvnw`, `backend/mvnw.cmd`, `backend/shared-kernel/pom.xml`
- Create: `backend/shared-kernel/src/main/java/com/skyrocket/kernel/money/{CurrencyCode,Money,RoundingRule}.java`, `.../kernel/id/Ids.java`, `.../kernel/error/{ErrorCode,BusinessException,FieldViolation,Remediation}.java`
- Test: `backend/shared-kernel/src/test/java/com/skyrocket/kernel/money/{MoneyTest,RoundingRuleTest}.java`, `.../id/IdsTest.java`, `.../error/ErrorCodeTest.java`

**Interfaces:**
- Produces:
  - `enum CurrencyCode { GNF(0), XOF(0), USD(2), EUR(2); int decimals() }`
  - `record Money(BigDecimal amount, CurrencyCode currency)` : `static Money of(String amount, CurrencyCode)`, `Money plus(Money)`, `Money minus(Money)`, `Money times(BigDecimal)`, `Money round(RoundingRule)`, `String amountAsString()` (chaîne décimale sans exposant ni zéros superflus) ; devises différentes → `IllegalArgumentException`.
  - `record RoundingRule(BigDecimal increment, RoundingMode mode)` : `static RoundingRule GNF_INVOICE_TOTAL` = incrément 100, `HALF_UP` ; `BigDecimal apply(BigDecimal)`.
  - `final class Ids { static UUID newId() }` (UUID v7).
  - `enum ErrorCode { VALIDATION_FAILED(400,false), AUTHENTICATION_REQUIRED(401,false), ACCESS_DENIED(403,false), TENANT_CONTEXT_MISSING(403,false), RESOURCE_NOT_FOUND(404,false), INTERNAL_ERROR(500,true) ; int status(); boolean retryable(); String slug() }` (`slug` = code en minuscules à tirets).
  - `class BusinessException extends RuntimeException { ErrorCode code(); List<FieldViolation> violations(); List<Remediation> remediation() }`, `record FieldViolation(String pointer, String code, String message)`, `record Remediation(String action, String description, String method, String href)`.

- [ ] **Step 1: Write the failing tests** — `MoneyTest` : `Money.of("1450000", GNF).plus(Money.of("235000", GNF)).amountAsString()` = `"1685000"` ; addition GNF + XOF lève `IllegalArgumentException`. `RoundingRuleTest` : `GNF_INVOICE_TOTAL.apply(1685049)` = `1685000`, `apply(1685050)` = `1685100`, `apply(1685000)` = `1685000`. `IdsTest` : version 7, variante IETF, 1 000 identifiants successifs strictement croissants. `ErrorCodeTest` : `TENANT_CONTEXT_MISSING.slug()` = `"tenant-context-missing"`, `status()` = 403.
- [ ] **Step 2: Run to verify failure** — Run: `cd backend && ./mvnw -q -pl shared-kernel test` — Expected: FAIL de compilation (classes absentes).
- [ ] **Step 3: Implement** le POM parent (import des BOM `spring-boot-dependencies` 4.2.1, `spring-modulith-bom` 2.2.0, `testcontainers-bom` 2.0.5 ; `maven.compiler.release` 25 ; enforcer : Java ≥ 25, Maven ≥ 3.9) et les classes ; `Ids` s'appuie sur `com.github.f4b6a3:uuid-creator` 6.1.1.
- [ ] **Step 4: Run to verify pass** — Run: `cd backend && ./mvnw -q -pl shared-kernel test` — Expected: BUILD SUCCESS.
- [ ] **Step 5: Commit** — `feat(backend): build Maven multi-modules et noyau partagé (Money, UUID v7, codes d'erreur)`

### Task 3: Application core-platform, erreurs RFC 9457, sécurité et découverte

**Files:**
- Create: `backend/core-platform/pom.xml`, `.../core/CorePlatformApplication.java`, `.../core/common/package-info.java` (module ouvert), `.../core/common/web/{ProblemDetailsAdvice,ProblemFactory}.java`, `.../core/common/security/{SecurityConfig,ProblemAuthenticationEntryPoint,ProblemAccessDeniedHandler}.java`, `.../core/common/tenancy/{TenantContext,TenantResolutionFilter}.java`, `.../core/discovery/{DiscoveryController,OpenApiDocuments}.java`, `backend/core-platform/src/main/resources/{application.yml,discovery/llms.txt}`
- Test: `.../core/ModularityTest.java`, `.../core/discovery/DiscoveryControllerTest.java`, `.../core/common/web/ProblemDetailsAdviceTest.java`

**Interfaces:**
- Consumes: `ErrorCode`, `BusinessException` (tâche 2) ; contrats `contracts/openapi/*.yaml` (tâche 1), copiés dans `classpath:openapi/` au build.
- Produces: `TenantContext.current(): Optional<UUID>`, `TenantContext.runAs(UUID, Runnable)` ; filtre qui lit la revendication JWT `tenant_id` ; propriété `skyrocket.api.base-url`, `skyrocket.api.problem-base-uri`, `skyrocket.security.issuer-uri` ; points publics `/.well-known/**`, `/llms.txt`, `/openapi/**`, `/api/v1/glossary`, `/actuator/health/**`.

- [ ] **Step 1: Write the failing tests** — `ModularityTest` : `ApplicationModules.of(CorePlatformApplication.class).verify()`. `DiscoveryControllerTest` : `GET /.well-known/api-catalog` → 200, `application/linkset+json`, `linkset[0].service-desc[0].href` finit par `/openapi/all.json` ; `GET /.well-known/oauth-protected-resource` → `authorization_servers[0]` = issuer ; `GET /llms.txt` → `text/markdown`, contient `/api/v1/catalog/products` ; `GET /openapi/catalog.json` → `openapi` = `3.1.0` ; `GET /openapi/all.json` contient les chemins des deux contrats ; `GET /openapi/inconnu.json` → 404 *Problem* `RESOURCE_NOT_FOUND`. `ProblemDetailsAdviceTest` : une `BusinessException(VALIDATION_FAILED)` levée par un contrôleur de test → 400, `code`, `retryable=false`, `errors[0].pointer`, `traceId` présent ; requête sans jeton sur `/api/v1/catalog/products` → 401 *Problem* `AUTHENTICATION_REQUIRED`.
- [ ] **Step 2: Run to verify failure** — Run: `cd backend && ./mvnw -q -pl core-platform -am test` — Expected: FAIL de compilation.
- [ ] **Step 3: Implement** ; `all.json` fusionne `paths` et `components.schemas` des contrats (doublon de chemin ou de schéma différent → échec au démarrage).
- [ ] **Step 4: Run to verify pass** — Run: `cd backend && ./mvnw -q -pl core-platform -am test` — Expected: BUILD SUCCESS.
- [ ] **Step 5: Commit** — `feat(core): application modulaire, erreurs RFC 9457, sécurité OAuth2 et découverte agent-ready`

### Task 4: Persistance, isolation des locataires et glossaire

**Files:**
- Create: `.../core/common/tenancy/TenantAwareDataSource.java`, `.../core/common/web/CursorPage.java`, `.../core/referential/{GlossaryController,GlossaryRepository,GlossaryTerm}.java`
- Create: `backend/core-platform/src/main/resources/db/migration/common/V2026_12_19_0900__roles_et_schemas.sql`, `.../referential/V2026_12_19_0910__glossaire.sql` (toutes les lignes de l'annexe A), `.../org/V2026_12_19_0920__locataires.sql`, `.../product/V2026_12_19_0930__catalogue.sql`
- Test: `.../core/support/PostgresTestcontainer.java`, `.../core/common/tenancy/TenantIsolationTest.java`, `.../core/referential/GlossaryApiTest.java`

**Interfaces:**
- Consumes: `TenantContext` (tâche 3).
- Produces: Flyway (rôle propriétaire) avec des versions horodatées et un dossier par module ; rôle applicatif `${appUser}` sans `BYPASSRLS` ; tables `org.tenant(id, code, name, created_at)`, `product.product(id, tenant_id, code, line_of_business, jurisdiction, name jsonb, created_at, version)`, `product.product_version(id, tenant_id, product_id, number, status, commercial_start, published_at, version)` avec politique `tenant_isolation` (`tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid`) et `FORCE ROW LEVEL SECURITY` ; `referential.glossary_term(api_term, label_fr, label_en, remark_fr, remark_en, sort_order)` ; `record CursorPage<T>(List<T> items, String nextCursor)` ; `CursorPage.Request.of(String cursor, Integer limit, int defaultLimit, int maxLimit)` qui lève `BusinessException(VALIDATION_FAILED)`.
- `TenantAwareDataSource` exécute `select set_config('app.tenant_id', ?, false)` à chaque emprunt de connexion (UUID du locataire courant ou chaîne vide).

- [ ] **Step 1: Write the failing tests** — `TenantIsolationTest` (Testcontainers `postgres:18-alpine`) : produits des locataires A et B insérés par le rôle propriétaire ; en tant que A → seulement ceux de A ; sans locataire → 0 ligne ; pool d'une seule connexion : requête A puis requête sans locataire → 0 ligne ; le rôle applicatif sans `set_config` → 0 ligne. `GlossaryApiTest` : `GET /api/v1/glossary` sans jeton → 200, terme `quote` avec `labels.fr` = `Devis` ; `limit=10` → 10 éléments et `nextCursor` ; la page suivante commence par un autre terme ; `limit=0`, `limit=1000`, `cursor=%%%` → 400 `VALIDATION_FAILED` avec `errors[0].pointer`.
- [ ] **Step 2: Run to verify failure** — Run: `cd backend && ./mvnw -q -pl core-platform -am verify` — Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run to verify pass** — même commande — Expected: BUILD SUCCESS.
- [ ] **Step 5: Commit** — `feat(core): schémas par module, isolation RLS des locataires et glossaire`

### Task 5: API du catalogue publié et conformité au contrat

**Files:**
- Create: `.../core/product/{CatalogController,CatalogRepository,CatalogProduct,CatalogProductVersion,LocalizedText}.java`, `backend/core-platform/src/main/resources/db/dev-seed/V2026_12_19_1000__donnees_dev.sql`, `application-dev.yml`
- Test: `.../core/product/CatalogApiTest.java`, `.../core/ContractConformanceTest.java`

**Interfaces:**
- Consumes: `TenantContext`, `CursorPage` (tâches 3 et 4) ; `catalog.yaml` (tâche 1).
- Produces: `GET /api/v1/catalog/products` (versions `PUBLISHED` uniquement, la plus récente par produit, triées par code) et `GET /api/v1/catalog/products/{code}/versions/{version}` ; `name` résolu selon `Accept-Language` (`fr` par défaut, en-tête `Content-Language`) ; `_links.self` et `_links.version`. Locataire de développement : `0193f6d0-0000-7000-8000-000000000001` (code `SKYROCKET`), produits `AUTO-PART-GN`, `DEUX-TROIS-ROUES-GN`, `MRH-GN` en version `0.1` publiée.

- [ ] **Step 1: Write the failing tests** — `CatalogApiTest` : JWT du locataire A → seuls les produits publiés de A (pas les brouillons, pas B) ; `Accept-Language: en-US` → nom anglais ; `Accept-Language: pu` → nom français ; version de B demandée par A → 404 `RESOURCE_NOT_FOUND` ; JWT sans `tenant_id` ou avec `tenant_id=abc` → 403 `TENANT_CONTEXT_MISSING`. `ContractConformanceTest` : chaque couple (méthode, chemin) des contrats a un gestionnaire Spring, et chaque gestionnaire sous `/api/`, `/.well-known/`, `/openapi/`, `/llms.txt` figure dans un contrat.
- [ ] **Step 2: Run to verify failure** — Run: `cd backend && ./mvnw -q -pl core-platform -am verify` — Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run to verify pass** — même commande — Expected: BUILD SUCCESS.
- [ ] **Step 5: Commit** — `feat(product): catalogue publié par locataire, bilingue, conforme au contrat`

### Task 6: Environnement local (PostgreSQL 18, Keycloak) et test de fumée

**Files:**
- Create: `infra/docker-compose/compose.yaml`, `infra/docker-compose/postgres/init.sql`, `infra/docker-compose/keycloak/realm-skyrocket.json`, `infra/docker-compose/smoke-test.sh`, `infra/docker-compose/README.md`

**Interfaces:**
- Consumes: profil `dev` et données de développement (tâche 5).
- Produces: realm `skyrocket` ; clients `skyrocket-backoffice` (public, PKCE, `http://localhost:3000/*`) et `skyrocket-dev-cli` (mots de passe, développement seulement) ; utilisateurs `dt`, `dj`, `adm`, `agent`, `courtier`, `sinistres` (mot de passe `skyrocket`) portant l'attribut `tenant_id` du locataire de développement et le rôle de leur profil ; mappeur qui place `tenant_id` dans le jeton d'accès.

- [ ] **Step 1: Write the failing test** — `smoke-test.sh` : découverte OIDC du realm → 200 ; jeton de `agent` par `skyrocket-dev-cli` ; `GET http://localhost:8080/api/v1/catalog/products` avec ce jeton → 3 éléments ; sans jeton → 401.
- [ ] **Step 2: Run to verify failure** — Run: `bash infra/docker-compose/smoke-test.sh` — Expected: FAIL (aucun service).
- [ ] **Step 3: Implement**, démarrer `docker compose up -d` puis `./mvnw -pl core-platform spring-boot:run -Dspring-boot.run.profiles=dev`.
- [ ] **Step 4: Run to verify pass** — même commande — Expected: « smoke test OK ».
- [ ] **Step 5: Commit** — `feat(infra): environnement local PostgreSQL 18 et Keycloak, test de fumée`

### Task 7: Espace de travail frontend et bibliothèques partagées

**Files:**
- Create: `frontend/{package.json,pnpm-workspace.yaml,nx.json,tsconfig.base.json,vitest.shared.ts}`, `frontend/packages/i18n/**`, `frontend/packages/api-client/**`, `frontend/packages/design-system/**`, `frontend/packages/mfe-runtime/**`, `frontend/packages/auth/**`

**Interfaces:**
- Produces:
  - `@skyrocket/i18n` : `type Locale = 'fr' | 'en'`, `resolveLocale(input?: string): Locale`, `createI18n(locale, resources)`, `formatMoney(money: { amount: string; currency: string }, locale: Locale): string`, ressources communes fr/en.
  - `@skyrocket/api-client` : types générés depuis `contracts/openapi/catalog.yaml` et `platform.yaml` (openapi-typescript), `createApiClient({ baseUrl, getAccessToken, locale })` avec `listCatalogProducts({ cursor?, limit? })`, `listGlossaryTerms(...)` ; `class ApiProblemError extends Error { problem: Problem }`.
  - `@skyrocket/design-system` : `tokens.css` (variables CSS), `ThemeProvider({ theme })`, `type TenantTheme = { brandName; primaryColor; logoUrl? }`, composants `Button`, `MoneyText`, `StatusBadge`, `PageHeader`.
  - `@skyrocket/mfe-runtime` : `type MicrofrontendProps = { apiBaseUrl: string; locale: Locale; getAccessToken(): Promise<string | undefined>; basePath: string }`, `RemoteBoundary({ name, children })` (Suspense + limite d'erreur, message localisé).
  - `@skyrocket/auth` : `createAuth(config)` (oidc-client-ts, PKCE), `AuthProvider`, `useAuth(): { user, roles, login, logout, getAccessToken }`.

- [ ] **Step 1: Write the failing tests** — `resolveLocale('en-US')` = `'en'`, `resolveLocale('pu')` = `'fr'` ; `formatMoney({ amount: '1685000', currency: 'GNF' }, 'fr')`, espaces normalisés, = `1 685 000 FG` ; `createApiClient` (MSW) envoie `Authorization: Bearer …` et `Accept-Language`, et transforme une réponse *Problem* en `ApiProblemError` dont `problem.code` = `TENANT_CONTEXT_MISSING` ; `RemoteBoundary` affiche « Module indisponible » quand l'enfant lève une erreur ; `ThemeProvider` pose `--sr-color-primary`.
- [ ] **Step 2: Run to verify failure** — Run: `cd frontend && pnpm install && pnpm nx run-many -t test` — Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run to verify pass** — Run: `cd frontend && pnpm nx run-many -t test typecheck` — Expected: PASS.
- [ ] **Step 5: Commit** — `feat(frontend): espace pnpm/Nx et bibliothèques partagées (i18n, client d'API, design system, runtime)`

### Task 8: Shell et microfrontend du catalogue

**Files:**
- Create: `frontend/apps/shell/**` (Rsbuild, hôte Module Federation 2), `frontend/apps/mfe-product-studio/**` (distant, expose `./App`), `frontend/scripts/check-bundle-budget.mjs`

**Interfaces:**
- Consumes: paquets de la tâche 7.
- Produces: shell sur le port 3000 (connexion OIDC, navigation selon le rôle, bascule fr/en, thème du locataire), distant `mfe_product_studio` sur le port 3001 (`mf-manifest.json`), route `/produits/catalogue` qui affiche le catalogue publié.

- [ ] **Step 1: Write the failing tests** — navigation : `PRODUCT_DESIGNER` voit « Usine à produits », `CLAIMS_HANDLER` ne la voit pas ; distant en erreur → le shell reste affiché avec « Module indisponible » ; page catalogue (MSW) affiche les trois produits et le message du *Problem* en cas d'erreur ; en anglais, les libellés sont en anglais.
- [ ] **Step 2: Run to verify failure** — Run: `cd frontend && pnpm nx run-many -t test` — Expected: FAIL.
- [ ] **Step 3: Implement**, puis le contrôle des budgets (gzip du JS initial).
- [ ] **Step 4: Run to verify pass** — Run: `cd frontend && pnpm nx run-many -t test typecheck build && node scripts/check-bundle-budget.mjs` — Expected: PASS, budgets respectés.
- [ ] **Step 5: Commit** — `feat(frontend): shell Module Federation et microfrontend du catalogue`

### Task 9: ADR, intégration continue et documentation

**Files:**
- Create: `docs/adr/README.md` (index des 22 ADR de l'annexe F), `docs/adr/0000-modele.md`, `docs/adr/0001-monolithe-modulaire.md`, `0002-contract-first-openapi.md`, `0007-multi-locataire-rls.md`, `0008-keycloak.md`, `0009-hal-forms-et-rfc-9457.md`, `0014-microfrontends.md`, `0021-internationalisation.md`, `0023-maven.md`, `.github/workflows/ci.yml`
- Modify: `README.md`, `docs/PLAN-DIRECTEUR.md` (§8.4 et §14 : Maven ; annexe I)

- [ ] **Step 1: Write the check** — `ci.yml` : jobs `contracts` (Spectral), `backend` (`./mvnw -B verify`, Java 25 Temurin), `frontend` (pnpm, Node 22 : test, typecheck, build, budgets).
- [ ] **Step 2: Run the CI commands locally** — Run: `(cd tools/spectral && npm test) && (cd backend && ./mvnw -B -q verify) && (cd frontend && pnpm nx run-many -t test typecheck build && node scripts/check-bundle-budget.mjs)` — Expected: PASS.
- [ ] **Step 3: Commit** — `docs(adr): premières ADR ; ci: intégration continue contrats, backend et frontend`
