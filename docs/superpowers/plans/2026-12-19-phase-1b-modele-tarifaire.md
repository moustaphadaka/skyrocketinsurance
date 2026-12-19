# Phase 1, incrément B — Modèle tarifaire : moteur CEL, tables de décision, jeux de tests et simulateur : plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** permettre à la Direction Technique de décrire le modèle tarifaire d'une version de produit (variables tarifaires, tables de décision, étapes de calcul par garantie en CEL) et ses jeux de tests, de voir les tests passer et la couverture des tables atteinte avant de soumettre, et de simuler une prime avec sa trace détaillée — par API et par les écrans du Product Studio.

**Architecture:** le modèle tarifaire fait partie de la définition de la version (`definition.pricing`) : il est enregistré par le même `PUT …/definition` (If-Match), couvert par la même empreinte que les visas, et relu par les mêmes contrôles. Un sous-paquet `product.studio.pricing` (Java pur) lit le modèle, le compile (conditions des tables, expressions CEL typées), l'exécute (prime nette par garantie puis total, trace) et joue les jeux de tests avec leur couverture. Deux contrôles s'ajoutent (`PRICING`, `TESTS`, §4.5 n°2 et n°10) ; l'API expose les résultats des tests et une simulation. Le microfrontend ajoute les onglets Tarification (lecture et éditeur), Tests et Simulateur.

**Tech Stack:** inchangée (Java 25, Maven, Spring Boot 4.2.1, JdbcClient, PostgreSQL 18 ; React 19, TanStack Query 5, Vitest, MSW ; Playwright) ; ajout de `dev.cel:cel` 0.16.0 (implémentation Java officielle de CEL, ADR-0004).

**Spec:** `docs/PLAN-DIRECTEUR.md` — §4.2 (méta-modèle : modèle tarifaire), §4.3 (moteur de tarification, décisions, tests et simulations), §4.5 n°2 et n°10, §4.8 n°5 et n°6 (écrans), §9.3, §9.6, §9.11, §15.2 (phase 1 : « tarification par API en simulation ») ; ADR-0004 (CEL), ADR-0009, ADR-0010, ADR-0021.

## Global Constraints

