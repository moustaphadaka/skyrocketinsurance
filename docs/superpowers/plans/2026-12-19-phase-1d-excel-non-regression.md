# Phase 1, incrément D : tables de décision en Excel et non-régression entre versions

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Les actuaires exportent une table de décision en Excel, la retravaillent et la réimportent dans un brouillon ; l'atelier compare deux versions d'un produit sur leurs jeux de tests (non-régression, §4.3).

**Architecture:** un classeur Excel (Apache POI) à deux feuilles, la grille et ses propriétés, est la représentation `application/vnd.openxmlformats-officedocument.spreadsheetml.sheet` de la ressource `…/versions/{version}/pricing/tables/{table}`. `GET` l'exporte. `PUT`, avec If-Match, remplace la table dans la définition du brouillon par le même chemin que `PUT …/definition` : validation, enregistrement, journal `DEFINITION_UPDATED`. La non-régression `GET …/versions/{version}/regression?against={autre}` joue l'union des jeux de tests des deux versions sur les deux modèles, à une même date de référence, et rend les écarts de prime nette et TTC par cas, avec leur répartition. Côté atelier, deux boutons sous chaque table de l'onglet Tarification et un onglet Comparaison.

**Tech Stack:** Java 25, Spring Boot 4.2.1, Jackson 3, Apache POI 5.5.1 (`poi-ooxml`), Maven ; React 19, TanStack Query 5, MSW, vitest ; Playwright (parcours).

**Spec:** `docs/PLAN-DIRECTEUR.md` :
- §4.3 : tables de décision « éditées dans une grille de type tableur avec import et export Excel », et « Non-régression entre deux versions » ;
- §4.8 : écrans 5 et 6 ;
- §8 : « Excel avec Apache POI » ;
- §15.2 : phase 1, « moteur de tarification CEL et tables de décision (import et export Excel) ; tests et simulations » ;
- annexe I : la ligne 0.7 reporte « import et export Excel, tests de propriétés, non-régression et simulation d'impact ».

## Global Constraints

