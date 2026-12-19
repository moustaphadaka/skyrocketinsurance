# Phase 1, incrément C — Pack juridictionnel Guinée v0 et prime TTC : plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** donner à la plateforme son premier pack juridictionnel daté (Guinée v0) et, à partir de lui, faire passer la tarification de la prime nette à la **prime TTC** d'une quittance — coût de police, taxes et contributions par catégorie fiscale, arrondi de la quittance à la centaine en GNF — avec le **tarif minimum RC** du pack appliqué en dernier, deux contrôles bloquants (§4.5 n°4 et n°5), des jeux de tests qui vérifient la prime TTC, et le tout visible dans le Product Studio.

**Architecture:** un pack est un fichier JSON versionné du dépôt (`jurisdiction-packs/GN/2026.1.json`, « configuration d'amorçage versionnée », §14), lu au démarrage par le module `referential` (`JurisdictionPacks`, en mémoire, validé ; démarrage refusé si un pack est invalide) et exposé par `GET /api/v1/jurisdiction-packs/{jurisdiction}?date=`. Le pack en vigueur à une date est celui de plus grande `effectiveFrom` inférieure ou égale à cette date. Le paquet `product.studio.pricing` reçoit un `PricingContext` (devise, branche, juridiction, date, pack) : le compilateur compile la table du tarif minimum RC du pack contre les variables du produit, le moteur l'applique (étape `FLOOR` avec `source: JURISDICTION_PACK`) puis calcule la quittance (`Invoice`). La date de référence d'une version est sa date de commercialisation si elle existe, sinon le jour (UTC) ; la simulation peut en donner une autre.

**Tech Stack:** inchangée (Java 25, Maven, Spring Boot 4.2.1, Jackson 3, JdbcClient, PostgreSQL 18, `dev.cel:cel` 0.16.0 ; React 19, TanStack Query 5, Vitest, MSW ; Playwright).

**Spec:** `docs/PLAN-DIRECTEUR.md` — §4.3 (étapes `PLANCHER`, `FRAIS`, `TAXES`, `ARRONDI` ; tests), §4.5 n°4 et n°5, §5.8 (quittance ; arrondi, décision n°21), §8.2 (module `referential`), §11.1 à §11.3 (packs, gouvernance, pack Guinée), §14 (`jurisdiction-packs/`), §15.2 (phase 1 : « pack Guinée v0 »), annexe B (étapes `source: JURISDICTION_PACK`), annexe F (ADR-0005).

## Global Constraints

- Toutes les contraintes de la phase 0 et des incréments 1A et 1B restent valables (Maven, RLS, `/api/v1`, camelCase, RFC 9457 bilingue, `If-Match`, `Idempotency-Key` sur tout `POST`, contrats d'abord, budgets frontend, lecture de l'atelier réservée à `PRODUCT_DESIGNER`, `LEGAL_REVIEWER`, `RISK_CARRIER`, `TENANT_ADMIN`).
- **Aucun taux, frais ou tarif minimum réel n'est présumé** (§11.3 : « aucun taux n'est présumé ») : le pack GN v0 de production ne porte que l'identité connue (régime, devise, arrondi de la décision n°21, langues) et des listes vides ; les packs de développement et de test portent des valeurs **fictives**, dites fictives dans leur `remark`.
- Un pack publié ne change plus : toute modification est une nouvelle version, d'`effectiveFrom` plus tardive (§11.2). Deux packs d'une même juridiction ne partagent ni version ni `effectiveFrom`.
- Fichier : `<racine>/<JURIDICTION>/<version>.json`, juridiction `^[A-Z]{2}$`, version `^[0-9]{4}\.[0-9]{1,3}$` ; le nom du fichier et le contenu concordent.
- Emplacements (`skyrocket.jurisdiction-packs.locations`, liste de motifs Spring) : défaut `classpath*:jurisdiction-packs/*/*.json` (racine `jurisdiction-packs/` du dépôt copiée par Maven) ; profil `dev` : `classpath*:jurisdiction-packs-dev/*/*.json` **à la place** du défaut ; tests d'intégration : `classpath*:jurisdiction-packs-test/*/*.json`.
- Quittance (une seule, au comptant) : prime nette = somme des primes des garanties (déjà au franc) ; coût de police = montant de la première tranche du barème de la branche dont `upTo` ≥ prime nette (dernière tranche sans `upTo`) ; chaque taxe = (primes des garanties dont la catégorie fiscale est listée + coût de police si `includeFees`) × `rate`, arrondie à la précision de la devise, demi vers le haut, omise si son assiette est nulle ; sous-total = prime nette + coût de police + taxes ; arrondi = `RoundingRule.apply(sous-total) − sous-total` (GNF : centaine, `HALF_UP`, décision n°21), hors assiette des taxes, 0 si le pack n'a pas d'arrondi ; total TTC = sous-total + arrondi. Pas de quittance si aucun pack n'est en vigueur ou si la devise du pack diffère de celle du produit.
- Tarif minimum RC : le pack fournit, par branche automobile, une table de décision (format des tables 1B, politiques `UNIQUE` ou `FIRST`) dont les entrées sont des **codes de variables du produit** ; l'étape `{"type": "FLOOR", "source": "JURISDICTION_PACK"}` applique `premium = max(premium, minimum du pack)`. Ses lignes ne comptent pas dans la couverture exigée des jeux de tests.
- Taux : décimal dans [0, 1] (`"0.10"`) ; montants : décimaux positifs ou nuls, sans plus de décimales que la devise du pack.
- Niveaux `x-agent-risk` : lecture du pack `read`.
- Hors incrément (1D et suivants) : étapes `AJUSTEMENT`, `DUREE` (exprimable avec une variable, une table et une formule), `FRACTIONNEMENT` et échéancier ; frais Carte Brune ; import et export Excel ; tests de propriétés ; non-régression et simulation d'impact ; circuit de gouvernance des packs (soumission, visa, publication), table `referential.jurisdiction_pack` et écran d'édition des packs ; ressource MCP `jurisdiction://` ; liste des branches à RC obligatoire tirée du pack (elle reste `ProductChecks.MOTOR_LINES`).

