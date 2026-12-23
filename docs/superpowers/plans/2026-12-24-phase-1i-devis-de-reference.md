# Phase 1, incrément I — devis de référence et tests de propriétés : plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** donner à la Direction Technique l'outillage du critère de sortie de la phase 1. Les devis de référence de la note technique se chargent d'un classeur Excel et deviennent les jeux de tests de la version, qui doit les retrouver à 100 %. Des tests de propriétés (la prime ne diminue pas quand une variable augmente) complètent les cas ponctuels.

**Architecture :**
- **Classeur.** `PricingTestWorkbook` lit et écrit un classeur : une ligne par devis, une colonne par variable, primes attendues par garantie, total, TTC et tolérance.
- **Import.** Il remplace `pricing.tests` d'un brouillon, puis passe par le même chemin que l'enregistrement d'une définition : politique, `If-Match`, lecture, journal.
- **Propriétés.** Elles sont décrites dans `pricing.properties`. `PricingTests` les évalue avec les jeux de tests : un écart devient un constat du contrôle `TESTS`, qui bloque la soumission.
- **Atelier.** L'onglet Tests gagne l'export et l'import du classeur et le résultat des propriétés. L'éditeur des jeux de tests gagne les propriétés.

**Tech Stack:** Java 25, Spring Boot 4.2, Apache POI (déjà présent, garde `WorkbookGuard`), React 19, TanStack Query, MSW, Playwright.

**Spec:** `docs/PLAN-DIRECTEUR.md` :
- §4.3 « Tests et simulations » : jeux de tests obligatoires, devis de référence générés à partir de la note technique et retrouvés à 100 %, tests de propriétés ;
- §13 : non-régression tarifaire sur les devis de référence ;
- §15.2 : critère de sortie de la phase 1.

Les trois produits réels restent bloqués par l'actuariat : notes techniques et devis de référence non fournis. Cet incrément livre l'outil, pas les produits.

## Global Constraints

- Maven, jamais Gradle. Branche `claude/suite-plan-directeur`.
- Classeur : `application/vnd.openxmlformats-officedocument.spreadsheetml.sheet`, 1 Mio au plus (garde commune `WorkbookGuard`).
- Erreurs de classeur : 400 `VALIDATION_FAILED`, avec un pointeur `/workbook/{feuille}/{cellule}` et la cellule citée, comme pour les tables (1D).
- Erreurs de la définition produite : pointeurs `/pricing/tests/{i}/…` de `DefinitionReader`.
- Import : `PUT` avec `If-Match` obligatoire (428 sans, 412 périmé), réservé à qui peut modifier la définition (gabarit `updateDefinition`).
- Journal : `DEFINITION_UPDATED` avec `source: XLSX` et le nombre de jeux de tests.
- Spectral : operationId `exportPricingTests` et `importPricingTests`. Exemples de réponse obligatoires, description d'au moins 80 caractères.
- Textes bilingues français et anglais, i18n côté écran.

## Review Focus

1. Un classeur dont une colonne de variable est inconnue du modèle est refusé, avec la cellule d'en-tête citée, sans rien changer.
2. Une cellule de type incorrect (texte dans une variable numérique, booléen illisible) est refusée avec son adresse.
3. Un import sur une version qui n'est plus en brouillon est refusé (409), comme toute modification ; sans `If-Match` : 428.
4. Une propriété sur une variable non numérique, un test de base inconnu ou des valeurs non croissantes est un constat `PRICING`, pas une erreur 500.
5. Une propriété violée nomme la paire de valeurs et les deux primes ; la version ne peut pas être soumise.

---

### Task 1: Classeur des jeux de tests

**Files:**
- Create : `backend/core-platform/src/main/java/com/skyrocket/core/product/studio/definition/PricingTestWorkbook.java`
- Test : `backend/core-platform/src/test/java/com/skyrocket/core/product/studio/definition/PricingTestWorkbookTest.java`

**Interfaces:**
- Produces :
  - `static byte[] write(PricingModel model, List<PricingTest> tests, List<String> coverages, String language)` ;
  - `static ArrayNode read(byte[] bytes, PricingModel model, List<String> coverages)`. Il rend le JSON `pricing.tests` (format de `DefinitionReader`) ou lève `BusinessException` `VALIDATION_FAILED` avec les cellules fautives.
- Feuille 0 (« Devis » ou « Quotes »). Ligne 1, en-têtes :
  - `Code`, `Libellé (fr)`, `Libellé (en)`, `Formule`, `Options` (codes séparés par « ; ») ;
  - puis un code de variable par colonne ;
  - puis `Prime <GARANTIE>` (« Premium <COVERAGE> ») pour chaque garantie ;
  - enfin `Total`, `TTC` (« All taxes »), `Tolérance` (« Tolerance »).