- Toutes les contraintes des plans de la phase 0 et de l'incrément 1A restent valables (Maven, RLS, `/api/v1`, camelCase, RFC 9457 bilingue, `If-Match` sur `PUT …/definition`, `Idempotency-Key` sur tout `POST`, contrats d'abord, budgets frontend, lecture de l'atelier réservée à `PRODUCT_DESIGNER`, `LEGAL_REVIEWER`, `RISK_CARRIER`, `TENANT_ADMIN`).
- Le modèle tarifaire est facultatif à l'enregistrement d'un brouillon ; il est exigé pour soumettre (contrôles `PRICING` et `TESTS` au vert). Forme invalide (types, champs inconnus, énumérations, tailles, formats décimaux) : 400 au `PUT` ; sens invalide (référence inconnue, syntaxe d'une cellule, expression CEL qui ne compile pas, test en échec) : enregistré, signalé par les contrôles avec un pointeur JSON.
- Variables tarifaires : code `^[a-z][A-Za-z0-9]{0,39}$`, type `NUMBER` (CEL `double`), `TEXT` (CEL `string`, liste de valeurs facultative), `BOOLEAN` (CEL `bool`). Les comparaisons numériques mixtes entier/décimal sont admises ; l'arithmétique exige des décimaux (`base * 2.0`) — le constat le dit.
- Tables de décision (§4.3) : politiques `UNIQUE` (exactement une ligne), `FIRST` (première ligne), `SUM` (somme des lignes) ; défaut facultatif ; cellules en syntaxe de tests unaires DMN réduite : `-` (toute valeur), valeur (`ESSENCE`, `7`, `true`), liste (`ESSENCE, DIESEL`), comparaison (`< 5`, `<= 5`, `> 5`, `>= 5`), intervalle (`[1..5[`, `[1..5]`, `]1..5]`, `]1..5[`). Résultat : nombre décimal en chaîne.
- Étapes par garantie, dans l'ordre : `TABLE` (`table`, `into`), `FORMULA` (`expression` CEL de type `double`, `into`), `COEFFICIENTS` (facteurs `{code, when, factor}` : `when` CEL `bool` ; multiplie `premium` par chaque facteur dont la condition est vraie), `FLOOR` (`minimum` : `premium = max(premium, minimum)`). La prime de la garantie est la valeur de `premium` après la dernière étape.
- Garanties tarifées : celles `INCLUDED` dans la formule choisie et les `OPTIONAL` demandées. Prime de chaque garantie arrondie au nombre de décimales de la devise (GNF, XOF : 0 ; USD, EUR : 2), demi vers le haut ; total = somme des primes arrondies. Prime négative, infinie ou non numérique : échec motivé, jamais 500.
- Jeux de tests : formule, options, entrées, primes attendues par garantie et total (chaînes décimales), tolérance absolue (défaut `0`). Couverture exigée : chaque ligne de table atteinte et chaque facteur appliqué par au moins un test.
- Entrées des tests et simulations : toutes les variables déclarées, `NUMBER` en nombre JSON, `TEXT` en chaîne (dans la liste si elle existe), `BOOLEAN` en booléen ; bornes `minimum`/`maximum` respectées.
- Niveaux `x-agent-risk` : lecture des résultats de tests et simulation `read`.
- Hors incrément (incrément 1C, avec le pack Guinée v0) : étapes `AJUSTEMENT`, `DUREE`, `FRACTIONNEMENT`, `FRAIS`, `TAXES`, `ARRONDI` de quittance ; tarif minimum RC du pack ; import et export Excel ; tests de propriétés ; non-régression et simulation d'impact sur portefeuille.

## Review Focus

1. Expression qui divise par zéro ou donne une prime négative : 422 `PRICING_FAILED` avec le pointeur de l'étape, jamais 500 (tests dans les tâches 3 et 5).
2. Table `UNIQUE` dont deux lignes se recouvrent, ou sans ligne applicable ni défaut : échec qui nomme la table et les lignes (tests dans les tâches 2 et 3).
3. Entrées de simulation fausses (variable manquante, inconnue, mauvais type, hors liste ou hors bornes, option absente de la formule) : 400 avec un pointeur `/inputs/<code>` par erreur (tests dans les tâches 3 et 5).
4. Modèle malformé au `PUT` (type faux, champ inconnu, liste démesurée) : 400 avec pointeur ; cellule ou expression invalide : enregistrée, contrôle `PRICING` en échec avec pointeur (tests dans les tâches 1 et 4).
5. Utilisateur anglophone : constats, échecs de tarification et écrans en anglais (tests dans les tâches 2, 4, 5 et 6).

---

### Task 1: Lecture du modèle tarifaire (forme)

**Files:**
- Create: `backend/core-platform/src/main/java/com/skyrocket/core/product/studio/pricing/{PricingModel,PricingVariable,VariableType,DecisionTable,HitPolicy,TableRow,CoveragePricing,PricingStep,StepType,Factor,PricingTest}.java`
- Modify: `.../product/studio/definition/{ProductDefinition,DefinitionReader}.java`
- Test: `.../product/studio/definition/DefinitionReaderTest.java`

**Interfaces:**
- Produces: `ProductDefinition` gagne un dernier composant `PricingModel pricing` (null si absent). `record PricingModel(List<PricingVariable> variables, List<DecisionTable> tables, List<CoveragePricing> coverages, List<PricingTest> tests)` ; `record PricingVariable(String code, LocalizedText label, VariableType type, List<String> values, BigDecimal minimum, BigDecimal maximum)` ; `enum VariableType {NUMBER, TEXT, BOOLEAN}` ; `record DecisionTable(String code, LocalizedText label, HitPolicy hitPolicy, List<String> inputs, List<TableRow> rows, BigDecimal defaultResult)` (JSON `default`) ; `enum HitPolicy {UNIQUE, FIRST, SUM}` ; `record TableRow(List<String> when, BigDecimal result)` ; `record CoveragePricing(String coverage, List<PricingStep> steps)` ; `record PricingStep(StepType type, String table, String into, String expression, List<Factor> factors, BigDecimal minimum)` ; `enum StepType {TABLE, FORMULA, COEFFICIENTS, FLOOR}` ; `record Factor(String code, String when, BigDecimal factor)` ; `record PricingTest(String code, LocalizedText label, String plan, List<String> options, Map<String, JsonNode> inputs, Map<String, BigDecimal> expectedCoverages, BigDecimal expectedTotal, BigDecimal tolerance)` (JSON `expected: {coverages: {RC: "…"}, total: "…"}`, `tolerance` facultative, défaut 0).
- Limites (`TOO_MANY`, `TOO_LONG`) : 50 variables, 30 tables, 8 entrées et 1000 lignes par table, 20 étapes par garantie, 50 facteurs par étape, 200 tests, 1000 caractères par expression ou cellule, 50 valeurs par variable. Résultats, facteurs, minimums, bornes et tolérances : chaînes décimales signées `^-?[0-9]{1,18}(\.[0-9]{1,6})?$` (le signe sert aux bornes ; une prime négative est refusée à l'exécution). Codes de table et de test : motif `CODE` existant ; codes de variable et `into` : `^[a-z][A-Za-z0-9]{0,39}$`.

- [ ] **Step 1: Write the failing tests** — `DefinitionReaderTest` : un modèle complet (variables `puissanceFiscale` NUMBER 1–50, `energie` TEXT `[ESSENCE, DIESEL]`, `zone` TEXT, `antivol` BOOLEAN ; table `RC_BASE` UNIQUE sur `puissanceFiscale, energie` avec trois lignes ; étapes RC `TABLE RC_BASE into base`, `FORMULA premium = base * 1.0`, `COEFFICIENTS` `ZONE_CONAKRY`, `FLOOR 50000` ; un test) se lit puis s'écrit à l'identique ; définition sans `pricing` → `pricing() == null` et réécriture sans clé `pricing` ; `"hitPolicy": "PRIORITY"` → `/pricing/tables/0/hitPolicy` `UNKNOWN_VALUE` ; `"type": "TAXES"` → `/pricing/coverages/0/steps/0/type` `UNKNOWN_VALUE` ; champ inconnu → `UNKNOWN_FIELD` ; 1001 lignes → `/pricing/tables/0/rows` `TOO_MANY` ; `"result": "12,5"` → `INVALID_FORMAT` ; code de variable `Puissance` → `INVALID_FORMAT` ; cellule `"[1..5["` ou expression `"base *"` se lisent sans erreur (le sens relève des contrôles).
- [ ] **Step 2: Run to verify failure** — Run: `cd backend && ./mvnw -B -q -pl core-platform test -Dtest=DefinitionReaderTest` — Expected: FAIL (compilation : types du paquet `pricing` absents).
- [ ] **Step 3: Implement** la lecture et l'écriture de `pricing` dans `DefinitionReader`, mêmes conventions de violations que les garanties.
- [ ] **Step 4: Run to verify pass** — même commande — Expected: PASS ; puis `./mvnw -B -q verify` — BUILD SUCCESS.
- [ ] **Step 5: Commit** — `feat(product): modèle tarifaire dans la définition (lecture et écriture)`

### Task 2: Compilation — cellules, tables de décision, expressions CEL

**Files:**
- Modify: `backend/core-platform/pom.xml` (`dev.cel:cel` 0.16.0)
- Create: `.../product/studio/pricing/{CellCondition,CompiledTable,PricingCompiler,CompiledPricing}.java`
- Test: `.../product/studio/pricing/{CellConditionTest,PricingCompilerTest}.java`

**Interfaces:**
- Produces: `CellCondition.parse(String cell, VariableType type) -> CellCondition` (lève `IllegalArgumentException` au message bilingue `LocalizedMessage` via `CellCondition.SyntaxError`) ; `boolean matches(Object value)`.
- Produces: `PricingCompiler.compile(ProductDefinition definition) -> CompiledPricing` ; `record CompiledPricing(PricingModel model, Map<String, CompiledTable> tables, Map<String, List<CompiledStep>> steps, List<Finding> findings)` — `findings` vide si le modèle est exécutable. `CompiledTable.lookup(Map<String, Object> inputs) -> Lookup` (`record Lookup(double result, List<Integer> rows)` ; lève `PricingFailure`).
- Produces: `PricingFailure extends RuntimeException` avec `String pointer()` et `LocalizedMessage message()`.
- Constats de compilation (pointeurs sous `/pricing`) : modèle absent → `/pricing` ; garantie de la définition sans entrée tarifaire (§4.5 n°2 « composant tarifaire ») → `/coverages/<i>` ; entrée tarifaire d'une garantie inconnue ou en double ; codes de variable, de table, de test en double ; entrée de table inconnue ; nombre de cellules ≠ nombre d'entrées ; cellule illisible ou valeur hors liste ; table inconnue ; `into` en double ou égal à une variable ; expression qui ne compile pas ou n'est pas du bon type (message CEL repris, colonne, conseil « écrivez 2.0 » sur un mélange entier/décimal) ; `COEFFICIENTS`/`FLOOR` avant tout `premium` ; `premium` jamais affecté ; champ requis par le type d'étape absent.

- [ ] **Step 1: Write the failing tests** — `CellConditionTest` : `-` accepte tout ; `ESSENCE` ; `ESSENCE, DIESEL` ; `7` contre 7.0 ; `true` ; `< 5`, `>= 5` ; `[1..5[` accepte 1 et 4.99, refuse 5 ; `]1..5]` refuse 1, accepte 5 ; `[5..1]` et `[1..` refusés (`SyntaxError`) ; `abc` sur NUMBER refusé ; message d'erreur en français et en anglais. `PricingCompilerTest` : le modèle de la tâche 1 compile sans constat ; `UNIQUE` dont deux lignes s'appliquent → `PricingFailure` nommant `RC_BASE` et les lignes 1 et 3, pointeur `/pricing/tables/0` ; sans ligne ni défaut → `PricingFailure` ; avec défaut → défaut ; `FIRST` → première ; `SUM` → somme et lignes atteintes ; `base * 2` → constat `/pricing/coverages/0/steps/1/expression` contenant « 2.0 » ; `zone == 1` (bool attendu de type faux) → constat ; variable inconnue → constat ; garantie `VOL` sans entrée tarifaire → constat `/coverages/3` ; `FLOOR` en première étape → constat ; constats lisibles en anglais.
- [ ] **Step 2: Run to verify failure** — Run: `cd backend && ./mvnw -B -q -pl core-platform test -Dtest='CellConditionTest,PricingCompilerTest'` — Expected: FAIL (classes absentes).
- [ ] **Step 3: Implement.** CEL : `CelFactory.standardCelBuilder()` avec `enableHeterogeneousNumericComparisons(true)` ; un environnement par étape (variables déclarées + `into` déjà affectés, `double`) ; programmes compilés une fois. Vérifier avec `./mvnw dependency:tree` que la gestion de dépendances de Spring Boot n'impose pas une version de `protobuf-java` incompatible.
- [ ] **Step 4: Run to verify pass** — même commande — Expected: PASS ; `./mvnw -B -q verify` — BUILD SUCCESS (modularité incluse).
- [ ] **Step 5: Commit** — `feat(product): compilation du modèle tarifaire (tables de décision et CEL)`

### Task 3: Moteur — prime par garantie, total, trace ; jeux de tests et couverture

**Files:**
- Create: `.../product/studio/pricing/{PricingRequest,PricingResult,CoveragePremium,TraceStep,PricingEngine,PricingTests,TestReport,TestOutcome}.java`
- Test: `.../product/studio/pricing/{PricingEngineTest,PricingTestsTest}.java`

**Interfaces:**
- Produces: `record PricingRequest(String plan, List<String> options, Map<String, JsonNode> inputs)` ; `PricingEngine.price(CompiledPricing compiled, ProductDefinition definition, CurrencyCode currency, PricingRequest request) -> PricingResult` ; `record PricingResult(CurrencyCode currency, String plan, List<CoveragePremium> coverages, BigDecimal total)` ; `record CoveragePremium(String coverage, BigDecimal premium, List<TraceStep> trace)` ; `record TraceStep(int index, StepType type, String label, BigDecimal value, List<Integer> rows, List<String> factors)` (`label` : table, `into` ou « premium » ; valeur à 6 décimales au plus).
- Lève `BusinessException(VALIDATION_FAILED)` (pointeurs `/plan`, `/options/<i>`, `/inputs/<code>` ; codes `REQUIRED`, `UNKNOWN_VALUE`, `UNKNOWN_FIELD`, `INVALID_TYPE`, `OUT_OF_RANGE`) pour une requête fausse, et `PricingFailure` pour un calcul impossible (pointeur de l'étape ou de la table).
- Produces: `PricingTests.run(CompiledPricing compiled, ProductDefinition definition, CurrencyCode currency) -> TestReport` ; `record TestReport(List<TestOutcome> outcomes, List<Finding> uncovered)` ; `record TestOutcome(String code, boolean passed, Map<String, BigDecimal> actualCoverages, BigDecimal actualTotal, List<Finding> findings)` — un test dont la requête est fausse ou dont le calcul échoue est en échec avec son constat ; `uncovered` liste chaque ligne de table (`/pricing/tables/<t>/rows/<r>`) et chaque facteur (`/pricing/coverages/<c>/steps/<s>/factors/<f>`) qu'aucun test n'atteint.

- [ ] **Step 1: Write the failing tests** — `PricingEngineTest` (modèle de la tâche 1, produit GNF) : `TIERS`, `puissanceFiscale 7`, `ESSENCE`, `CONAKRY`, `antivol false` → RC = base de la ligne × 1.2, arrondie à l'unité, trace de 4 étapes avec la ligne atteinte et le facteur `ZONE_CONAKRY` ; total = somme ; option `BRIS_GLACES` demandée sur `TIERS` (absente de la formule) → `VALIDATION_FAILED` `/options/0` ; variable manquante, inconnue, `"7"` au lieu de 7, `GPL` hors liste, 0 sous le minimum → cinq violations aux pointeurs `/inputs/<code>` ; formule `premium = base / 0.0` → `PricingFailure` pointeur `/pricing/coverages/0/steps/1` ; prime négative → `PricingFailure` ; devise USD → 2 décimales ; `FLOOR` relève une prime trop basse. `PricingTestsTest` : deux tests justes couvrant toutes les lignes et le facteur → tous `passed`, `uncovered` vide ; attendu faux de 1 GNF avec tolérance 0 → échec, avec tolérance 1 → succès ; ligne 3 jamais atteinte → `uncovered` contient `/pricing/tables/0/rows/2` ; test sur une formule inconnue → échec avec constat.
- [ ] **Step 2: Run to verify failure** — Run: `cd backend && ./mvnw -B -q -pl core-platform test -Dtest='PricingEngineTest,PricingTestsTest'` — Expected: FAIL.
- [ ] **Step 3: Implement.** Calcul en `double` (comme le classeur de l'actuaire), conversion `BigDecimal.valueOf` puis arrondi `HALF_UP` à `currency.decimals()` par garantie ; refus de `NaN`, des infinis et des primes négatives.
- [ ] **Step 4: Run to verify pass** — même commande — Expected: PASS ; `./mvnw -B -q verify` — BUILD SUCCESS.
- [ ] **Step 5: Commit** — `feat(product): moteur de tarification, trace et jeux de tests avec couverture`

### Task 4: Contrôles `PRICING` et `TESTS`, cache, données de démonstration

**Files:**
- Modify: `.../product/studio/checks/ProductChecks.java`, `.../product/studio/ProductStudioService.java`, `backend/core-platform/src/main/resources/db/dev/*` (seed de l'atelier : modèle tarifaire et tests pour les versions de démonstration), `contracts/openapi/product-studio.yaml` (schémas `PricingModel` et dépendants dans `ProductDefinition`)
- Create: `.../product/studio/pricing/PricingCache.java`
- Test: `.../product/studio/checks/ProductChecksTest.java`, `.../product/studio/ProductStudioApiTest.java`, `.../product/studio/ProductCircuitApiTest.java` (définitions de test complétées d'un modèle et de tests justes), `ContractConformanceTest`

**Interfaces:**
- Produces: `ProductChecks.run` renvoie sept contrôles, dans l'ordre : `STRUCTURE`, `COVERAGE_ATTRIBUTES`, `MOTOR_LIABILITY`, `AMOUNTS`, `TRANSLATIONS`, `PRICING` (constats de `PricingCompiler`), `TESTS` (§4.5 n°10 : au moins un test ; chaque test au vert — constat `/pricing/tests/<i>` avec l'écart par garantie — ; couverture complète ; si `PRICING` échoue, un seul constat « corrigez d'abord le modèle tarifaire » sur `/pricing`).
- Produces: `PricingCache` (bean) : `CompiledPricing compiled(String fingerprint, ProductDefinition definition)` et `TestReport report(String fingerprint, CurrencyCode currency, …)` bornés (256 entrées, LRU) ; la clé comprend l'empreinte et la devise. `ProductChecks.run` reçoit le résultat compilé et le rapport (signature `run(ProductHeader, ProductDefinition, CompiledPricing, TestReport)`).
- Le seed de développement donne à la version brouillon de démonstration un modèle complet et juste (les contrôles passent), pour que l'écran montre un exemple.

- [ ] **Step 1: Write the failing tests** — `ProductChecksTest` : définition complète avec modèle et tests justes → sept contrôles `PASSED` ; sans modèle → `PRICING` et `TESTS` `FAILED` ; test faux → `TESTS` `FAILED` pointeur `/pricing/tests/0`, message citant la garantie, l'attendu et l'obtenu, en français et en anglais ; ligne non couverte → `TESTS` `FAILED`. `ProductStudioApiTest` : `PUT …/definition` avec une expression qui ne compile pas → 200, `GET …/checks` montre `PRICING` `FAILED` avec le pointeur ; avec `"hitPolicy": "PRIORITY"` → 400 pointeur ; la soumission d'un brouillon sans modèle → 422 `PRODUCT_CHECKS_FAILED` listant `PRICING`. Les tests existants du circuit restent verts avec les définitions complétées.
- [ ] **Step 2: Run to verify failure** — Run: `cd backend && ./mvnw -B -q -pl core-platform test -Dtest='ProductChecksTest,ProductStudioApiTest,ProductCircuitApiTest'` — Expected: FAIL.
- [ ] **Step 3: Implement** ; mettre à jour le contrat (`ProductDefinition.pricing` facultatif et ses schémas) et le régénérer côté frontend (`pnpm --filter @skyrocket/api-client generate`).
- [ ] **Step 4: Run to verify pass** — Run: `cd backend && ./mvnw -B -q verify && (cd ../tools/spectral && npm test) && cd ../frontend && pnpm check-generated` — Expected: BUILD SUCCESS ; Spectral sans alerte ; types générés à jour.
- [ ] **Step 5: Commit** — `feat(product): contrôles du modèle tarifaire et des jeux de tests`

### Task 5: API — résultats des tests et simulation

**Files:**
- Modify: `.../product/studio/{ProductStudioController,ProductStudioService,StudioLinks}.java`, `shared-kernel/.../error/ErrorCode.java` (`PRICING_FAILED`, 422), `contracts/openapi/product-studio.yaml`, `resources/discovery/llms.txt`, `docs/api-guidelines.md`
- Create: `.../product/studio/{TestResults,SimulationRequest,SimulationResult}.java`
- Test: `.../product/studio/ProductPricingApiTest.java`, `ContractConformanceTest`

**Interfaces:**
- Produces: `GET /api/v1/product-studio/products/{code}/versions/{version}/test-results` (`getProductVersionTestResults`, `x-agent-risk: read`) → 200 `TestResults {status: PASSED|FAILED|NOT_RUNNABLE, outcomes: [{code, label, passed, expected: {coverages, total}, actual: {coverages, total}, findings}], uncovered: [Finding]}` ; `NOT_RUNNABLE` quand `PRICING` échoue (avec ses constats).
- Produces: `POST …/versions/{version}/simulations` (`simulateProductVersionPremium`, `x-agent-risk: read`, `Idempotency-Key` comme tout `POST`) corps `{plan, options, inputs}` → 200 `SimulationResult {currency, plan, coverages: [{coverage, premium: Money, trace: [{index, type, label, value, rows, factors}]}], total: Money}` ; 400 `VALIDATION_FAILED` (requête fausse) ; 422 `PRICING_FAILED` (modèle non exécutable : constats de `PRICING` en `errors` ; calcul impossible : pointeur de l'étape) ; ouvert aux quatre rôles de l'atelier, quel que soit le statut de la version.
- `_links` de la version : `testResults`, `simulations`.

- [ ] **Step 1: Write the failing tests** — `ProductPricingApiTest` : brouillon au modèle juste → `GET test-results` `PASSED` avec un résultat par test ; simulation `TIERS` → 200, primes en chaînes décimales GNF, trace ; même simulation en `Accept-Language: en` → mêmes montants ; entrées fausses → 400 avec un pointeur par erreur ; formule `base / 0.0` → 422 `PRICING_FAILED` pointeur `/pricing/coverages/0/steps/1`, message anglais en `en` ; modèle absent → 422 `PRICING_FAILED` et `test-results` `NOT_RUNNABLE` ; `LEGAL_REVIEWER` simule une version soumise → 200 ; rôle hors atelier → 403 ; sans `Idempotency-Key` → 400 ; autre locataire → 404.
- [ ] **Step 2: Run to verify failure** — Run: `cd backend && ./mvnw -B -q -pl core-platform test -Dtest='ProductPricingApiTest,ContractConformanceTest'` — Expected: FAIL.
- [ ] **Step 3: Implement** contrat d'abord, puis contrôleur et service (lecture seule : ni audit ni transaction d'écriture).
- [ ] **Step 4: Run to verify pass** — Run: `cd backend && ./mvnw -B -q verify && (cd ../tools/spectral && npm test)` — Expected: BUILD SUCCESS ; Spectral sans alerte.
- [ ] **Step 5: Commit** — `feat(product): résultats des jeux de tests et simulation de prime par API`

### Task 6: Frontend — client, onglets Tarification (lecture), Tests et Simulateur

**Files:**
- Modify: `frontend/packages/api-client/src/{generated/product-studio.ts,types.ts,client.ts,index.ts,testing.ts}`, `frontend/apps/mfe-product-studio/src/{i18n.ts,studio.css}`, `.../studio/{VersionPage.tsx,labels.ts}`
- Create: `.../studio/{PricingView.tsx,TestResultsPanel.tsx,SimulatorPanel.tsx}`
- Test: `frontend/packages/api-client/src/client.test.ts`, `.../studio/pricing-view.test.tsx`

**Interfaces:**
- Produces (client) : types `PricingModel`, `TestResults`, `SimulationRequest`, `SimulationResult` ; `getProductVersionTestResults(code, number) -> TestResults` ; `simulateProductVersionPremium(code, number, body, {idempotencyKey}) -> SimulationResult`.
- Onglets de la version : Définition, Tarification, Tests, Simulateur, Contrôles, Historique. Tarification : variables (code, type, libellé, valeurs ou bornes), chaque table en grille (`<table>` avec en-têtes = entrées + « Résultat »), étapes par garantie. Tests : statut global, tableau test × (attendu, obtenu, écart) par garantie et total, lignes non couvertes. Simulateur : formule, options de la formule (cases), un champ typé par variable (nombre, liste, case), bouton « Calculer », primes par garantie et total en `MoneyText`, trace dépliable ; erreurs 400 sous les champs, 422 dans une alerte ; une clé d'idempotence par calcul.

- [ ] **Step 1: Write the failing tests** — `client.test.ts` : la simulation envoie `Idempotency-Key` et le corps, `getProductVersionTestResults` lit le JSON. `pricing-view.test.tsx` (MSW) : l'onglet Tarification affiche la grille `RC_BASE` avec ses cellules `[1..8[` ; l'onglet Tests affiche « 2 tests sur 2 réussis » et, pour un test en échec, l'attendu et l'obtenu ; le simulateur envoie formule, options et entrées typées (nombre JSON) puis affiche « 120 000 GNF » ; une erreur 400 `/inputs/puissanceFiscale` s'affiche sous le champ ; un 422 `PRICING_FAILED` s'affiche dans une alerte ; en anglais, l'onglet s'intitule « Pricing ».
- [ ] **Step 2: Run to verify failure** — Run: `cd frontend && pnpm nx run-many -t test -p @skyrocket/api-client @skyrocket/mfe-product-studio` — Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run to verify pass** — Run: `cd frontend && pnpm verify` — Expected: tout vert, budgets respectés.
- [ ] **Step 5: Commit** — `feat(product-studio): onglets tarification, tests et simulateur`

### Task 7: Frontend — éditeur du modèle : variables et tables

**Files:**
- Create: `.../studio/{pricing-state.ts,PricingEditor.tsx,VariableEditor.tsx,TableEditor.tsx}`
- Modify: `.../studio/{VersionPage.tsx,DefinitionEditor.tsx,definition-state.ts}`, `i18n.ts`, `studio.css`
- Test: `.../studio/{pricing-state.test.ts,pricing-editor.test.tsx}`

**Interfaces:**
- Produces: `pricingReducer(state: PricingModel, action)` : `reset`, `addVariable`, `updateVariable(index, changes)` (renommer une variable renomme ses usages dans les entrées de tables), `removeVariable`, `addTable`, `updateTable(index, changes)`, `removeTable`, `addRow(tableIndex)`, `updateCell(tableIndex, rowIndex, column, text)`, `updateRowResult`, `removeRow`, `setTableInputs(tableIndex, inputs)` (ajoute ou retire la colonne de cellules `-`).
- L'éditeur s'ouvre par « Modifier la tarification » (même gabarit `updateDefinition`) ; il envoie `PUT …/definition` avec la définition courante et le modèle édité (If-Match) ; même gestion du 412 et des erreurs par pointeur que l'éditeur de définition ; l'éditeur de définition conserve `pricing` tel quel. Saisie des valeurs d'une variable TEXT : liste séparée par des virgules.

- [ ] **Step 1: Write the failing tests** — `pricing-state.test.ts` : ajout d'une variable ; renommage propagé aux entrées des tables ; ajout d'une entrée à une table → chaque ligne gagne une cellule `-` ; retrait → la colonne disparaît. `pricing-editor.test.tsx` : saisir une variable et une table de deux lignes puis enregistrer envoie le modèle attendu avec If-Match ; la définition (garanties) est renvoyée inchangée ; 400 `/pricing/tables/0/rows/1/result` → message sous la cellule ; 412 → alerte « Recharger » sans perte de la saisie ; l'éditeur de définition renvoie `pricing` inchangé.
- [ ] **Step 2: Run to verify failure** — Run: `cd frontend && pnpm nx test @skyrocket/mfe-product-studio` — Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run to verify pass** — Run: `cd frontend && pnpm verify` — Expected: tout vert.
- [ ] **Step 5: Commit** — `feat(product-studio): éditeur du modèle tarifaire — variables et tables`

### Task 8: Frontend — éditeur du modèle : étapes par garantie et jeux de tests

**Files:**
- Create: `.../studio/{StepsEditor.tsx,TestsEditor.tsx}`
- Modify: `.../studio/{pricing-state.ts,PricingEditor.tsx}`, `i18n.ts`, `studio.css`
- Test: `.../studio/{pricing-state.test.ts,pricing-editor.test.tsx}`

**Interfaces:**
- Produces (réducteur) : `addStep(coverage, type)`, `updateStep(coverage, index, changes)`, `moveStep(coverage, index, delta)`, `removeStep`, `addFactor`, `updateFactor`, `removeFactor`, `addTest`, `updateTest(index, changes)`, `setTestInput(index, variable, value)` (valeur typée selon la variable), `setExpected(index, coverage | 'total', amount)`, `removeTest`. Chaque garantie de la définition a sa section d'étapes ; les champs affichés dépendent du type d'étape ; renommer une table renomme ses étapes ; un test propose la formule, ses options, un champ typé par variable et une prime attendue par garantie tarifée et pour le total.

- [ ] **Step 1: Write the failing tests** — réducteur : ajout et déplacement d'étapes, renommage de table propagé, valeur de test typée (nombre JSON pour NUMBER) ; éditeur : saisir les étapes `TABLE` puis `COEFFICIENTS` de RC et un test, enregistrer → corps attendu ; un constat `PRICING` renvoyé par les contrôles s'affiche après l'enregistrement dans le panneau des contrôles.
- [ ] **Step 2: Run to verify failure** — Run: `cd frontend && pnpm nx test @skyrocket/mfe-product-studio` — Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run to verify pass** — Run: `cd frontend && pnpm verify` — Expected: tout vert, budget du distant respecté.
- [ ] **Step 5: Commit** — `feat(product-studio): éditeur du modèle tarifaire — étapes et jeux de tests`

### Task 9: Bout en bout, ADR-0004 et documentation

**Files:**
- Modify: `frontend/scripts/e2e-product-circuit.mjs`, `infra/docker-compose/smoke-test.sh` (si besoin), `docs/adr/README.md`, `docs/PLAN-DIRECTEUR.md` (version 0.6, annexes F et I), `frontend/README.md`
- Create: `docs/adr/0004-cel-et-tables-de-decision.md`

**Interfaces:**
- Le parcours E2E ajoute, avant la soumission : `dt` saisit la variable `puissanceFiscale`, la table `RC_BASE` (`[1..8[` → 100000, `>= 8` → 150000), l'étape RC `TABLE RC_BASE into premium` et deux tests ; l'onglet Tests montre « 2 tests sur 2 réussis » ; le simulateur calcule 150 000 GNF pour une puissance de 10. Le reste du circuit est inchangé.

- [ ] **Step 1: Write the failing check** — étendre le script E2E (étapes ci-dessus) ; Run: pile locale (`docker compose … down -v && up -d --wait`), backend relancé, `pnpm e2e:circuit` sur les builds de la tâche 5 — Expected: FAIL à l'étape « dt saisit le modèle tarifaire » (éditeur absent avant les tâches 7-8 ; ici, contre le code final, l'étape échoue tant que le script n'est pas aligné sur les libellés réels).
- [ ] **Step 2: Implement** l'alignement du script, l'ADR-0004 (contexte, décision CEL et tables DMN réduites, conséquences : arithmétique en `double`, décimaux obligatoires, arrondi par garantie, cache par empreinte, Excel reporté) et la documentation.
- [ ] **Step 3: Run to verify pass** — même commande — Expected: toutes les étapes ✔ ; smoke OK.
- [ ] **Step 4: Commit** — `test(e2e): modèle tarifaire et simulateur dans le circuit ; docs: ADR-0004`