## Review Focus

1. Aucun pack en vigueur à la date (date antérieure au premier pack, juridiction sans pack) : la simulation rend les primes nettes **sans** `invoice` ni `pack` ; une étape de plancher du pack devient un constat `PRICING` qui nomme la juridiction et la date ; `REGULATORY_FLOOR` et `TAXES_AND_FEES` échouent avec le même message ; `GET /jurisdiction-packs/XX` répond 404 — jamais 500 (tests dans les tâches 2, 3, 4, 5 et 6).
2. Garantie dont la catégorie fiscale est inconnue du pack : non taxée dans la quittance, `TAXES_AND_FEES` en échec au pointeur `/coverages/i/taxCategory` avec la liste des catégories du pack (tests dans les tâches 4 et 5).
3. Fichier de pack invalide (taux > 1, tranches non croissantes, dernière tranche bornée, version en double, nom de fichier discordant, catégorie inconnue d'une taxe) : le démarrage échoue avec le fichier et le pointeur en cause (test dans la tâche 1).
4. Table du tarif minimum du pack qui lit une variable absente du produit, ou une cellule incompatible avec le type de la variable : constat `PRICING` au pointeur de l'étape, modèle non exécutable, 422 et non 500 à la simulation (tests dans les tâches 3 et 6).
5. Arrondi : sous-total au milieu de l'incrément (174 250 → 174 300, arrondi +50), sous la moitié (174 240 → 174 200, arrondi −40), devise sans arrondi de quittance (pas de ligne d'arrondi), arrondi hors assiette des taxes ; utilisateur anglophone : libellés des taxes et messages en anglais (tests dans les tâches 4, 6 et 7).

---

### Task 1: Pack juridictionnel — modèle, lecture et chargement

**Files:**
- Create: `jurisdiction-packs/GN/2026.1.json`, `jurisdiction-packs/README.md`
- Create: `backend/core-platform/src/main/java/com/skyrocket/core/referential/{JurisdictionPack,JurisdictionPacks}.java`, `.../referential/internal/JurisdictionPackReader.java`
- Create: `backend/core-platform/src/main/resources/jurisdiction-packs-dev/GN/2026.1.json`, `backend/core-platform/src/test/resources/jurisdiction-packs-test/GN/{2000.1,2999.1}.json`
- Modify: `backend/core-platform/pom.xml` (ressource `../../jurisdiction-packs` → `jurisdiction-packs`), `.../resources/application.yml`, `.../resources/application-dev.yml`, `.../test/java/com/skyrocket/core/support/IntegrationTest.java`
- Test: `.../test/java/com/skyrocket/core/referential/{JurisdictionPackReaderTest,JurisdictionPacksTest}.java`

