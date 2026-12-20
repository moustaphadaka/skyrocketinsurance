# Phase 1E — Référentiels communs : plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Constituer les référentiels du §11.5 sous une forme unique (listes de codes), les servir par une API publique, les faire tenir à jour par l'administration de la plateforme par import et export Excel, et les montrer dans un nouveau microfrontend d'administration.

**Architecture:** Schéma `referential` : `code_list` (définition, attributs déclarés, statut de validation, révision) et `code_list_item` (code par juridiction, parent dans la même liste ou dans une liste parente, libellés bilingues, attributs, validité). Les listes sont communes à tous les locataires (pas de RLS), lisibles par tous, modifiables par le seul rôle `PLATFORM_ADMIN` en remplaçant les éléments d'une liste pour une juridiction depuis un classeur, avec `If-Match` sur la révision. Le contrôle de taille des classeurs (1 Mio, 4 Mio décompressé) devient commun avec l'import des tables de décision. Le microfrontend `mfe-admin` (port 3002, monté sous `/administration`) affiche les listes et leurs éléments.

**Tech Stack:** Java 25, Spring Boot 4.2, JdbcClient, Flyway, PostgreSQL 18, Apache POI 5.5.1 ; React 19, TanStack Query 5, Module Federation 2, Rsbuild, MSW, Vitest, Playwright.

**Spec:** `docs/PLAN-DIRECTEUR.md` — §11.5 (référentiels à constituer), §10.3 (schéma `referential`), §8.5 (`mfe-admin`), §3 (Administration globale), risque n°9 (§16), §4.2 (listes de valeurs liées aux référentiels).

## Global Constraints

- Maven, pas Gradle ; Java 25 ; Jackson 3 (`tools.jackson.*`).
- Contract-first : chaque route est décrite dans `contracts/openapi/*.yaml`, conforme aux règles Spectral ; la méthode Java porte le nom de l'`operationId`.
- Erreurs en RFC 9457 avec messages français et anglais ; pointeurs `/workbook/{feuille}/{cellule}` pour les classeurs.
- Aucune valeur réglementaire présumée (§11.3) : une liste dont le contenu n'est pas validé par la Direction Juridique porte le statut `TO_VALIDATE` et le dit dans l'interface.
- Écrans et messages en français et en anglais ; accessibilité (rôles, noms accessibles) comme dans l'atelier.
- Budget de taille : 150 Ko gzip pour le shell ; 250 Ko pour chaque microfrontend.

## Review Focus

1. Classeur d'une autre liste ou d'une autre juridiction importé par erreur : refusé, avec la cellule en cause.
2. Parent absent, en double, ou cycle dans une liste hiérarchique : refusé avant tout remplacement.
3. Remplacement concurrent (deux administrateurs) : 412 pour le second, jamais de mélange des deux classeurs.
4. Élément supprimé par un import alors qu'il est le parent d'éléments d'une liste enfant (marque d'un modèle) : refusé.
5. Attribut déclaré de type nombre ou date saisi en texte dans Excel : refusé cellule par cellule.

---

### Task 1: Schéma, données initiales et lecture des listes

**Files:**
- Create: `backend/core-platform/src/main/resources/db/migration/referential/V2026_12_21_0900__listes_de_reference.sql`
- Create: `backend/core-platform/src/main/java/com/skyrocket/core/referential/CodeList.java`, `CodeListItem.java`, `ReferentialRepository.java`
- Test: `backend/core-platform/src/test/java/com/skyrocket/core/referential/ReferentialRepositoryTest.java`

**Interfaces:**
- Produces:
  - `record CodeList(UUID id, String code, LocalizedText label, LocalizedText description, String parentList, List<Attribute> attributes, ValidationStatus status, String source, long revision)` with `record Attribute(String code, AttributeType type, LocalizedText label, boolean required)`, `enum AttributeType {TEXT, NUMBER, DATE, BOOLEAN}`, `enum ValidationStatus {VALIDATED, TO_VALIDATE}`.
  - `record CodeListItem(String code, String jurisdiction, String parentCode, LocalizedText label, Map<String, Object> attributes, LocalDate validFrom, LocalDate validTo, int rank)`.
  - `ReferentialRepository`: `List<CodeList> lists()`, `Optional<CodeList> list(String code)`, `List<CodeListItem> items(String list, ItemQuery query)` with `record ItemQuery(String jurisdiction, String parent, String text, int afterRank, int limit)`, `Set<String> codes(String list, String jurisdiction)`, `long replace(String list, String jurisdiction, List<CodeListItem> items, long expectedRevision)` (returns the new revision; `OptimisticLockingFailureException` if the revision moved).