- Lecture : les en-têtes se lisent par texte, sans tenir compte de la casse ni de la langue. Les lignes vides sont ignorées. Les valeurs suivent le type de la variable :
  - NUMBER : nombre ou texte numérique ;
  - TEXT : texte, nombre entier lu comme texte ;
  - BOOLEAN : `VRAI`/`FAUX`, `TRUE`/`FALSE`, `oui`/`non`, `yes`/`no`, booléen Excel.
- Une prime de garantie vide n'est pas attendue (absente de `expected.coverages`). Une cellule `TTC` vide signifie aucune TTC attendue. Une tolérance vide vaut 0.

- [ ] **Step 1:** tests :
  - `ecrire_puis_relire_rend_les_memes_jeux_de_tests` ;
  - `les_entetes_se_lisent_en_francais_ou_en_anglais` ;
  - `une_variable_inconnue_est_refusee_avec_sa_cellule` (`/workbook/0/F1`) ;
  - `une_valeur_de_mauvais_type_est_refusee_avec_sa_cellule` ;
  - `les_lignes_vides_sont_ignorees_et_les_options_se_separent_par_point_virgule` ;
  - `un_classeur_sans_colonne_code_ou_total_est_refuse`.
- [ ] **Step 2:** échec attendu (classe absente).
- [ ] **Step 3:** implémentation, sur le modèle de `DecisionTableWorkbook` (garde, styles, largeurs).
- [ ] **Step 4:** tests verts.
- [ ] **Step 5:** commit `feat(studio): classeur des jeux de tests`.

### Task 2: API d'export et d'import des jeux de tests

**Files:**
- Modify :
  - `ProductStudioController.java` (`GET` et `PUT` `StudioLinks.VERSION + "/pricing/tests/workbook"`) ;
  - `ProductStudioService.java` (`tests(...)`, `importTests(...)`) ;
  - `StudioLinks.java` ;
  - `contracts/openapi/product-studio.yaml` ;
  - `frontend/packages/api-client` (`exportPricingTests`, `importPricingTests`).
- Test : `backend/.../product/studio/PricingTestWorkbookApiTest.java`, `client.test.ts`

**Interfaces:**
- `GET …/pricing/tests/workbook` : classeur, à tout statut, pour les lecteurs de l'atelier. Nom de fichier `{code}-{version}-tests.xlsx`, `Content-Language`.
- `PUT …/pricing/tests/workbook` : corps du classeur, `If-Match`. Il remplace `pricing.tests` d'un brouillon et rend la version avec son nouvel ETag (comme l'import d'une table). Journal `DEFINITION_UPDATED`, `details: {source: XLSX, tests: n}`.
- Client : `exportPricingTests(code, version): Promise<Blob>` et `importPricingTests(code, version, workbook: Blob, etag): Promise<VersionWithEtag>`.

- [ ] **Step 1:** tests :
  - `exporter_les_jeux_de_tests_rend_un_classeur` ;
  - `importer_remplace_les_jeux_de_tests_et_journalise` ;
  - `importer_sans_if_match_rend_428_et_perime_412` ;
  - `importer_une_version_soumise_rend_409` ;
  - `une_cellule_fautive_rend_400_avec_son_adresse`.
  - Côté client : `exporte_et_importe_les_jeux_de_tests_sous_if_match`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** contrat, contrôleur, service, client, types générés.
- [ ] **Step 4:** tests verts, Spectral sans alerte, `check-generated` à jour.
- [ ] **Step 5:** commit `feat(studio): API des devis de référence en Excel`.

### Task 3: Tests de propriétés

**Files:**
- Create : `definition/PricingProperty.java`, `definition/PropertyDirection.java`
- Modify :
  - `definition/PricingModel.java` (liste `properties`) ;
  - `definition/DefinitionReader.java` (lecture et écriture de `pricing.properties`) ;
  - `pricing/PricingCompiler.java` (constats `PRICING`) ;
  - `pricing/PricingTests.java` (évaluation) ;
  - `pricing/TestReport.java` (résultats des propriétés) ;
  - `TestResults.java` et le contrat (`properties` dans `TestResults`).