- Build Maven (`./mvnw`), pas Gradle ; dépendance `org.apache.poi:poi-ooxml` en version `5.5.1`, gérée dans `backend/pom.xml` (propriété `poi.version`).
- Contract-first : toute route est décrite dans `contracts/openapi/product-studio.yaml`, la méthode Java porte le nom de l'operationId (`ContractConformanceTest`), Spectral passe (`--fail-severity=warn`), le client TypeScript généré est à jour (`pnpm check-generated`).
- Messages d'erreur et libellés bilingues fr et en (`LocalizedMessage`, `i18n.ts`), problèmes RFC 9457 avec un pointeur par erreur.
- Type de média Excel, exact : `application/vnd.openxmlformats-officedocument.spreadsheetml.sheet`.
- Classeur importé : 1 Mio au plus (`1_048_576` octets) ; au plus `MAX_ROWS` (1000) lignes et `MAX_TABLE_INPUTS` (8) entrées, comme une table JSON ; un résultat a au plus 6 décimales (`SIGNED_DECIMAL`).
- Import réservé à `UPDATE_DEFINITION` (DRAFT ou CHANGES_REQUESTED, rôles PRODUCT_DESIGNER et TENANT_ADMIN) avec If-Match (428 sans, 412 périmé). Export et comparaison ouverts aux quatre rôles de l'atelier, à tout statut.
- Aucune valeur réglementaire présumée (§11.3) ; aucun identifiant de modèle dans le code ou les commits.
- Frontend : budgets `pnpm budget` respectés ; accessibilité (rôles, libellés, `aria-live` pour les messages d'état).

## Review Focus

1. **Classeur hostile ou malformé** : un fichier qui n'est pas un classeur, une bombe zip ou un classeur sans feuille donnent un 400 lisible, jamais un 500, et le serveur ne gonfle jamais plus de quelques dizaines de Mio.
2. **Cellules typées par Excel** :
   - un nombre saisi en condition (`7`) se lit `7`, et non `7.0` ;
   - une cellule au format date est refusée, et non lue comme un numéro de série ;
   - une formule se lit par sa valeur calculée ;
   - une ligne entièrement vide est ignorée ;
   - une cellule de condition vide est refusée avec son adresse (`B5`).
3. **Mauvaise table** : importer le classeur d'une autre table, car le code des propriétés diffère du chemin, est refusé (400) au lieu d'écraser silencieusement la table visée.
4. **Versions incomparables** : une version sans modèle exécutable, ou un cas qui cite une formule ou une variable absente de l'autre version, donne un cas `NOT_COMPARABLE` avec son motif, jamais un 500.
5. **Écart relatif sur une prime de référence nulle** : pas de division par zéro ; le taux est absent.

---

### Task 1: Classeur Excel d'une table de décision

**Files:**
- Modify: `backend/pom.xml` (propriété `poi.version` 5.5.1 et `dependencyManagement`), `backend/core-platform/pom.xml` (dépendance `poi-ooxml`)
- Create: `backend/core-platform/src/main/java/com/skyrocket/core/product/studio/definition/DecisionTableWorkbook.java`
- Create: `backend/core-platform/src/main/java/com/skyrocket/core/product/studio/definition/TableSheet.java`
- Modify: `backend/core-platform/src/main/java/com/skyrocket/core/product/studio/definition/DefinitionReader.java` (motifs `IDENTIFIER` et `SIGNED_DECIMAL` en visibilité paquet)
- Test: `backend/core-platform/src/test/java/com/skyrocket/core/product/studio/definition/DecisionTableWorkbookTest.java`

**Interfaces:**
- Produces:
  - `DecisionTableWorkbook.MEDIA_TYPE` (String) ;
  - `DecisionTableWorkbook.MAX_BYTES = 1_048_576` ;
  - `static byte[] write(DecisionTable table, String language)` ;
  - `static TableSheet read(byte[] workbook)`, qui lève `BusinessException(VALIDATION_FAILED, …, violations)`.
- Produces: `record TableSheet(String code, HitPolicy hitPolicy, BigDecimal defaultResult, boolean hasProperties, List<String> inputs, List<TableRow> rows)`. Les champs `code`, `hitPolicy` et `defaultResult` sont nuls quand la feuille des propriétés est absente ou la cellule vide.

Format du classeur :

Feuille 0, la grille, nommée du code de la table, tronqué à 31 caractères :
- ligne 1 : les codes des entrées, puis l'en-tête du résultat, « Résultat » (fr) ou « Result » (en) ;
- lignes suivantes : une ligne par règle ;
- conditions en cellules texte, résultat en cellule numérique.

Feuille 1, les propriétés, nommée « Propriétés » ou « Properties » :

| Cellule | fr | en | Valeur en colonne B |
|---|---|---|---|
| A1 | Code | Code | code |
| A2 | Politique de résultat | Hit policy | `UNIQUE`, `FIRST` ou `SUM` |
| A3 | Résultat par défaut | Default result | numérique, ou vide |

À l'import, les feuilles se lisent par position et non par nom. Les libellés de la colonne A ne sont pas lus.

Pointeurs d'erreur : `/workbook/{indexFeuille}/{adresse}`, par exemple `/workbook/0/B5` ou `/workbook/1/B2`, ou `/workbook` pour le classeur entier. Le message cite la feuille et la cellule : « Feuille « RC_BASE », cellule B5 : … ».

- [ ] **Step 1: Write the failing tests** in `DecisionTableWorkbookTest`, on `RC_BASE` of `Fixtures.autoParticulierWithPricing()` (read through `DefinitionReader`):
  - `l_export_puis_l_import_rendent_la_meme_table` : `read(write(table, "fr"))` gives `code` `RC_BASE`, `hitPolicy` UNIQUE, `inputs` `[puissanceFiscale, energie]`, the 3 rows with the same `when`, results `100000`, `110000`, `150000` (compared by `compareTo`), `defaultResult` null and `hasProperties` true.
  - `l_export_nomme_les_feuilles_et_l_en_tete_dans_la_langue_demandee` : open `write(table, "en")` with POI; sheet 0 is named `RC_BASE`, header row `[puissanceFiscale, energie, Result]`, sheet 1 is named `Properties`, A2 `Hit policy`, B2 `UNIQUE`; in fr, C1 `Résultat` and sheet 1 `Propriétés`; B4 of the grid is numeric 150000.
  - `un_resultat_decimal_garde_ses_decimales` : TAUX_VOL round-trip gives results `0.01` and `0.015`.
  - `un_nombre_saisi_en_condition_se_lit_sans_decimale` : a grid built in the test with POI holding numeric condition 7 and result "1,5" as text is read as `when ["7"]` and result `1.5`.
  - `une_condition_vide_est_refusee_avec_son_adresse` : a blank cell at B3 gives violation pointer `/workbook/0/B3` and a message containing `B3` and `« - »`.
  - `une_cellule_au_format_date_est_refusee` : a date-formatted cell gives violation pointer `/workbook/0/A2`.
  - `une_formule_se_lit_par_sa_valeur_calculee` : result cell with formula `=100000*2` and its cached value gives `200000`.
  - `les_lignes_vides_sont_ignorees` : a fully blank row between two rules gives 2 rows.
  - `un_resultat_illisible_ou_trop_precis_est_refuse` : `"abc"` and `0.1234567` give violations at their cells.
  - `l_en_tete_doit_finir_par_le_resultat` : last header `prime` gives a violation at `/workbook/0/C1`.
  - `des_entrees_en_double_ou_mal_nommees_sont_refusees` : `[energie, energie, Résultat]` gives a violation at `B1`; `[Energie, Résultat]` gives one at `A1`.
  - `trop_de_lignes_ou_d_entrees_sont_refusees` : 1001 rules give a violation at `/workbook/0`; 9 inputs give one at `/workbook/0`.
  - `un_fichier_qui_n_est_pas_un_classeur_est_refuse` : bytes `"pas un classeur"` give `VALIDATION_FAILED` with pointer `/workbook`.
  - `un_classeur_sans_feuille_des_proprietes_laisse_politique_et_defaut_nuls` : `hasProperties` false.
  - `une_politique_inconnue_est_refusee` : B2 `PRIORITY` gives a violation at `/workbook/1/B2`.

- [ ] **Step 2: Run them and watch them fail**
  Run: `cd backend && ./mvnw -B -q -pl core-platform test -Dtest=DecisionTableWorkbookTest`
  Expected: compilation failure, because `DecisionTableWorkbook` does not exist.

- [ ] **Step 3: Implement**
  - Add POI to the poms.
  - Implement `write` with `XSSFWorkbook`: conditions as text, result as numeric `doubleValue()`.
  - Implement `read`:
    - open the workbook with `WorkbookFactory.create(new ByteArrayInputStream(bytes))`;
    - turn any `IOException`, `NotOfficeXmlFileException`, `RuntimeException` from POI or `EncryptedDocumentException` into a single violation `/workbook`;
    - read cells with `getCellType()`, or `getCachedFormulaResultType()` for formulas, and refuse `DateUtil.isCellDateFormatted`;
    - write numbers through `BigDecimal.valueOf(double).stripTrailingZeros().toPlainString()`;
    - parse a text result after removing spaces (U+0020, U+00A0, U+202F) and replacing `,` with `.`, then check it against `SIGNED_DECIMAL`;
    - collect every violation before raising, with the message « Classeur illisible » or "Unreadable workbook".
  - Lower `ZipSecureFile.setMaxEntrySize` to 64 Mio in a static initializer. The default inflate ratio stays at 0.01.

- [ ] **Step 4: Run the tests and watch them pass**
  Run: the same command. Expected: `Tests run: 15, Failures: 0, Errors: 0`.

- [ ] **Step 5: Commit**
  `feat(studio): classeur Excel d'une table de décision (Apache POI)`

### Task 2: API d'export et d'import Excel d'une table

**Files:**
- Modify: `contracts/openapi/product-studio.yaml`
  - path `/api/v1/product-studio/products/{code}/versions/{version}/pricing/tables/{table}`: `get` is `exportDecisionTable`, `put` is `importDecisionTable`;
  - parameter `TableCode`;
  - for `put`, a 400 example with a `/workbook/0/B3` pointer.
- Modify: `backend/core-platform/src/main/java/com/skyrocket/core/product/studio/ProductStudioController.java`, `ProductStudioService.java`, `StudioLinks.java` (`table(code, number, table)`)
- Test: `backend/core-platform/src/test/java/com/skyrocket/core/product/studio/DecisionTableExcelApiTest.java`

**Interfaces:**
- Consumes: Task 1's `DecisionTableWorkbook.write/read`, `TableSheet`, `MEDIA_TYPE` and `MAX_BYTES`.
- Produces:
  - `GET {VERSION}/pricing/tables/{table}` returns 200 with media type `MEDIA_TYPE` and `Content-Disposition: attachment; filename="{code}-{version}-{table}.xlsx"`;
  - `PUT` of the same path, `Content-Type` `MEDIA_TYPE` with `If-Match`, returns 200 `StudioVersion` plus `ETag`;
  - the audit records `DEFINITION_UPDATED` with details `{fingerprint, table, source: "XLSX"}`.
- Produces: `ProductStudioService.exportTable(Actor, code, number, table) -> DecisionTable` and `importTable(Actor, code, number, table, TableSheet, LongConsumer precondition) -> StudioSnapshot`. The tail of `updateDefinition` (read, normalize, write, audit) is extracted into a private method shared by both.

Rules:
- An unknown table, or a definition without a pricing model, gives 404 `RESOURCE_NOT_FOUND`: « Aucune table RC_BASE dans la version 1.0 du produit AUTO-TEST-GN. »
- If `sheet.code()` is not null and differs from `{table}`, the import is refused with 400, pointer `/workbook/1/B2`. The message names both codes.
- The import replaces `inputs` and `rows`. It replaces `hitPolicy` and `default` only when `hasProperties` is true: an empty default removes the default. Code and label are kept.
- A body over `MAX_BYTES` gives 400 at pointer `/workbook`.

- [ ] **Step 1: Write the failing API tests** in `DecisionTableExcelApiTest`. They use a fresh tenant and the draft `AUTO-TEST-GN 1.0` built from `autoTestDefinition()`, like `ProductPricingApiTest.draftWith`.
  - `l_export_rend_le_classeur_de_la_table` : 200, `Content-Type` is the Excel type, `Content-Disposition` contains `AUTO-TEST-GN-1.0-RC_BASE.xlsx`, and `DecisionTableWorkbook.read(body)` gives 3 rows. The reader `dj` exports the same table.
  - `l_import_remplace_la_table_et_rend_le_nouvel_etag` :
    - export the table;
    - rewrite the result in B4 to 160000 with POI;
    - `PUT` with `If-Match "1"`;
    - expect 200, ETag `"2"`, and `$.definition.pricing.tables[0].rows[2].result` equal to `"160000"`;
    - the last `history` entry is `DEFINITION_UPDATED`.
  - `l_import_sans_if_match_donne_428_et_avec_un_etag_perime_412`.
  - `l_import_du_classeur_d_une_autre_table_est_refuse` : the TAUX_VOL export `PUT` on RC_BASE gives 400 with `$.errors[0].pointer` `/workbook/1/B2`.
  - `un_classeur_illisible_donne_400_avec_le_pointeur_de_la_cellule` : a blank cell gives `$.errors[0].pointer` `/workbook/0/B3`, with the message in the requested language.
  - `une_table_inconnue_donne_404`, for GET and PUT.
  - `l_import_est_refuse_hors_brouillon_et_au_juriste` : PUT on the published `AUTO-PART-GN 0.1` gives 409 `INVALID_STATE_TRANSITION`; PUT by `dj` on the draft gives 403.
  - `un_classeur_trop_volumineux_donne_400`, with a body of `MAX_BYTES + 1` bytes.
  - `un_autre_type_de_contenu_donne_415`, with `application/json` on the PUT.

- [ ] **Step 2: Run them and watch them fail**
  Run: `cd backend && ./mvnw -B -q -pl core-platform test -Dtest=DecisionTableExcelApiTest`
  Expected: 404 or 405 on the new routes, so assertion failures.

- [ ] **Step 3: Implement the contract, controller and service**
  - Write the contract: binary body and response `type: string, format: binary`, `x-agent-risk: read` for GET and `low` for PUT, and the 400, 401, 403, 404, 409, 412, 415 and 428 responses (PUT) using the existing `Studio*` refs.
  - In the controller, `@GetMapping(produces = MEDIA_TYPE)` returns `ResponseEntity<byte[]>`, and `@PutMapping(consumes = MEDIA_TYPE)` takes `@RequestBody byte[]`.

- [ ] **Step 4: Run the tests, contract conformance and Spectral**
  Run: `./mvnw -B -q -pl core-platform test -Dtest='DecisionTableExcelApiTest,ContractConformanceTest,OpenApiDocumentsTest'` then `cd tools/spectral && npm run -s lint && npm test`
  Expected: all green, and Spectral prints no warnings.

- [ ] **Step 5: Commit**
  `feat(studio): export et import Excel d'une table de décision par l'API`

### Task 3: Non-régression entre deux modèles tarifaires

**Files:**
- Create: `backend/core-platform/src/main/java/com/skyrocket/core/product/studio/pricing/PricingRegression.java`
- Create: `backend/core-platform/src/main/java/com/skyrocket/core/product/studio/pricing/RegressionReport.java`
- Test: `backend/core-platform/src/test/java/com/skyrocket/core/product/studio/pricing/PricingRegressionTest.java`

**Interfaces:**
- Produces: `record PricingRegression.Side(String number, CompiledPricing compiled, ProductDefinition definition, PricingContext context)`, where `definition` may be null.
- Produces: `static RegressionReport PricingRegression.compare(Side version, Side against)`.
- Produces: `record RegressionReport(List<Case> cases, List<Finding> findings)`, where `findings` are general, with:
  - `record Case(String code, LocalizedText label, Source source, Status status, Amounts version, Amounts against, BigDecimal totalGap, BigDecimal totalRate, BigDecimal invoiceGap, List<Finding> findings)`;
  - `enum Source {BOTH, VERSION, AGAINST}`;
  - `enum Status {UNCHANGED, INCREASED, DECREASED, CHANGED, NOT_COMPARABLE}`;
  - `record Amounts(Map<String, BigDecimal> coverages, BigDecimal total, BigDecimal invoiceTotal)`;
  - `Summary summary()`, with `record Summary(int cases, int unchanged, int increased, int decreased, int changed, int notComparable, BigDecimal largestIncrease, BigDecimal largestDecrease)`.

Rules:
- Cases are the union by code: the tests of `version` in order, then those of `against` it lacks. A code present in both runs with the inputs of `version`.
- A case is priced on each side with `PricingEngine.price(compiled, definition, context, new PricingRequest(plan, options, inputs))`.
- A side whose definition is null, or whose model does not execute, gives every case `NOT_COMPARABLE`. It adds one general finding: « La version 1.0 n'a pas de modèle tarifaire exécutable. »
- A `BusinessException` or `PricingFailure` on one side gives a `NOT_COMPARABLE` case. Its finding is prefixed with the version, e.g. « Version 1.0 : … ». The pointer is the test's pointer in its source definition.
- Status:
  - `INCREASED` or `DECREASED` follows the net total;
  - `CHANGED` means an equal total but a different TTC or a coverage that differs;
  - otherwise `UNCHANGED`.
- `totalGap = version.total − against.total`.
- `totalRate = totalGap / against.total`, at scale 4 `HALF_EVEN`, and null if `against.total` is 0.
- `invoiceGap` is set only when both sides have a TTC.
- `largestIncrease` is the max of positive rates and `largestDecrease` the min of negative rates; each is null if there are none.

- [ ] **Step 1: Write the failing tests** in `PricingRegressionTest`. Build two `Side`s from `autoParticulierWithPricing()` through `DefinitionReader` and `PricingCompiler.compile`, with the GN context of `PricingTestsTest`.
  - `deux_modeles_identiques_donnent_des_cas_inchanges` : 3 cases `UNCHANGED`, source BOTH, gap 0, rate `0.0000`, and summary `unchanged` 3.
  - `une_hausse_de_la_table_donne_le_cas_en_hausse_avec_son_taux` :
    - set RC_BASE row 0 to 110000 on the version side;
    - TIERS_CONAKRY goes `INCREASED`, with `totalGap` 12000 (RC 120000 becomes 132000 because of the 1.2 Conakry zone coefficient of the fixture; take the actual values from a first run and assert both totals);
    - `totalRate` equals `totalGap / 135000` at scale 4;
    - `largestIncrease` is that rate;
    - the other cases stay `UNCHANGED`.
  - `une_baisse_donne_decreased_et_largest_decrease`.
  - `un_cas_present_d_un_seul_cote_est_joue_sur_les_deux` : a test added on the version side only gives source `VERSION` and is priced on both sides.
  - `un_cas_qui_cite_une_formule_absente_de_l_autre_version_n_est_pas_comparable` : a test on plan `TOUS_RISQUES` against a side without that plan gives `NOT_COMPARABLE`, `against` null, and a finding containing `Version 0.9`.
  - `un_modele_non_executable_rend_tous_les_cas_incomparables` : definition null on the against side gives 3 `NOT_COMPARABLE` cases and 1 general finding.
  - `un_total_de_reference_nul_donne_un_taux_absent` : a side whose total is 0 gives `totalRate` null.
  - `une_redistribution_entre_garanties_donne_changed` : same total, coverages differ.

- [ ] **Step 2: Run and watch them fail**
  Run: `./mvnw -B -q -pl core-platform test -Dtest=PricingRegressionTest`
  Expected: compilation failure.

- [ ] **Step 3: Implement `PricingRegression.compare`**

- [ ] **Step 4: Run and watch them pass**
  Expected: `Tests run: 8, Failures: 0`.

- [ ] **Step 5: Commit**
  `feat(pricing): non-régression entre deux modèles tarifaires`

### Task 4: API de non-régression

**Files:**
- Modify: `contracts/openapi/product-studio.yaml`
  - path `/api/v1/product-studio/products/{code}/versions/{version}/regression`, `get`, operationId `compareProductVersions`, required query parameter `against` using the `VersionNumber` pattern;
  - schemas `RegressionReport`, `RegressionCase`, `RegressionSummary`, `RegressionAmounts`;
  - `_links.regression` documented on `StudioVersion` only if the other links are.
- Create: `backend/core-platform/src/main/java/com/skyrocket/core/product/studio/RegressionResult.java`
- Modify: `ProductStudioController.java`, `ProductStudioService.java`
- Test: `backend/core-platform/src/test/java/com/skyrocket/core/product/studio/ProductRegressionApiTest.java`

**Interfaces:**
- Consumes: Task 3's `PricingRegression.compare`, `RegressionReport` and `Summary`.
- Produces: `ProductStudioService.regression(Actor, code, number, against) -> RegressionRun`, with `record RegressionRun(VersionPricing version, VersionPricing against, LocalDate date, JurisdictionPack pack, RegressionReport report)`.
- Produces the JSON response:

  ```
  {version, against, date, pack?, summary{cases, unchanged, increased, decreased, changed, notComparable, largestIncrease?, largestDecrease?},
   cases[{code, label?, source, status, version?: {coverages, total, invoiceTotal?}, against?: {…}, gap?: {total, rate?, invoiceTotal?}, findings[{pointer, message}]}],
   findings[]}
  ```

  - Amounts are decimal strings (`toPlainString`).
  - Rates are strings at scale 4, e.g. `"0.0889"`.
  - Messages use the requested language.

Rules:
- The common reference date is that of the compared version `{version}`: its commercial start, or today. Both sides are compiled with the pack in force at that date: `context(againstRow, date)` and `pricing.evaluate(fingerprint, context, definition)`.
- An unknown `against` gives 404, worded like `find`.
- A missing or empty `against` gives 400 at pointer `/query/against`.
- Open to `READERS`, at any status.

- [ ] **Step 1: Write the failing API tests** in `ProductRegressionApiTest`:
  - `une_nouvelle_version_identique_ne_montre_aucun_ecart` : new version `AUTO-PART-GN 0.2` based on published `0.1` (the `createProductVersion` path of the existing tests), then `GET …/0.2/regression?against=0.1` gives 200, `$.summary.unchanged` 3, `$.cases[0].status` `UNCHANGED`, `$.date` and `$.pack.version`.
  - `une_hausse_de_table_dans_le_brouillon_apparait_dans_la_comparaison` : PUT definition on 0.2 with RC_BASE raised gives `$.summary.increased` ≥ 1, the `INCREASED` case's `gap.rate` as a string with 4 decimals, and `$.summary.largestIncrease`.
  - `les_messages_suivent_la_langue_demandee` : remove plan `TOUS_RISQUES` and its test from 0.2; in `en`, the `TOUS_RISQUES` case (source `AGAINST`) is `NOT_COMPARABLE`, `version` is absent, and its message contains `Version 0.2:`.
  - `une_version_de_reference_inconnue_donne_404` and `sans_against_400`.
  - `le_juriste_compare_et_un_role_hors_atelier_n_a_pas_acces` : 200 for `dj`, 403 for a role outside the studio (like `ProductPricingApiTest.un_role_hors_atelier_n_a_pas_acces`).

- [ ] **Step 2: Run and watch them fail**
  Run: `./mvnw -B -q -pl core-platform test -Dtest=ProductRegressionApiTest`
  Expected: 404 on the route.

- [ ] **Step 3: Implement the contract, `RegressionResult.of(RegressionRun, language)`, the controller method `compareProductVersions` and the service**

- [ ] **Step 4: Run the new tests, then the whole backend and Spectral**
  Run: `cd backend && ./mvnw -B -q verify` and `cd tools/spectral && npm run -s lint && npm test`
  Expected: `BUILD SUCCESS`, with the test count at 331 plus the 1D tests and no failures.

- [ ] **Step 5: Commit**
  `feat(studio): API de non-régression entre deux versions d'un produit`

### Task 5: Client API du front

**Files:**
- Modify: `frontend/packages/api-client/src/generated/product-studio.ts` (regenerated), `src/types.ts`, `src/client.ts`, `src/index.ts` if needed
- Test: `frontend/packages/api-client/src/client.test.ts`

**Interfaces:**
- Produces (on `ApiClient`):
  - `exportDecisionTable(code: string, version: string, table: string): Promise<Blob>`;
  - `importDecisionTable(code: string, version: string, table: string, workbook: Blob, etag: string): Promise<VersionWithEtag>`;
  - `compareProductVersions(code: string, version: string, against: string): Promise<RegressionReport>`.
- Produces the exported types `RegressionReport` and `RegressionCase`, plus the constant `XLSX_MEDIA_TYPE`.

- [ ] **Step 1: Write failing tests** in `client.test.ts`:
  - the export sends `Accept: XLSX_MEDIA_TYPE` and returns the response's blob;
  - the import sends `PUT` with `Content-Type: XLSX_MEDIA_TYPE`, `If-Match` and the raw body, then returns `{version, etag}`;
  - a 400 problem becomes `ApiProblemError` with `errors[0].pointer`;
  - the comparison calls `…/regression?against=0.1`.
- [ ] **Step 2: Run** `cd frontend/packages/api-client && pnpm -s generate && pnpm exec vitest run src/client.test.ts`. Expected: the new tests fail on missing methods.
- [ ] **Step 3: Implement.** `send` accepts a raw `Blob` body and an `accept` option: JSON stays the default, and `Content-Type` is the given one.
- [ ] **Step 4: Run** `pnpm -s check-generated && pnpm exec vitest run && pnpm -s typecheck`. Expected: green.
- [ ] **Step 5: Commit** `feat(api-client): export et import Excel des tables, comparaison de versions`

### Task 6: Atelier, Excel dans l'onglet Tarification

**Files:**
- Create: `frontend/apps/mfe-product-studio/src/studio/TableExcelActions.tsx`
- Modify: `PricingView.tsx` (optional prop `tableActions?: (table: DecisionTable) => ReactNode`, rendered under each table), `VersionPage.tsx`, `i18n.ts` (fr and en), `studio.css` if needed, `test-utils.tsx` (handlers `tableExportHandler` and `tableImportHandler`)
- Test: `frontend/apps/mfe-product-studio/src/studio/table-excel.test.tsx`

**Interfaces:**
- Consumes: Task 5's `exportDecisionTable` and `importDecisionTable`.
- Produces: `TableExcelActions({code, number, table, etag, canImport, onImported, onStale})`.

Copy, in fr and en:
- « Exporter vers Excel » / "Export to Excel";
- « Importer depuis Excel » / "Import from Excel", a file field labelled « Classeur Excel de la table {{table}} » with `accept=".xlsx"`;
- success, in `role="status"`: « Table {{table}} importée : {{count}} lignes. » / "Table {{table}} imported: {{count}} rows.";
- failure: an alert « Le classeur n’a pas été importé. » followed by the list of messages.

The downloaded file is named `{code}-{number}-{table}.xlsx`, through `URL.createObjectURL` and a temporary `<a download>` link.

- [ ] **Step 1: Write failing tests** in `table-excel.test.tsx` (MSW and `renderWithProviders` as in `pricing-view.test.tsx`):
  - in the read-only Tarification tab, each table has « Exporter vers Excel »;
  - a click calls GET with the Excel Accept and creates an object URL (spy on `URL.createObjectURL`);
  - the import field is present only when `updateDefinition` is in `_templates`;
  - choosing a file (`userEvent.upload`) sends PUT with `If-Match` and shows « Table RC_BASE importée : 3 lignes. »;
  - a 400 shows the alert and the message « Feuille « RC_BASE », cellule B3 : … »;
  - a 412 shows the existing « stale » banner.
- [ ] **Step 2: Run** `cd frontend/apps/mfe-product-studio && pnpm exec vitest run src/studio/table-excel.test.tsx`. Expected: FAIL.
- [ ] **Step 3: Implement**
- [ ] **Step 4: Run** the file, then `cd frontend && pnpm verify`. Expected: green.
- [ ] **Step 5: Commit** `feat(studio): export et import Excel des tables dans l'onglet Tarification`

### Task 7: Atelier, onglet Comparaison

**Files:**
- Create: `frontend/apps/mfe-product-studio/src/studio/ComparisonPanel.tsx`
- Modify: `VersionPage.tsx` (tab `comparison` between `simulator` and `checks`), `i18n.ts`, `studio.css`, `test-utils.tsx` (fixture `REGRESSION` and `regressionHandler`)
- Test: `frontend/apps/mfe-product-studio/src/studio/comparison.test.tsx`

**Interfaces:**
- Consumes: `compareProductVersions` and `listProductVersions({product: code})`.
- Produces: `ComparisonPanel({code, number, currency, locale})`.

Behaviour:
- Selector « Version de référence » lists the other versions of the product. It defaults to the most recent `PUBLISHED`, else the first. With no other version: « Aucune autre version de ce produit à comparer. »
- Query key: `['studio','regression',code,number,against,locale]`.
- Summary:
  - « {{unchanged}} inchangés, {{increased}} en hausse, {{decreased}} en baisse, {{changed}} modifiés, {{notComparable}} non comparables »;
  - followed by « Plus forte hausse : {{rate}} » and « Plus forte baisse : {{rate}} » when present.
- Table « Écarts par cas »:
  - columns Cas, Statut, Prime nette (réf. {{against}}), Prime nette ({{version}}), Écart, Écart %, Prime TTC (réf.), Prime TTC;
  - amounts through `formatMoney` and rates through `formatRate`;
  - the findings of a `NOT_COMPARABLE` case go in a row below it.
- Statuses:

  | Code | fr | en |
  |---|---|---|
  | UNCHANGED | Inchangé | Unchanged |
  | INCREASED | En hausse | Increased |
  | DECREASED | En baisse | Decreased |
  | CHANGED | Modifié | Changed |
  | NOT_COMPARABLE | Non comparable | Not comparable |

- [ ] **Step 1: Write failing tests** in `comparison.test.tsx`:
  - the Comparaison tab exists;
  - the selector defaults to the published version and excludes the current one;
  - the summary and the `TIERS_10CV` row show « En hausse », the gap and « +8,89 % »;
  - the NOT_COMPARABLE case shows its message;
  - changing the reference re-queries with `against`;
  - the case with no other version shows its message.
- [ ] **Step 2: Run** `pnpm exec vitest run src/studio/comparison.test.tsx`. Expected: FAIL.
- [ ] **Step 3: Implement**
- [ ] **Step 4: Run** `cd frontend && pnpm verify && CHROMIUM_EXECUTABLE=/opt/pw-browsers/chromium pnpm budget`. Expected: green, budgets met.
- [ ] **Step 5: Commit** `feat(studio): onglet Comparaison, non-régression entre versions`

### Task 8: Parcours, ADR-0006, documentation et état d'avancement

**Files:**
- Modify: `frontend/scripts/e2e-product-circuit.mjs`
- Create: `docs/adr/0006-excel-tables-non-regression.md`
- Modify: `docs/adr/README.md`, `docs/PLAN-DIRECTEUR.md` (version line 0.8, new annexe I row 0.8, end line), `frontend/README.md`
- Create: `docs/ETAT-AVANCEMENT.md`

**Interfaces:**
- Consumes: everything above.

- [ ] **Step 1: Extend the journey** after « le simulateur calcule… » and before submission, with two steps:
  - « dt exporte la table RC en Excel et la réimporte telle quelle » : Playwright `waitForEvent('download')`, then `setInputFiles` with the downloaded file, and the message « Table … importée ».
  - After publication, « dt crée la version suivante ; la comparaison avec la version publiée montre 2 cas inchangés » : « Nouvelle version », then the Comparaison tab and the summary.
- [ ] **Step 2: Run the journey on the full stack**
  Run: `bash /tmp/claude-0/s/846379751994/scratchpad/t9-1c.sh` (Maven install, compose, backend, build, `pnpm e2e:circuit`).
  Expected: every step ✔, and « aucune erreur JavaScript ».
- [ ] **Step 3: Write the docs**
  - ADR-0006 records:
    - the two-sheet format, read by position;
    - PUT on the table resource rather than a POST import;
    - the 1 Mio and inflate limits;
    - the regression at the compared version's date.
  - Plan directeur: version 0.8 and an annexe I row listing what is delivered and what is postponed. Postponed: simulation d'impact sur portefeuille, commentaire DT au-delà d'un seuil, tests de propriétés.
  - `ETAT-AVANCEMENT.md` lists, phase by phase from §15, what is delivered, by increment and PR, and what remains, with an estimate of what is left.
- [ ] **Step 4: Run** `cd tools/docs-site && npm run build`. Expected: the build succeeds.
- [ ] **Step 5: Commit** `test(e2e): export, import Excel et comparaison dans le circuit ; docs: ADR-0006, état d'avancement`

## Closing checks

- `cd backend && ./mvnw -B -q verify`: BUILD SUCCESS.
- `cd tools/spectral && npm run -s lint && npm test`: green.
- `cd frontend && pnpm verify && CHROMIUM_EXECUTABLE=/opt/pw-browsers/chromium pnpm budget`: green.
- `cd frontend/packages/api-client && pnpm -s check-generated`: no diff.
