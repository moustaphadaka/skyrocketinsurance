# Phase 1F — Ajustements, durée, fractionnement et échéancier : plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Compléter la chaîne de calcul du §4.3 avec les étapes `AJUSTEMENT` (remises et majorations bornées), `DUREE` (court terme par table ou prorata) et `FRACTIONNEMENT` (majoration et échéancier daté), de la définition jusqu'au simulateur de l'atelier.

**Architecture:** Deux nouveaux types d'étape par garantie, `ADJUSTMENT` (variable numérique bornée, en pourcentage) et `DURATION` (table de coefficients de court terme, ou prorata). Deux réglages au niveau du modèle : `term` (variable de durée en mois) et `instalments` (variable de fractionnement et ses options : période en mois et majoration). La majoration de fractionnement s'applique à chaque garantie, en dernière étape tracée `INSTALMENT`, avant la quittance ; la quittance est ensuite découpée en échéances datées à partir de la date de prise d'effet, arrondies comme le total du pack.

**Tech Stack:** Java 25, Spring Boot 4.2, CEL, Jackson 3 ; React 19, TanStack Query 5, MSW, Vitest, Playwright.

**Spec:** `docs/PLAN-DIRECTEUR.md` — §4.3 (types d'étape `AJUSTEMENT`, `DUREE`, `FRACTIONNEMENT`, ordre du schéma de calcul), §4.2 (durées proposées, fractionnements autorisés), §4.6 (court terme 1, 3, 6 mois ; mensuel fréquent pour les motos), §6.1 étape 5 (fractionnement choisi au devis), §6.4 (quittance et échéancier détaillés), décision n°21 (arrondi GNF).

## Global Constraints

- Maven, pas Gradle ; Java 25 ; Jackson 3.
- Contract-first : `contracts/openapi/product-studio.yaml` décrit chaque champ nouveau ; règles Spectral vertes ; client front régénéré.
- Ordre du §4.3 : remises et majorations **avant** les planchers ; durée **après** les planchers ; fractionnement après la durée, avant frais, taxes et arrondi.
- Une remise est bornée : la variable d'un `ADJUSTMENT` a un minimum et un maximum, le minimum ≥ −100.
- Messages en français et en anglais ; pointeurs JSON vers la définition ou la demande.
- Aucune valeur réglementaire présumée : les coefficients de court terme et les majorations de fractionnement sont des données du produit, pas du pack.
- Budget : 250 Ko gzip pour l'usine à produits.

## Review Focus

1. Durée qui n'est pas un multiple de la période choisie (paiement trimestriel d'un contrat d'un mois) : refusé à la demande, pointeur `/inputs/<variable de fractionnement>`.
2. Somme des échéances différente du TTC de la quittance d'un centime ou d'une centaine : jamais ; la première échéance porte les restes.
3. Remise hors bornes ou durée non entière : refusée à la demande, avant tout calcul.
4. Étape `ADJUSTMENT` placée après un plancher, ou `DURATION` avant : constat du contrôle PRICING, pas un calcul silencieux.
5. Table de court terme dont une ligne n'est jamais atteinte : signalée par le contrôle TESTS comme toute table.

---

### Task 1: Définition : nouveaux types d'étape, durée et fractionnement

**Files:**
- Modify: `backend/core-platform/src/main/java/com/skyrocket/core/product/studio/definition/StepType.java`, `PricingStep.java`, `PricingModel.java`, `DefinitionReader.java`
- Create: `.../definition/PricingTerm.java`, `.../definition/InstalmentPlan.java`
- Test: `backend/core-platform/src/test/java/com/skyrocket/core/product/studio/definition/DefinitionReaderTest.java`

**Interfaces:**
- Produces:
  - `enum StepType { TABLE, FORMULA, COEFFICIENTS, FLOOR, ADJUSTMENT, DURATION, INSTALMENT }` (`INSTALMENT` : trace seulement, refusé dans une définition).
  - `PricingStep(StepType type, String table, String into, String expression, List<Factor> factors, BigDecimal minimum, String source, String variable)`.
  - `record PricingTerm(String variable)` ; `record InstalmentPlan(String variable, List<Option> options)` avec `record Option(String value, int months, BigDecimal loading)`.
  - `PricingModel(variables, tables, coverages, tests, PricingTerm term, InstalmentPlan instalments)` (`term` et `instalments` null s'ils sont absents).
  - JSON : `pricing.term: {variable}` ; `pricing.instalments: {variable, options: [{value, months, loading}]}` ; étape `{type: ADJUSTMENT, variable}` ; `{type: DURATION, table?}`.

- [ ] **Step 1:** tests : `lit_et_ecrit_duree_et_fractionnement` (aller-retour JSON identique), `refuse_une_etape_INSTALMENT` (`/pricing/coverages/0/steps/0/type`, `INVALID_VALUE`), `refuse_une_periode_hors_liste` (`months` ∉ {1, 2, 3, 4, 6, 12} → `/pricing/instalments/options/0/months`, `INVALID_VALUE`), `refuse_une_majoration_hors_bornes` (`loading` < 0 ou > 100 → `OUT_OF_RANGE`), `refuse_un_fractionnement_sans_option` (`/pricing/instalments/options`, `REQUIRED`), au plus 6 options (`TOO_MANY`), champs inconnus refusés comme ailleurs.
- [ ] **Step 2:** run `./mvnw -B -q -pl core-platform test -Dtest=DefinitionReaderTest` : FAIL (compilation).
- [ ] **Step 3:** implémenter ; les appels existants de `PricingModel` et `PricingStep` passent `null` pour les nouveaux champs.
- [ ] **Step 4:** run the same : PASS ; puis toute la suite `core-platform` (`-Dtest='*Definition*,*Pricing*,*Studio*'`).
- [ ] **Step 5:** commit `feat(pricing): étapes d'ajustement et de durée, fractionnement dans la définition`.

### Task 2: Compilation et constats du contrôle PRICING

**Files:**
- Modify: `.../pricing/PricingCompiler.java`, `.../pricing/CompiledStep.java`, `.../pricing/CompiledPricing.java`
- Test: `.../pricing/PricingCompilerTest.java`

**Interfaces:**
- Consumes: Task 1.
- Produces: `CompiledStep.Adjustment(int index, String pointer, String variable)` ; `CompiledStep.Duration(int index, String pointer, CompiledTable table)` (table null : prorata) ; `CompiledPricing` gagne `String termVariable` et `InstalmentPlan instalments`.

- [ ] **Step 1:** tests, un constat chacun avec son pointeur : variable d'`ADJUSTMENT` absente, inconnue ou non numérique (`…/steps/j/variable`) ; sans minimum ou maximum, ou minimum < −100 (`…/steps/j/variable`) ; `ADJUSTMENT` après un `FLOOR` (`…/steps/j`) ; `DURATION` sans `pricing.term` (`…/steps/j`) ; `DURATION` avant un `FLOOR` (`…/steps/j`) ; deux `DURATION` dans une garantie ; table de `DURATION` inconnue ; `term.variable` inconnue, non numérique ou bornes hors de [1 ; 12] (`/pricing/term/variable`) ; `instalments.variable` inconnue ou non textuelle (`/pricing/instalments/variable`) ; option en double ou absente des valeurs de la variable (`/pricing/instalments/options/i/value`) ; `ADJUSTMENT` ou `DURATION` avant que `premium` soit calculée. Et `compile_un_modele_complet` sans constat.
- [ ] **Step 2:** run `-Dtest=PricingCompilerTest` : FAIL.
- [ ] **Step 3:** implémenter.
- [ ] **Step 4:** PASS, puis suite `core-platform`.
- [ ] **Step 5:** commit `feat(pricing): compilation des ajustements, de la durée et du fractionnement`.

### Task 3: Moteur : ajustement, durée, majoration, échéancier

**Files:**
- Modify: `.../pricing/PricingEngine.java`, `.../pricing/PricingResult.java`, `.../pricing/TraceStep.java`, `.../pricing/PricingTests.java`
- Create: `.../pricing/Instalment.java`
- Test: `.../pricing/PricingEngineTest.java`, `.../pricing/PricingTestsTest.java`

**Interfaces:**
- Consumes: Task 2.
- Produces:
  - `TraceStep` gagne `BigDecimal coefficient` (null pour TABLE, FORMULA, COEFFICIENTS, FLOOR) ; `source` vaut `PRORATA` pour une durée sans table.
  - `record Instalment(int number, LocalDate dueDate, BigDecimal netPremium, BigDecimal policyFee, BigDecimal taxes, BigDecimal rounding, BigDecimal amount)`.
  - `PricingResult` gagne `int termMonths` et `List<Instalment> schedule` (vide sans quittance).

Règles :
- `ADJUSTMENT` : prime × (1 + v / 100), v = valeur de la variable ; coefficient tracé, `factors = [variable]`.
- `DURATION` : m = valeur de `term.variable`, entier (sinon `VALIDATION_FAILED`, `/inputs/<variable>`, `INVALID_VALUE`) ; sans `term`, m = 12. Coefficient = résultat de la table, ou m / 12 (prorata, 6 décimales).
- Fractionnement : option de la valeur de `instalments.variable` (sinon `UNKNOWN_VALUE`) ; période p > m ou m non multiple de p → `VALIDATION_FAILED`, `/inputs/<variable>`, `INCOMPATIBLE`, message qui nomme la période et la durée. Sans `instalments` : une échéance. Avec : étape tracée `INSTALMENT`, coefficient 1 + majoration / 100, ajoutée à chaque garantie tarifée.
- Échéancier (n = m / p échéances), quittance de net N, coût de police F (0 si absent), taxes T, arrondi R, TTC : pour k ≥ 2, net = N / n et taxes = T / n à la précision de la devise (demi vers le haut), montant = net + taxes arrondi par la règle d'arrondi du pack (inchangé sans règle), arrondi = montant − net − taxes, coût de police 0 ; la première échéance porte F et tous les restes (N, T et TTC moins la somme des autres). Échéance k le jour de prise d'effet (`context.date()`) plus (k − 1) × p mois.
- `PricingTests` compte la couverture des lignes de toute étape tracée avec une table et sans `source` (TABLE et DURATION).

- [ ] **Step 1:** tests : `une_remise_de_10_pourcent_avant_le_plancher` (prime 100 000, remise −10, plancher 95 000 → 95 000), `le_court_terme_lit_sa_table` (3 mois → coefficient 0,35 de la table), `le_prorata_sans_table` (6 mois → 0,5), `une_duree_non_entiere_est_refusee`, `un_paiement_trimestriel_d_un_mois_est_refuse` (`INCOMPATIBLE`), `la_majoration_s_applique_a_chaque_garantie`, `l_echeancier_somme_exactement_la_quittance` (GNF, arrondi à la centaine, 4 échéances trimestrielles : somme des montants = TTC, chaque montant multiple de 100, dates +0, +3, +6, +9 mois, coût de police sur la première), `sans_fractionnement_une_seule_echeance`, `sans_pack_pas_d_echeancier`; `PricingTestsTest.les_lignes_de_la_table_de_court_terme_comptent_dans_la_couverture`.
- [ ] **Step 2:** run `-Dtest='PricingEngineTest,PricingTestsTest'` : FAIL.
- [ ] **Step 3:** implémenter.
- [ ] **Step 4:** PASS, puis `./mvnw -B -q verify` du module.
- [ ] **Step 5:** commit `feat(pricing): ajustements, court terme, fractionnement et échéancier`.

### Task 4: Contrat, API de simulation et client front

**Files:**
- Modify: `contracts/openapi/product-studio.yaml`, `.../studio/SimulationResult.java` (et sa conversion), `frontend/packages/api-client/src/generated/product-studio.ts` (généré), `frontend/packages/api-client/src/types.ts`, `index.ts`
- Test: `backend/core-platform/src/test/java/com/skyrocket/core/product/studio/ProductStudioSimulationApiTest.java` (ou le test d'API de simulation existant), `frontend/packages/api-client/src/client.test.ts`

**Interfaces:**
- Consumes: Task 3.
- Produces (JSON) : `PricingModel.term`, `PricingModel.instalments`, `PricingStep.variable`, types `ADJUSTMENT`, `DURATION` ; trace `coefficient`, types `ADJUSTMENT`, `DURATION`, `INSTALMENT`, `source: PRORATA` ; `SimulationResult.termMonths` et `schedule: [{number, dueDate, netPremium, policyFee, taxes, rounding, amount}]` (montants en `Money`, arrondi signé). Types front `InstalmentPlan`, `PricingTerm`, `ScheduleInstalment`.

- [ ] **Step 1:** test d'API : simulation d'une version avec fractionnement semestriel → `schedule` à 2 lignes, `termMonths` 12, conforme au contrat (validateur de réponse existant) ; demande incompatible → 400 `VALIDATION_FAILED` pointeur `/inputs/fractionnement`.
- [ ] **Step 2:** FAIL. **Step 3:** contrat puis code. **Step 4:** PASS ; Spectral vert ; `pnpm -s generate && pnpm -s check-generated` et tests du client.
- [ ] **Step 5:** commit `feat(api): échéancier et étapes de durée dans le contrat de l'atelier`.

### Task 5: Atelier : lecture et simulateur

**Files:**
- Modify: `frontend/apps/mfe-product-studio/src/studio/PricingView.tsx`, `SimulatorPanel.tsx`, `InvoiceTable.tsx` (ou nouveau `ScheduleTable.tsx`), `labels.ts`, `i18n.ts`
- Test: `pricing-view.test.tsx`, `version-page.test.tsx` (simulateur)

- [ ] **Step 1:** tests : l'onglet Tarification affiche « Durée : variable dureeMois (mois) » et le tableau des options de fractionnement (valeur, période, majoration) ; les étapes Ajustement et Durée apparaissent avec leur variable ou leur table ; le simulateur affiche la trace (coefficient) et un tableau « Échéancier » (n°, échéance, prime nette, coût de police, taxes, arrondi, montant) dont le total égale le TTC.
- [ ] **Step 2:** FAIL. **Step 3:** implémenter. **Step 4:** PASS, `pnpm verify`.
- [ ] **Step 5:** commit `feat(studio): durée, fractionnement et échéancier à l'écran`.

### Task 6: Atelier : éditeur

**Files:**
- Modify: `StepsEditor.tsx`, `PricingEditor.tsx`, `pricing-state.ts`
- Create: `TermEditor.tsx` (durée et fractionnement)
- Test: `pricing-state.test.ts`, `pricing-editor.test.tsx`

- [ ] **Step 1:** tests : ajouter une étape Ajustement (choix de la variable) et Durée (table ou prorata) ; choisir la variable de durée ; ajouter deux options de fractionnement ; l'enregistrement envoie `term`, `instalments` et les étapes attendues ; supprimer le fractionnement envoie un modèle sans `instalments`.
- [ ] **Step 2:** FAIL. **Step 3:** implémenter. **Step 4:** PASS ; `pnpm verify` et budget.
- [ ] **Step 5:** commit `feat(studio): éditeur de la durée et du fractionnement`.

### Task 7: Parcours, ADR-0027 et documentation

**Files:**
- Modify: `frontend/scripts/e2e-product-circuit.mjs`, `docs/PLAN-DIRECTEUR.md` (0.10), `docs/ETAT-AVANCEMENT.md`, `docs/adr/README.md`, `frontend/README.md`
- Create: `docs/adr/0027-duree-fractionnement-echeancier.md`

- [ ] **Step 1:** parcours : dt ajoute une variable de fractionnement (`ANNUEL`, `SEMESTRIEL`), l'option semestrielle à 5 %, et le simulateur montre un échéancier de 2 lignes dont la somme est le TTC.
- [ ] **Step 2:** parcours sur la pile complète : chaque étape ✔.
- [ ] **Step 3:** docs. **Step 4:** `cd tools/docs-site && npm run build`.
- [ ] **Step 5:** commit `test(e2e): fractionnement dans le circuit ; docs: ADR-0027`.

## Closing checks

- `cd backend && ./mvnw -B -q verify` : BUILD SUCCESS.
- `cd tools/spectral && npm run -s lint && npm test` : vert.
- `cd frontend && pnpm verify && CHROMIUM_EXECUTABLE=/opt/pw-browsers/chromium pnpm budget` : vert.
- `cd frontend/packages/api-client && pnpm -s check-generated` : aucun écart.