- Test : `pricing/PricingPropertiesTest.java`, `PricingTestsApiTest` (ou le test d'API des résultats existant)

**Interfaces:**
- JSON :

  ```json
  {"code": "PUISSANCE_CROISSANTE",
   "label": {"fr": "…", "en": "…"},
   "test": "TEST_10CV",
   "variable": "PUISSANCE",
   "values": [5, 8, 10, 15],
   "target": "TOTAL",
   "direction": "NON_DECREASING"}
  ```

  - `target` vaut `TOTAL` ou le code d'une garantie ;
  - `direction` vaut `NON_DECREASING` ou `NON_INCREASING` ;
  - au plus 20 propriétés et 50 valeurs par propriété.
- Compilation (constats `PRICING`) :
  - test inconnu, variable inconnue ou non numérique ;
  - moins de deux valeurs, ou valeurs non strictement croissantes ;
  - cible inconnue.
- Évaluation : le test de base est tarifé pour chaque valeur, la variable remplacée. Pour la paire `(v_i, v_{i+1})`, la prime cible doit être ≥ la précédente (`NON_DECREASING`) ou ≤ la précédente (`NON_INCREASING`).
  - Un écart devient un constat `TESTS`, par exemple « Propriété PUISSANCE_CROISSANTE : prime de TOTAL 150 000 pour PUISSANCE = 10, puis 120 000 pour 15 (elle ne devait pas diminuer). »
  - Une valeur hors des bornes de la variable devient un constat `TESTS` qui nomme la valeur.
- `TestResults.properties[]` : `{code, passed, findings[]}`.

- [ ] **Step 1:** tests :
  - `une_propriete_respectee_passe` ;
  - `une_propriete_violee_nomme_la_paire_et_les_primes` ;
  - `une_propriete_mal_decrite_est_un_constat_pricing` ;
  - `une_propriete_sur_une_garantie_compare_sa_prime` ;
  - `les_resultats_de_tests_exposent_les_proprietes` (API).
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** implémentation.
- [ ] **Step 4:** tests verts, `./mvnw -B -q verify` vert.
- [ ] **Step 5:** commit `feat(studio): tests de propriétés`.

### Task 4: Atelier — classeur et propriétés

**Files:**
- Create : `frontend/apps/mfe-product-studio/src/studio/TestsExcelActions.tsx`, `PropertiesEditor.tsx`
- Modify : `TestResultsPanel.tsx` (résultats des propriétés), `VersionPage.tsx` (actions Excel de l'onglet Tests), `TestsEditor.tsx` ou `PricingEditor.tsx` (section « Propriétés »), `pricing-state.ts`, `i18n.ts`, tests

**Interfaces:**
- Onglet Tests :
  - « Exporter les jeux de tests (Excel) » à tout statut ;
  - « Importer des devis de référence » si le gabarit `updateDefinition` est proposé. Après l'import, message « Import réussi : n jeux de tests. » et relecture des résultats ; refus avec la liste des cellules ; 412 : rechargement proposé ;
  - tableau « Propriétés » : code, libellé, réussie ou non, constats.
- Éditeur : section « Propriétés ». Pour chaque propriété : code, libellés, test de base (liste des tests), variable (variables numériques), valeurs (séparées par « ; »), cible (Total ou une garantie), sens (« ne diminue pas » ou « n'augmente pas »). Ajout et suppression.

- [ ] **Step 1:** tests :
  - `l_onglet_tests_exporte_et_importe_les_devis_de_reference` ;
  - `un_classeur_refuse_liste_les_cellules` ;
  - `les_proprietes_s_affichent_avec_leur_resultat` ;
  - `l_editeur_ajoute_une_propriete_et_l_enregistre`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** implémentation.
- [ ] **Step 4:** `pnpm verify` et `pnpm budget` en succès.
- [ ] **Step 5:** commit `feat(studio): devis de référence et propriétés dans l'atelier`.

### Task 5: Parcours, ADR-0029 et documentation

**Files:**
- Modify : `frontend/scripts/e2e-product-circuit.mjs`
- Create : `docs/adr/0029-devis-de-reference-et-proprietes.md`
- Modify : `docs/adr/README.md`, `docs/PLAN-DIRECTEUR.md` (0.13), `docs/ETAT-AVANCEMENT.md`, `frontend/README.md`

**Parcours :**
1. Après la saisie des jeux de tests, `dt` exporte le classeur des jeux de tests et le réimporte tel quel : « Import réussi : 2 jeux de tests. », les deux tests restent au vert.
2. `dt` ajoute la propriété « la prime ne diminue pas quand la puissance augmente » (valeurs 5 ; 10 ; 15) : elle est réussie et les contrôles passent toujours.

- [ ] **Step 1:** script et ADR-0029. L'ADR couvre :
  - le classeur comme format d'échange avec l'actuaire ;
  - le remplacement complet des jeux de tests ;
  - les propriétés monotones dans le contrôle `TESTS` ;
  - les reports : propriétés d'autres formes (convexité, bornes), génération aléatoire de valeurs, import des devis avec date de prise d'effet.
- [ ] **Step 2:** lancer la pile complète ; `pnpm e2e:organization`, `pnpm e2e:circuit` et `pnpm e2e:referentials` affichent ✔ partout.
- [ ] **Step 3:** documentation. Dans ETAT-AVANCEMENT, 1I passe en « outillage livré, produits réels bloqués par l'actuariat ».
- [ ] **Step 4:** commit `test(e2e): devis de référence et propriété ; docs: ADR-0029`.

## Closing checks

- `cd backend && ./mvnw -B -q verify` : succès.
- `cd tools/spectral && npm run -s lint && npm test` : aucune alerte.
- `cd frontend/packages/api-client && pnpm -s check-generated` : « Types d'API à jour. »
- `cd frontend && pnpm verify && CHROMIUM_EXECUTABLE=/opt/pw-browsers/chromium pnpm budget` : succès.
- `cd tools/docs-site && npm run -s build` : succès.