- [ ] **Step 1:** tests `les_listes_initiales_sont_chargees` (ADMIN_DIVISION, USAGE_CATEGORY, VEHICLE_KIND, VEHICLE_MAKE, VEHICLE_MODEL, DOCUMENT_TYPE, HOLIDAY ; USAGE_CATEGORY `TO_VALIDATE`), `le_decoupage_de_la_guinee_compte_8_regions_33_prefectures_et_5_communes_de_conakry`, `les_elements_se_filtrent_par_parent_et_par_texte_sans_tenir_compte_des_accents`, `remplacer_les_elements_incremente_la_revision`, `un_remplacement_sur_une_revision_perimee_echoue`.
- [ ] **Step 2:** run, expect failure (tables absent).
- [ ] **Step 3:** migration and repository. `code_list_item` primary key `(list_code, jurisdiction, code)`; jurisdiction `^[A-Z]{2}$` or `*` (toutes juridictions); parent foreign key `(parent_list, jurisdiction, parent_code)` vers `code_list_item`, `deferrable initially deferred`; text search with `unaccent`-free normalisation done in Java (lower case, accents removed) on a stored `search_text` column. Seeds: régions (BOKE, CONAKRY, FARANAH, KANKAN, KINDIA, LABE, MAMOU, NZEREKORE), 33 préfectures, communes de Conakry (KALOUM, DIXINN, MATAM, RATOMA, MATOTO) ; catégories d'usage, genres de véhicules, types de pièces et jours fériés fixes de 2027 au statut `TO_VALIDATE` ; marques usuelles ; modèles vides. Grants: `select` on both tables, `insert, update, delete` on items, `update` on lists.
- [ ] **Step 4:** run, expect PASS.
- [ ] **Step 5:** commit `feat(referential): listes de codes communes et découpage administratif de la Guinée`.

### Task 2: API de lecture des référentiels

**Files:**
- Create: `backend/core-platform/src/main/java/com/skyrocket/core/referential/ReferentialController.java`, `ReferentialViews.java`
- Modify: `contracts/openapi/platform.yaml`, `backend/core-platform/src/main/java/com/skyrocket/core/common/security/SecurityConfig.java` (GET public)
- Test: `backend/core-platform/src/test/java/com/skyrocket/core/referential/ReferentialApiTest.java`

**Interfaces:**
- Produces: `GET /api/v1/referentials` (`listReferentials`), `GET /api/v1/referentials/{list}` (`getReferential`, ETag = révision), `GET /api/v1/referentials/{list}/items?jurisdiction=&parent=&q=&cursor=&limit=` (`listReferentialItems`), libellés dans la langue demandée (`label`), `labels` bilingues, `_links`.

- [ ] **Step 1:** tests: listes publiques sans jeton ; détail avec attributs et ETag ; éléments d'une juridiction, d'un parent, recherche « nzere » trouve Nzérékoré ; pagination par curseur ; liste inconnue 404 ; juridiction mal formée 400 `/query/jurisdiction`.
- [ ] **Step 2:** run, expect failure.
- [ ] **Step 3:** controller, views, contract (schémas `Referential`, `ReferentialPage`, `ReferentialItem`, `ReferentialItemPage`, `ReferentialAttribute`), public GET.
- [ ] **Step 4:** run with `ContractConformanceTest`, `OpenApiDocumentsTest` and Spectral, expect PASS.
- [ ] **Step 5:** commit `feat(referential): API publique des référentiels`.

### Task 3: Import et export Excel d'une liste

**Files:**
- Create: `backend/core-platform/src/main/java/com/skyrocket/core/common/xlsx/WorkbookGuard.java`, `backend/core-platform/src/main/java/com/skyrocket/core/referential/ReferentialWorkbook.java`, `ReferentialService.java`
- Modify: `DecisionTableWorkbook.java` (use `WorkbookGuard`), `ReferentialController.java`, `contracts/openapi/platform.yaml`
- Test: `ReferentialWorkbookTest.java`, `ReferentialImportApiTest.java`, `WorkbookGuardTest.java`

**Interfaces:**
- Produces: `WorkbookGuard.open(byte[]) : Workbook` (1 Mio, 4 Mio décompressé, violations `/workbook`) ; `ReferentialWorkbook.write(CodeList, String jurisdiction, List<CodeListItem>, String language) : byte[]` and `read(CodeList, byte[]) : Sheet` with `record Sheet(String list, String jurisdiction, List<CodeListItem> items)` ; `GET /api/v1/referentials/{list}/workbook?jurisdiction=` (`exportReferential`, public) ; `PUT` same path (`importReferential`, `PLATFORM_ADMIN`, `If-Match` = révision, 428 sans).
- Format : feuille 0 « Éléments » / "Items" : Code, Parent, Libellé (français), Libellé (anglais), une colonne par attribut déclaré, Valide du, Valide au ; feuille 1 « Propriétés » / "Properties" : B1 code de la liste, B2 juridiction. Lecture par position.