**Interfaces:**
- Produces : `public record JurisdictionPack(String jurisdiction, String version, LocalDate effectiveFrom, Map<String,String> label, Map<String,String> remark, String legalRegime, CurrencyCode currency, RoundingRule invoiceRounding, List<String> languages, List<TaxCategory> taxCategories, List<Tax> taxes, List<FeeScale> policyFees, List<MotorLiabilityMinimum> motorLiabilityMinimums)` (`remark` et `invoiceRounding` nullables ; listes absentes = vides) avec records imbriqués `TaxCategory(String code, Map<String,String> label)`, `Tax(String code, Map<String,String> label, BigDecimal rate, List<String> categories, boolean includeFees)`, `FeeScale(List<String> linesOfBusiness, List<FeeBand> bands)` + `BigDecimal fee(BigDecimal netPremium)`, `FeeBand(BigDecimal upTo, BigDecimal amount)` (`upTo` null = sans limite), `MotorLiabilityMinimum(List<String> linesOfBusiness, RateTable table)`, `RateTable(String code, Map<String,String> label, String hitPolicy, List<String> inputs, List<RateTableRow> rows, BigDecimal defaultResult)` (JSON `default`), `RateTableRow(List<String> when, BigDecimal result)` ; méthodes `String id()` (`"GN 2026.1"`), `Optional<FeeScale> policyFees(String lineOfBusiness)`, `Optional<MotorLiabilityMinimum> motorLiabilityMinimum(String lineOfBusiness)`, `boolean hasTaxCategory(String code)`.
- Produces : `@Component public class JurisdictionPacks` — `Optional<JurisdictionPack> inForce(String jurisdiction, LocalDate date)`, `List<JurisdictionPack> all()` (triés par juridiction puis `effectiveFrom`) ; construit depuis `skyrocket.jurisdiction-packs.locations` ; constructeur de test `JurisdictionPacks(List<JurisdictionPack>)`.
- Produces : `JurisdictionPackReader.read(String source, JsonNode json) -> JurisdictionPack`, qui lève `IllegalStateException("<source> : <pointeur> <message> ; …")` listant toutes les violations. Libellés : objet `{fr, en?}`, `fr` obligatoire. Codes de catégorie et de taxe `^[A-Z][A-Z0-9_]{1,39}$`, uniques ; branches `^[A-Z][A-Z_]{1,39}$`, une branche dans un seul barème et une seule table de minimum ; `invoiceRounding` `{increment: décimal > 0, mode: HALF_UP|UP|DOWN}` ; langues non vides parmi `fr`, `en` ; table : code `^[A-Z0-9][A-Z0-9_-]{1,39}$`, `hitPolicy` `UNIQUE` ou `FIRST`, entrées au motif des variables `^[a-z][A-Za-z0-9]{0,39}$`, au moins une, chaque ligne avec autant de cellules que d'entrées, résultat ≥ 0 ; la syntaxe des cellules est vérifiée à la compilation du produit (tâche 3). Champ inconnu refusé.
- Valeurs du pack de **production** GN 2026.1 : `effectiveFrom` `2026-01-01`, libellé « Pack Guinée v0 » / « Guinea pack v0 », `remark` qui dit que taxes, coût de police et tarif minimum RC restent à saisir après validation (§11.3), `legalRegime` `GN_CODE_ASSURANCES_2016`, `GNF`, arrondi `100` `HALF_UP`, langues `fr`, `en`, listes vides.
- Valeurs **fictives** des packs de développement (GN 2026.1, `effectiveFrom` 2026-01-01) et de test (GN 2000.1, `effectiveFrom` 2000-01-01), identiques : catégories `AUTO_RC`, `AUTO_DOMMAGES`, `MRH` ; taxes `TAXE_CONTRATS` (0.10, les trois catégories, `includeFees` vrai) et `CONTRIBUTION_FGA` (0.025, `AUTO_RC`) ; coût de police `AUTOMOBILE`, `DEUX_TROIS_ROUES` : ≤ 100 000 → 3 000, ≤ 500 000 → 5 000, au-delà → 10 000, `HABITATION` : 2 500 ; minimum RC `AUTOMOBILE` : table `RC_MIN_AUTO` `FIRST` sur `puissanceFiscale` (`< 7` → 40 000, `< 12` → 60 000, `-` → 90 000), `DEUX_TROIS_ROUES` : `RC_MIN_2R` `FIRST` sur `cylindree` (`< 125` → 15 000, `-` → 25 000). Pack de test GN 2999.1 (`effectiveFrom` 2999-01-01) : même contenu, `TAXE_CONTRATS` à 0.20.

- [ ] **Step 1: Write the failing tests** — `JurisdictionPackReaderTest` : le pack de développement se lit (deux taxes, `policyFees("HABITATION")` présent, `fee(100000)` = 3 000, `fee(100001)` = 5 000, `fee(600000)` = 10 000, `id()` = `"GN 2026.1"`) ; le pack de production se lit avec des listes vides ; chaque faute lève une exception qui nomme la source et le pointeur : `rate` `"1.5"` (`/taxes/0/rate`), taxe sur une catégorie inconnue (`/taxes/0/categories/0`), tranches 500 000 puis 100 000 (`/policyFees/0/bands/1/upTo`), dernière tranche bornée (`/policyFees/0/bands/2`), `hitPolicy` `SUM`, ligne à deux cellules pour une entrée, champ inconnu, montant `"12.5"` en GNF. `JurisdictionPacksTest` : `inForce("GN", 2026-12-19)` = 2000.1 avec les packs de test, `inForce("GN", 2999-06-01)` = 2999.1, `inForce("GN", 1999-12-31)` et `inForce("SN", …)` vides ; deux packs GN de même version ou de même `effectiveFrom` refusés ; un fichier `GN/2026.2.json` qui déclare la version 2026.1 refusé ; les fichiers de `jurisdiction-packs/` (production) se chargent tous.
- [ ] **Step 2: Run to verify failure** — Run: `cd backend && ./mvnw -B -q -pl core-platform test -Dtest='JurisdictionPack*Test'` — Expected: FAIL (compilation : types absents).
- [ ] **Step 3: Implement** le modèle, la lecture (Jackson 3, mêmes conventions de pointeurs que `DefinitionReader`) et le chargement (`ResourcePatternResolver`, chemin relatif `<JURIDICTION>/<version>.json` contrôlé) ; la propriété dans `application.yml`, `application-dev.yml` et `IntegrationTest` ; la ressource Maven ; `jurisdiction-packs/README.md` (format, immuabilité, valeurs ⚠️ à collecter).
- [ ] **Step 4: Run to verify pass** — même commande — Expected: PASS ; puis `./mvnw -B -q verify` — BUILD SUCCESS (dont `ModularityTest`).
- [ ] **Step 5: Commit** — `feat(referential): packs juridictionnels datés, pack Guinée v0`

### Task 2: API du pack juridictionnel

**Files:**
- Modify: `contracts/openapi/platform.yaml` (tag `jurisdiction-packs`, chemin, schémas `JurisdictionPack`, `RateTable`)
- Create: `backend/core-platform/src/main/java/com/skyrocket/core/referential/JurisdictionPackController.java`
- Modify: `frontend/packages/api-client/src/{generated/platform.ts,types.ts,client.ts,index.ts,testing.ts}`
- Test: `backend/.../referential/JurisdictionPackApiTest.java`, `frontend/packages/api-client/src/client.test.ts`