- [ ] **Step 1:** tests du classeur (aller-retour sans perte ; nombre et date typés ; cellule date refusée pour un attribut texte ; code en double ; parent absent ; cycle ; classeur d'une autre liste ou d'une autre juridiction refusé en B1 ou B2) ; tests d'API (export public ; import refusé sans `PLATFORM_ADMIN` 403, sans `If-Match` 428, révision périmée 412 ; import qui supprime une marque encore parente d'un modèle refusé 409 `IN_USE` ; import réussi : nouvelle révision, journal `REFERENTIAL_UPDATED`).
- [ ] **Step 2:** run, expect failure.
- [ ] **Step 3:** `WorkbookGuard` extrait de `DecisionTableWorkbook` (ses tests restent verts) ; classeur ; service (politique, précondition, lecture, contrôle des enfants, remplacement, audit).
- [ ] **Step 4:** run the referential and decision-table tests, conformance and Spectral, expect PASS.
- [ ] **Step 5:** commit `feat(referential): import et export Excel des référentiels`.

### Task 4: Client API

**Files:**
- Modify: `frontend/packages/api-client/src/{types.ts,client.ts,index.ts,generated/platform.ts}`
- Test: `frontend/packages/api-client/src/client.test.ts`

**Interfaces:**
- Produces: types `Referential`, `ReferentialItem`, `ReferentialAttribute` ; `listReferentials()`, `getReferential(code)` (renvoie `{referential, etag}`), `listReferentialItems(code, {jurisdiction, parent, q, cursor, limit})`, `exportReferential(code, jurisdiction) : Blob`, `importReferential(code, jurisdiction, file, etag)`.

- [ ] **Step 1:** tests du client (en-têtes Accept et If-Match, paramètres de requête).
- [ ] **Step 2:** run, expect failure. **Step 3:** implement, regenerate. **Step 4:** `pnpm -s generate && pnpm -s check-generated && pnpm exec vitest run`, expect PASS.
- [ ] **Step 5:** commit `feat(api-client): référentiels`.

### Task 5: Microfrontend d'administration et écrans des référentiels

**Files:**
- Create: `frontend/apps/mfe-admin/` (package.json, rsbuild.config.ts, tsconfig.json, vitest.config.ts, `src/{App.tsx,api.ts,i18n.ts,admin.css,referentials/*}`)
- Modify: `frontend/apps/shell/src/{remotes.ts,federated-remotes.ts,navigation.ts,i18n.ts}`, `frontend/apps/shell/rsbuild.config.ts`, `frontend/scripts/{browser-support.mjs,check-bundle-budget.mjs}`
- Test: `frontend/apps/mfe-admin/src/referentials/referentials.test.tsx`, shell navigation tests

**Interfaces:**
- Consumes: Task 4 client.
- Produces: module shell `admin` (`/administration`, entrée `/administration/referentiels`, rôles `PLATFORM_ADMIN`, `TENANT_ADMIN`) ; pages `ReferentialsPage` (tableau des listes, statut « À valider ») et `ReferentialPage` (juridiction, fil d'Ariane des parents, recherche, éléments, export ; import pour `PLATFORM_ADMIN`).

- [ ] **Step 1:** tests : la liste des référentiels affiche « À valider » ; Guinée → Conakry → 5 communes ; la recherche filtre ; l'import n'est proposé qu'à `PLATFORM_ADMIN` ; un import refusé liste les cellules ; un import réussi annonce le nombre d'éléments.
- [ ] **Step 2:** run, expect failure. **Step 3:** implement. **Step 4:** `cd frontend && pnpm verify && pnpm budget`, expect PASS.
- [ ] **Step 5:** commit `feat(admin): microfrontend d'administration et écrans des référentiels`.

### Task 6: Parcours, ADR-0026 et documentation

**Files:**
- Create: `frontend/scripts/e2e-referentials.mjs`, `docs/adr/0026-referentiels-listes-de-codes.md`
- Modify: `infra/docker-compose/keycloak/realm-skyrocket.json` (utilisateur `plateforme`, rôle `PLATFORM_ADMIN`), `frontend/package.json` (`e2e:referentials`), `docs/adr/README.md`, `docs/PLAN-DIRECTEUR.md` (0.9), `docs/ETAT-AVANCEMENT.md`, `frontend/README.md`, `infra/docker-compose/README.md`

- [ ] **Step 1:** parcours : `plateforme` ouvre Administration → Référentiels → Découpage administratif → Guinée → Conakry (5 communes), exporte, réimporte tel quel (« 46 éléments importés »).
- [ ] **Step 2:** run on the full stack, expect every step ✔.
- [ ] **Step 3:** docs. **Step 4:** `cd tools/docs-site && npm run build`.
- [ ] **Step 5:** commit `test(e2e): parcours des référentiels ; docs: ADR-0026`.

## Closing checks

- `cd backend && ./mvnw -B -q verify`: BUILD SUCCESS.
- `cd tools/spectral && npm run -s lint && npm test`: green.
- `cd frontend && pnpm verify && CHROMIUM_EXECUTABLE=/opt/pw-browsers/chromium pnpm budget`: green.
- `cd frontend/packages/api-client && pnpm -s check-generated`: no diff.