**Interfaces:**
- Consumes : `JurisdictionPacks.inForce` (tâche 1).
- Produces : `GET /api/v1/jurisdiction-packs/{jurisdiction}` (`operationId: getJurisdictionPack`, paramètre `date` facultatif `YYYY-MM-DD`, défaut le jour UTC, `x-agent-risk: read`), tout utilisateur authentifié ; 200 : le pack dans la forme du fichier (montants et taux en chaînes décimales) plus `_links.self` ; 400 `VALIDATION_FAILED` au pointeur `/date` si la date est mal formée ; 404 `NOT_FOUND` « Aucun pack juridictionnel GN en vigueur au 1999-12-31. » / « No GN jurisdiction pack in force on 1999-12-31. ».
- Produces (client) : type `JurisdictionPack` ; `getJurisdictionPack(jurisdiction: string, date?: string) -> Promise<JurisdictionPack>`.

- [ ] **Step 1: Write the failing tests** — `JurisdictionPackApiTest` : `GET /api/v1/jurisdiction-packs/GN` (jeton `dt`) → 200, `version` `2000.1`, `taxes[1].rate` `"0.025"`, `policyFees[0].bands[0].upTo` `"100000"`, `motorLiabilityMinimums[0].table.code` `RC_MIN_AUTO` ; `?date=2999-06-01` → `2999.1` ; `?date=1999-12-31` → 404 avec le message, en anglais avec `Accept-Language: en` ; `?date=31/12/2026` → 400 `/date` ; sans jeton → 401 ; la réponse est conforme au contrat (`ContractConformanceTest` couvre l'opération). `client.test.ts` : `getJurisdictionPack('GN', '2999-06-01')` appelle `/api/v1/jurisdiction-packs/GN?date=2999-06-01`.
- [ ] **Step 2: Run to verify failure** — Run: `cd backend && ./mvnw -B -q -pl core-platform test -Dtest='JurisdictionPackApiTest,ContractConformanceTest'` — Expected: FAIL (404 : route absente).
- [ ] **Step 3: Implement** le contrat (Spectral vert), le contrôleur, puis `cd frontend/packages/api-client && pnpm generate` et le client.
- [ ] **Step 4: Run to verify pass** — mêmes tests, puis `cd backend && ./mvnw -B -q verify` et `cd frontend && pnpm nx run-many -t test typecheck -p @skyrocket/api-client` — Expected: PASS.
- [ ] **Step 5: Commit** — `feat(referential): lecture du pack juridictionnel en vigueur par API`

### Task 3: Définition et compilation — plancher du pack, prime TTC attendue

**Files:**
- Create: `backend/.../product/studio/pricing/PricingContext.java`
- Modify: `.../product/studio/definition/{PricingStep,PricingTest,DefinitionReader}.java`, `.../product/studio/pricing/{PricingCompiler,CompiledStep}.java`
- Modify: `contracts/openapi/product-studio.yaml` (`PricingStep.source`, `PricingTest.expected.invoiceTotal`)
- Test: `.../definition/DefinitionReaderTest.java`, `.../pricing/PricingCompilerTest.java`

**Interfaces:**
- Consumes : `JurisdictionPack`, `MotorLiabilityMinimum`, `RateTable` (tâche 1).
- Produces : `PricingStep` gagne un dernier composant `String source` (seule valeur `JURISDICTION_PACK`, sinon 400 `UNKNOWN_VALUE` au `PUT`) ; `PricingTest` gagne un dernier composant `BigDecimal expectedInvoiceTotal` (JSON `expected.invoiceTotal`, facultatif, chaîne décimale) ; les appels existants des constructeurs passent `null`.
- Produces : `public record PricingContext(CurrencyCode currency, String lineOfBusiness, String jurisdiction, LocalDate date, JurisdictionPack pack)` (`pack` nullable) ; `PricingCompiler.compile(ProductDefinition definition, PricingContext context) -> CompiledPricing` ; `CompiledStep.PackFloor(int index, String pointer, CompiledTable table)`.
- Constats (au pointeur de l'étape, sauf mention) : `FLOOR` avec `minimum` et `source`, ou sans aucun des deux : « Un plancher a soit un minimum, soit la source JURISDICTION_PACK. » ; `source` sans pack en vigueur (`…/source`) : « Aucun pack juridictionnel GN en vigueur au 2026-12-19 : le tarif minimum RC ne peut pas être appliqué. » ; pack sans table pour la branche : « Le pack GN 2026.1 ne fixe pas de tarif minimum RC pour la branche HABITATION. » ; entrée de la table du pack absente du produit : « La table RC_MIN_AUTO du pack lit la variable puissanceFiscale : déclarez-la dans le modèle tarifaire. » ; cellule incompatible : message de `CellCondition` préfixé de « Table RC_MIN_AUTO du pack, ligne 2 : ». Chaque message existe en anglais.

- [ ] **Step 1: Write the failing tests** — `DefinitionReaderTest` : `{"type": "FLOOR", "source": "JURISDICTION_PACK"}` se lit et se réécrit à l'identique ; `"source": "PACK"` → `/pricing/coverages/0/steps/0/source` `UNKNOWN_VALUE` ; `expected.invoiceTotal` `"157000"` se lit et se réécrit, `"157 000"` → `INVALID_FORMAT`. `PricingCompilerTest` (pack de test construit par `JurisdictionPackReader`) : un `FLOOR` du pack sur la RC d'un produit `AUTOMOBILE` qui déclare `puissanceFiscale` compile sans constat et produit un `CompiledStep.PackFloor` ; chacun des constats ci-dessus, avec son pointeur, en français et en anglais ; la variable `puissanceFiscale` déclarée en `TEXT` donne le constat de cellule.
- [ ] **Step 2: Run to verify failure** — Run: `cd backend && ./mvnw -B -q -pl core-platform test -Dtest='DefinitionReaderTest,PricingCompilerTest'` — Expected: FAIL.
- [ ] **Step 3: Implement** — la table du pack est convertie en `DecisionTable` (libellé `LocalizedText`, `HitPolicy.valueOf`) et compilée par le même code que les tables du produit, contre les types des variables du produit ; le contrat suit.
- [ ] **Step 4: Run to verify pass** — même commande, puis `./mvnw -B -q verify` — Expected: PASS (les appelants de `compile` passent provisoirement un contexte sans pack ; la tâche 4 les raccorde).
- [ ] **Step 5: Commit** — `feat(product): plancher du pack et prime TTC attendue dans le modèle tarifaire`

### Task 4: Moteur — quittance, plancher du pack, jeux de tests TTC, cache

**Files:**
- Create: `backend/.../product/studio/pricing/{Invoice,TaxLine}.java`
- Modify: `.../pricing/{PricingEngine,PricingResult,TraceStep,PricingTests,TestOutcome,PricingCache}.java`
- Test: `.../pricing/{PricingEngineTest,PricingTestsTest,PricingCacheTest}.java`

**Interfaces:**
- Consumes : `PricingContext`, `CompiledStep.PackFloor`, `PricingTest.expectedInvoiceTotal` (tâche 3).
- Produces : `PricingEngine.price(CompiledPricing compiled, ProductDefinition definition, PricingContext context, PricingRequest request) -> PricingResult` ; `PricingResult(CurrencyCode currency, String plan, List<CoveragePremium> coverages, BigDecimal total, JurisdictionPack pack, Invoice invoice)` (`total` reste la prime nette ; `pack` et `invoice` nullables) ; `record Invoice(BigDecimal netPremium, BigDecimal policyFee, List<TaxLine> taxes, BigDecimal rounding, BigDecimal total)` (`policyFee` null sans barème pour la branche) ; `record TaxLine(String code, Map<String,String> label, BigDecimal rate, BigDecimal base, BigDecimal amount)` ; `TraceStep` gagne un dernier composant `String source` (`JURISDICTION_PACK` pour le plancher du pack, `table` = code de la table du pack) ; `TestOutcome` gagne `BigDecimal actualInvoiceTotal` (après `actualTotal`, nullable) ; `PricingTests.run(CompiledPricing, ProductDefinition, PricingContext) -> TestReport` ; `PricingCache.evaluate(String fingerprint, PricingContext context, ProductDefinition definition)`, clé = empreinte, devise, branche, juridiction, version du pack (et date quand aucun pack n'est en vigueur).
- Comparaison TTC : si `expectedInvoiceTotal` est donné, écart ≤ tolérance ; sans quittance : constat « Prime TTC attendue, mais aucun pack juridictionnel GN n'est en vigueur au … » au pointeur `/pricing/tests/i/expected/invoiceTotal`.

- [ ] **Step 1: Write the failing tests** — `PricingEngineTest` avec le pack de test : formule TIERS de la fixture à 7 CV → RC 120 000, DR 15 000, prime nette 135 000, coût de police 5 000, `TAXE_CONTRATS` assiette 140 000 montant 14 000, `CONTRIBUTION_FGA` assiette 120 000 montant 3 000, arrondi 0, TTC 157 000 ; une RC nette de 150 000 seule → TTC 174 300 avec arrondi +50 ; une RC nette de 149 991 seule → `TAXE_CONTRATS` 15 499, `CONTRIBUTION_FGA` 3 750, sous-total 174 240, arrondi −40, TTC 174 200 (l'assiette des taxes n'inclut pas l'arrondi) ; un pack sans `invoiceRounding` → arrondi 0 ; produit en `USD` avec pack `GNF` → `invoice` null ; aucun pack → `pack` et `invoice` null, primes nettes inchangées ; garantie de catégorie `TSCA_RC` (inconnue) → non taxée ; plancher du pack contraignant (RC 30 000 à 10 CV → 60 000, trace `FLOOR` `source` `JURISDICTION_PACK`, `table` `RC_MIN_AUTO`, `rows` `[1]`) ; table `UNIQUE` du pack sans ligne ni défaut → `PricingFailure` au pointeur de l'étape, message qui nomme la table du pack. `PricingTestsTest` : `expectedInvoiceTotal` 157 000 passe, 157 100 échoue avec l'obtenu, et le constat sans pack ; les lignes de la table du pack ne figurent pas dans `uncovered`. `PricingCacheTest` : deux packs différents donnent deux évaluations, le même pack une seule.
- [ ] **Step 2: Run to verify failure** — Run: `cd backend && ./mvnw -B -q -pl core-platform test -Dtest='PricingEngineTest,PricingTestsTest,PricingCacheTest'` — Expected: FAIL.
- [ ] **Step 3: Implement** la quittance selon les contraintes globales (`BigDecimal`, `RoundingRule` du noyau) et le plancher du pack ; les appelants (`ProductStudioService`) passent un `PricingContext` sans pack en attendant la tâche 5.
- [ ] **Step 4: Run to verify pass** — même commande, puis `./mvnw -B -q verify` — Expected: PASS.
- [ ] **Step 5: Commit** — `feat(product): quittance — coût de police, taxes, arrondi — et tarif minimum RC du pack`

### Task 5: Contrôles n°4 et n°5, date de référence, données de développement

**Files:**
- Modify: `backend/.../product/studio/checks/ProductChecks.java`, `.../product/studio/ProductStudioService.java`
- Modify: `backend/core-platform/src/test/resources/product/studio/{auto-particulier-gn.json,auto-particulier-pricing.json}`
- Create: `backend/core-platform/src/main/resources/db/dev-seed/V2026_12_22_1000__planchers_dev.sql`
- Modify: `contracts/openapi/product-studio.yaml` (description de l'ordre des contrôles)
- Test: `.../checks/ProductChecksTest.java`, `.../studio/{ProductStudioApiTest,ProductCircuitApiTest}.java`

**Interfaces:**
- Consumes : `JurisdictionPacks` (tâche 1), `PricingContext`, `PricingCache.evaluate` (tâches 3 et 4).
- Produces : `ProductChecks.run(ProductHeader header, ProductDefinition definition, JurisdictionPack pack, LocalDate date, List<Finding> pricing, List<Finding> tests)` ; ordre : `STRUCTURE`, `COVERAGE_ATTRIBUTES`, `MOTOR_LIABILITY`, `AMOUNTS`, `TRANSLATIONS`, `REGULATORY_FLOOR`, `TAXES_AND_FEES`, `PRICING`, `TESTS`.
- `REGULATORY_FLOOR` (§4.5 n°4, branches `MOTOR_LINES` seulement, sinon `PASSED`) : sans pack, constat `/pricing` « Aucun pack juridictionnel GN en vigueur au … : le tarif minimum RC ne peut pas être vérifié. » ; pack sans table pour la branche, constat `/pricing` « Le pack GN 2026.1 ne fixe pas encore de tarif minimum RC pour la branche AUTOMOBILE (à saisir par la Direction Technique). » ; pour chaque garantie `LIABILITY` obligatoire par la loi, sans composant tarifaire : `/pricing/coverages` ; dont la dernière étape n'est pas `FLOOR` + `JURISDICTION_PACK` : `/pricing/coverages/i/steps` « La garantie RC doit se terminer par le tarif minimum RC du pack (étape FLOOR, source JURISDICTION_PACK), appliqué après les autres étapes. ».
- `TAXES_AND_FEES` (§4.5 n°5) : sans pack, même message que ci-dessus (« … : les taxes et frais ne peuvent pas être résolus. ») ; devise du pack différente : pointeur vide ; catégorie fiscale non vide inconnue du pack : `/coverages/i/taxCategory` « Catégorie fiscale TSCA_RC inconnue du pack GN 2026.1 ; catégories du pack : AUTO_DOMMAGES, AUTO_RC, MRH. » ; pas de barème de coût de police pour la branche : pointeur vide.
- Service : date de référence = `commercialStart` de la version, sinon `LocalDate.now(clock)` ; pack = `packs.inForce(jurisdiction, date)` ; contexte passé au cache, aux contrôles et aux résultats de tests.
- Fixtures de test : la RC se termine par `{"type": "FLOOR", "source": "JURISDICTION_PACK"}` (après le plancher fixe de 50 000) ; le test `TIERS_CONAKRY` attend `invoiceTotal` `157000`. Données de dev : la RC des versions Auto et Deux et trois-roues du seed se termine par le plancher du pack (`jsonb`, même procédé que `V2026_12_21_1000__tarifs_dev.sql`).

- [ ] **Step 1: Write the failing tests** — `ProductChecksTest` : chacun des constats ci-dessus avec son pointeur, en français et en anglais ; un produit `HABITATION` sans table de minimum passe `REGULATORY_FLOOR` ; le pack de production (listes vides) fait échouer `REGULATORY_FLOOR` et `TAXES_AND_FEES` d'un produit auto. `ProductStudioApiTest` : la fixture complète a ses neuf contrôles au vert ; une fixture dont la RC n'a pas le plancher du pack a `REGULATORY_FLOOR` en échec et ne se soumet pas (422 `CHECKS_FAILED`). `ProductCircuitApiTest` reste vert jusqu'à la publication.
- [ ] **Step 2: Run to verify failure** — Run: `cd backend && ./mvnw -B -q -pl core-platform test -Dtest='ProductChecksTest,ProductStudioApiTest,ProductCircuitApiTest'` — Expected: FAIL.
- [ ] **Step 3: Implement** les deux contrôles, le raccordement du service, les fixtures et la migration de dev.
- [ ] **Step 4: Run to verify pass** — même commande, puis `./mvnw -B -q verify` — Expected: PASS.
- [ ] **Step 5: Commit** — `feat(product): contrôles du tarif minimum RC et des taxes et frais du pack`

### Task 6: API — simulation datée, quittance et pack dans les réponses

**Files:**
- Modify: `contracts/openapi/product-studio.yaml` (`SimulationRequest.date` ; `SimulationResult.pack`, `.invoice` ; `Step.source` ; `PremiumAmounts.invoiceTotal` ; `TestResults.pack`)
- Modify: `backend/.../product/studio/{SimulationRequest,SimulationResult,TestResults,ProductStudioService}.java`, `.../pricing/PricingRequest.java`
- Modify: `frontend/packages/api-client/src/{generated/product-studio.ts,types.ts,testing.ts}`
- Test: `.../studio/ProductPricingApiTest.java`

**Interfaces:**
- Consumes : tâches 4 et 5.
- Produces : `PricingRequest` gagne `LocalDate date` (nullable) ; corps de simulation `date` facultatif `YYYY-MM-DD` (400 `/date` `INVALID_FORMAT` sinon) ; la simulation tarifie avec le pack en vigueur à `date`, sinon à la date de référence. `SimulationResult` : `pack {jurisdiction, version, effectiveFrom}` et `invoice {netPremium, policyFee?, taxes[{code, label, rate, base, amount}], rounding, total}` (montants `Money`, taux en chaîne décimale sans zéros inutiles), tous deux absents sans pack ; `trace[].source` ; `TestResults` : `pack` (même forme, absent sans pack), `expected.invoiceTotal` et `actual.invoiceTotal` quand ils existent.

- [ ] **Step 1: Write the failing tests** — `ProductPricingApiTest` : simulation TIERS à 7 CV → `invoice.total.amount` `"157000"`, `invoice.taxes[0].rate` `"0.1"`, `pack.version` `"2000.1"` ; avec `date` `2999-06-01` → `pack.version` `"2999.1"` et `TAXE_CONTRATS` 28 000 ; avec `date` `1999-12-31` → 422 `PRICING_FAILED` au pointeur `…/steps/4/source` (plancher du pack sans pack) ; un produit sans plancher du pack et `date` `1999-12-31` → 200 sans `invoice` ni `pack` ; `date` `"2026-13-01"` → 400 `/date` ; libellé de taxe `label.en` présent ; les résultats de tests montrent `expected.invoiceTotal` `"157000"` et `actual.invoiceTotal` ; réponses conformes au contrat.
- [ ] **Step 2: Run to verify failure** — Run: `cd backend && ./mvnw -B -q -pl core-platform test -Dtest='ProductPricingApiTest,ContractConformanceTest'` — Expected: FAIL.
- [ ] **Step 3: Implement**, puis `pnpm generate` du client et ses types.
- [ ] **Step 4: Run to verify pass** — même commande, `./mvnw -B -q verify`, `cd frontend && pnpm nx run-many -t test typecheck -p @skyrocket/api-client` — Expected: PASS.
- [ ] **Step 5: Commit** — `feat(product): simulation datée avec quittance et pack juridictionnel`

### Task 7: Frontend — quittance, résultats TTC, plancher du pack, panneau du pack

**Files:**
- Create: `frontend/apps/mfe-product-studio/src/studio/{InvoiceTable.tsx,JurisdictionPackPanel.tsx}`
- Modify: `.../studio/{SimulatorPanel,TestResultsPanel,PricingView,VersionPage}.tsx`, `.../studio/labels.ts`, `.../src/{i18n.ts,studio.css}`, `.../studio/test-utils.tsx`
- Test: `.../studio/pricing-view.test.tsx`, `.../studio/labels.test.ts`

**Interfaces:**
- Consumes : `getJurisdictionPack` (tâche 2), `SimulationResult.invoice`, `.pack`, `TestResults.pack` (tâche 6).
- Produces : `labels.ts` gagne `formatRate(rate: string, locale: string) -> string` (`"0.1"` → « 10 % », `"0.025"` → « 2,5 % » ; en anglais « 10% », « 2.5% »). Simulateur : champ « Date d'effet » (`type=date`, facultatif, envoyé en `date`) ; tableau « Quittance » (`<table>` nommé) : « Prime nette », « Coût de police », une ligne par taxe « libellé (taux) » avec l'assiette, « Arrondi », « Total TTC », montants en `MoneyText` ; légende « Pack GN 2026.1, en vigueur depuis le 1er janvier 2026 » ; sans quittance, message « Aucun pack juridictionnel en vigueur à cette date : la prime TTC n'est pas calculée. ». Trace : « Tarif minimum RC du pack (RC_MIN_AUTO) ». Tests : ligne « Prime TTC » quand l'attendu existe. Tarification : étape « Plancher : tarif minimum RC du pack juridictionnel » ; panneau « Pack juridictionnel » (requête `['studio','jurisdiction-pack',jurisdiction,locale]`) : version, date d'effet, remarque, devise et arrondi, catégories fiscales, taxes (taux, catégories, « coût de police inclus »), barèmes de coût de police par branche, tables de minimum RC (grille comme les tables du produit) ; 404 → « Aucun pack juridictionnel en vigueur pour GN. ». Contrôles : `REGULATORY_FLOOR` « Tarif minimum RC », `TAXES_AND_FEES` « Taxes et frais » (en anglais « Compulsory liability minimum », « Taxes and fees »).

- [ ] **Step 1: Write the failing tests** — `labels.test.ts` : `formatRate` en français et en anglais. `pricing-view.test.tsx` (MSW) : le simulateur affiche la quittance (« Coût de police » 5 000, « Contribution au fonds de garantie automobile (fictive) (2,5 %) », « Arrondi » 50, « Total TTC » 174 300) et la légende du pack ; il envoie `date` quand elle est saisie ; sans `invoice`, le message ; la trace nomme le tarif minimum du pack ; l'onglet Tests montre « Prime TTC » attendue et obtenue ; l'onglet Tarification montre l'étape du pack et le panneau du pack (taxe « 10 % », barème « jusqu'à 100 000 » → 3 000, grille `RC_MIN_AUTO`) ; 404 du pack → le message ; en anglais, « Taxes and fees » et « Total incl. taxes ».
- [ ] **Step 2: Run to verify failure** — Run: `cd frontend/apps/mfe-product-studio && pnpm exec vitest run src/studio/pricing-view.test.tsx src/studio/labels.test.ts` — Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run to verify pass** — Run: `cd frontend && pnpm verify && pnpm budget` (avec `CHROMIUM_EXECUTABLE`) — Expected: tout vert, budgets respectés.
- [ ] **Step 5: Commit** — `feat(product-studio): quittance, prime TTC et pack juridictionnel dans l'atelier`

### Task 8: Frontend — éditeur : origine du plancher, prime TTC attendue

**Files:**
- Modify: `frontend/apps/mfe-product-studio/src/studio/{pricing-state.ts,StepsEditor.tsx,TestsEditor.tsx}`, `.../src/i18n.ts`
- Test: `.../studio/{pricing-state.test.ts,pricing-editor.test.tsx}`

**Interfaces:**
- Consumes : `PricingStep.source`, `PricingTest.expected.invoiceTotal` (tâche 3).
- Produces : action `updateStep` avec `{source: 'JURISDICTION_PACK'}` retire `minimum`, avec `{minimum}` retire `source` ; `setExpected` accepte `'invoiceTotal'` (chaîne vide → clé retirée). Étape FLOOR : liste « Origine du minimum » (« Montant fixe », « Tarif minimum RC du pack ») ; le champ « Minimum » n'apparaît qu'avec le montant fixe. Jeu de test : champ « Prime TTC attendue (facultative) » ; erreurs placées par pointeur `…/steps/j/source` et `…/expected/invoiceTotal`.

- [ ] **Step 1: Write the failing tests** — `pricing-state.test.ts` : les bascules d'origine et `invoiceTotal` (dont la valeur vide). `pricing-editor.test.tsx` : choisir « Tarif minimum RC du pack » envoie `{"type": "FLOOR", "source": "JURISDICTION_PACK"}` sans `minimum` ; saisir la prime TTC envoie `expected.invoiceTotal` ; un 400 au pointeur `/pricing/tests/0/expected/invoiceTotal` s'affiche sous le champ.
- [ ] **Step 2: Run to verify failure** — Run: `cd frontend/apps/mfe-product-studio && pnpm exec vitest run src/studio/pricing-state.test.ts src/studio/pricing-editor.test.tsx` — Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run to verify pass** — Run: `cd frontend && pnpm verify` — Expected: tout vert.
- [ ] **Step 5: Commit** — `feat(product-studio): éditeur — plancher du pack et prime TTC attendue`

### Task 9: Bout en bout, ADR-0005 et documentation

**Files:**
- Modify: `frontend/scripts/e2e-product-circuit.mjs`
- Create: `docs/adr/0005-packs-juridictionnels-dates.md`
- Modify: `docs/adr/README.md`, `docs/PLAN-DIRECTEUR.md` (version 0.7, annexe F, annexe I, ligne de fin), `frontend/README.md`, `infra/docker-compose/README.md`

**Interfaces:**
- Consumes : tout l'incrément.
- Parcours : la RC du produit du parcours a la catégorie fiscale `AUTO_RC` (au lieu de `TSCA_RC`) et se termine par « Tarif minimum RC du pack » ; le premier jeu de test attend une prime TTC de 174 300 ; les neuf contrôles sont au vert ; l'onglet Tests affiche « 2 tests sur 2 réussis » ; le simulateur affiche 150 000 FG de prime nette et « Total TTC » 174 300 FG ; visas et publication inchangés. ADR-0005 : packs fichiers versionnés et immuables, sélection par date, valeurs réelles à collecter, emplacements par environnement, gouvernance en base reportée — avec ses conséquences.

- [ ] **Step 1: Run the existing journey against the new stack** — pile complète reconstruite avec le code de la tâche 8 (Maven `install`, Docker Compose, backend en profil `dev`, test de fumée, builds du shell et du microfrontend), parcours **non modifié** : `cd frontend && pnpm e2e:circuit` — Expected: FAIL à l'étape des contrôles (`REGULATORY_FLOOR` et `TAXES_AND_FEES` en échec : la RC n'a pas le plancher du pack et `TSCA_RC` est inconnue du pack) — preuve que les nouveaux contrôles bloquent.
- [ ] **Step 2: Adapt the journey** — saisies et attentes ci-dessus.
- [ ] **Step 3: Run to verify pass** — même commande — Expected: 12 étapes ✔.
- [ ] **Step 4: Write the docs** — ADR-0005, index des ADR, plan directeur, README ; puis `cd tools/docs-site && npm run build` — Expected: site construit.
- [ ] **Step 5: Commit** — `test(e2e): prime TTC et tarif minimum RC du pack dans le circuit ; docs: ADR-0005`
