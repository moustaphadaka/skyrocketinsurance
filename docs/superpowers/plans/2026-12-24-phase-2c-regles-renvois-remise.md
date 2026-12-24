# Phase 2C — Règles de souscription, renvois et remise bornée : plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** La version de produit porte des règles de souscription (exclusion, renvoi à un niveau de délégation, avertissement) évaluées à chaque tarification ; un devis qui déclenche un renvoi attend l'arbitrage d'un souscripteur habilité, une exclusion le refuse, et une remise commerciale n'est accordée que dans la délégation de l'intermédiaire.

**Architecture:** Les règles sont une partie du modèle tarifaire (`pricing.rules`, §4.3 « moteur de tarification et de règles ») : compilées en CEL avec les variables, vérifiées par le contrôle `PRICING`, évaluées par le moteur qui rend les règles déclenchées. Le port `ProductOffers` transmet ces règles et désigne les variables de remise (celles d'une étape `ADJUSTMENT`, ADR-0027). Le module `quote` en tire les états `REFERRED` et `DECLINED` du §5.2, ouvre une tâche de renvoi par le port `Tasks`, et appelle « puis-je ? » (`PermissionService`) pour l'arbitrage (`ARBITRATE_REFERRAL`, valeur = niveau) et la remise (`GRANT_DISCOUNT`, valeur = pourcentage).

**Tech Stack:** Java 25, Spring Boot 4.2, Spring Modulith, CEL-Java, JdbcClient, Flyway, PostgreSQL 18 ; React 19, TanStack Query 5, MSW, vitest ; Playwright.

**Spec:** `docs/PLAN-DIRECTEUR.md` §4.2 « Règles de souscription », §4.3, §5.1 étapes 5 et 6, §5.2 (états `REFERRED`, `DECLINED`), §3.4–3.5 (délégations : remise, niveau de renvoi) ; ADR-0027 (ajustement), ADR-0028 (délégations), ADR-0016 (tâches), ADR-0031 (devis).

## Global Constraints

- Build Maven (`./mvnw`), jamais Gradle. Migration Flyway du module `quote` dans son dossier, déjà déclaré.
- POST sous `/api/v1/` : `Idempotency-Key` ; action sur un devis existant : `If-Match` (428 sans, 412 périmé).
- Effets de règle au P0 : `EXCLUSION`, `REFERRAL`, `WARNING`. Les effets `AJUSTEMENT` et `PIECE` du §4.2 sont reportés (ils demandent franchises imposées et pièces).
- Niveau de renvoi : entier de 1 à 3 (`DelegationService.MAX_REFERRAL_LEVEL`), obligatoire pour `REFERRAL`, interdit pour les autres effets.
- Code de règle : `^[A-Z][A-Z0-9_]{1,39}$`, unique dans la version (lisible par les agents IA). Message en français obligatoire, anglais facultatif.
- Messages d'erreur en français et en anglais ; montants et pourcentages en chaînes décimales.
- Les règles font partie de la définition : l'empreinte d'une version publiée les fige.

## Review Focus

1. Un devis renvoyé (`REFERRED`) ne s'émet pas : l'émission rend 409 `INVALID_STATE_TRANSITION` tant que le renvoi n'est pas accordé.
2. Un arbitre dont le niveau de renvoi est inférieur au niveau demandé reçoit 403 `DELEGATION_EXCEEDED` avec la raison de « puis-je ? » ; rien ne change.
3. Modifier ou abandonner un devis renvoyé ferme sa tâche de renvoi ; la nouvelle tarification en ouvre une nouvelle s'il le faut, jamais deux à la fois.
4. Une remise au-delà de la délégation est refusée à la tarification avec une erreur sous la variable (`/inputs/<variable>`, `DISCOUNT_ABOVE_DELEGATION`) ; une remise dans la délégation passe ; une majoration (valeur positive) n'est pas une remise.
5. Une règle dont une variable n'est pas saisie : la tarification rend la même erreur de saisie qu'une étape qui lit cette variable, sans déclencher ni ignorer la règle en silence.

---

### Task 1: Règles dans le modèle tarifaire

**Files:**
- Create : `product/studio/definition/PricingRule.java`, `product/studio/definition/RuleEffect.java`, `product/studio/pricing/RuleOutcome.java`
- Modify : `product/studio/definition/PricingModel.java` (`List<PricingRule> rules`), `DefinitionReader.java` (lecture et écriture de `pricing.rules`), `pricing/PricingCompiler.java` (compilation, constats), `pricing/CompiledPricing.java`, `pricing/PricingEngine.java`, `pricing/PricingResult.java` (`List<RuleOutcome> rules`)
- Test : `DefinitionReaderTest`, `PricingCompilerTest`, `PricingEngineTest`

**Interfaces:**
- `record PricingRule(String code, RuleEffect effect, String condition, LocalizedText message, Integer level)` ; `enum RuleEffect { EXCLUSION, REFERRAL, WARNING }`.
- JSON : `"rules": [{"code": "VALEUR_ELEVEE", "effect": "REFERRAL", "condition": "valeurVenale > 150000000.0", "message": {"fr": "…", "en": "…"}, "level": 2}]` ; absent ⇒ liste vide.
- CEL : les variables tarifaires avec leur type, plus `plan` (`string`, code de la formule). Résultat booléen.
- Constats `PRICING` (gravité erreur) : `RULE_CODE_INVALID` (`/pricing/rules/i/code`), `RULE_CODE_DUPLICATE`, `RULE_CONDITION_INVALID` (`/pricing/rules/i/condition`, message du compilateur CEL), `RULE_CONDITION_NOT_BOOLEAN`, `RULE_MESSAGE_MISSING` (`/pricing/rules/i/message`), `RULE_LEVEL_INVALID` (`/pricing/rules/i/level`).
- `record RuleOutcome(String code, RuleEffect effect, LocalizedText message, Integer level)` ; `PricingResult.rules()` : règles déclenchées, dans l'ordre de la définition.
- Une variable lue par une condition et absente de la saisie : même échec que pour une étape (`PricingFailure` sur `/inputs/<variable>`, `REQUIRED`). Les variables lues viennent de la carte de références de l'AST vérifié.

- [ ] **Step 1:** tests : `les_regles_se_lisent_et_s_ecrivent` (DefinitionReaderTest) ; `une_regle_mal_ecrite_est_signalee_sous_son_pointeur` (code invalide, code en double, condition non compilable, non booléenne, message manquant, niveau absent pour un renvoi et présent pour un avertissement) ; `les_regles_declenchees_sont_rendues_dans_l_ordre` (exclusion et avertissement déclenchés, renvoi non déclenché) ; `une_regle_lit_la_formule` (`plan == 'TIERS_PLUS'`) ; `une_regle_sans_sa_variable_rend_une_erreur_de_saisie`.
- [ ] **Step 2:** échec attendu (symboles absents).
- [ ] **Step 3:** implémentation.
- [ ] **Step 4:** `./mvnw -B -q -pl core-platform test -Dtest='DefinitionReaderTest,PricingCompilerTest,PricingEngineTest,ProductChecksTest'` : succès.
- [ ] **Step 5:** commit `feat(tarif): règles de souscription compilées et évaluées`.

### Task 2: Vente, simulation et contrats produit

**Files:**
- Modify : `product/SalePrice.java` (`List<SaleRule> rules`), `product/Offer.java` (variable : `boolean adjustment`), `product/studio/StudioProductOffers.java`, `product/studio/SimulationResult.java` (`rules`), `product/OfferView.java`, contrôleurs concernés, `contracts/openapi/catalog.yaml` (`OfferVariable.adjustment`), `contracts/openapi/product-studio.yaml` (`PricingRule` dans le modèle, `rules` dans `SimulationResult`), `frontend/packages/api-client` (générés, `types.ts`, `testing.ts`)
- Test : `ProductOffersTest`, `ProductOfferApiTest`, simulation (`PricingApiTest` ou équivalent), `ContractConformanceTest`, api-client

**Interfaces:**
- `record SaleRule(String code, String effect, LocalizedText message, Integer level)` (racine du module `product`, sans dépendre de l'atelier).
- `Offer.Variable` gagne `adjustment` : vrai si une étape `ADJUSTMENT` d'une garantie lit cette variable.
- `SimulationResult.rules` : `[{code, effect, message (langue de la réponse), level?}]`.

- [ ] **Step 1:** tests : `la_vente_rend_les_regles_declenchees`, `l_offre_designe_les_variables_de_remise`, `la_simulation_montre_les_regles_declenchees` ; test api-client des types.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** implémentation ; `pnpm -s generate` dans `frontend/packages/api-client`.
- [ ] **Step 4:** tests ciblés, Spectral, `check-generated`, typecheck et vitest de l'api-client : succès.
- [ ] **Step 5:** commit `feat(produit): règles et variables de remise dans la vente et la simulation`.

### Task 3: Renvois, exclusions et remise bornée dans le service des devis

**Files:**
- Create : `backend/core-platform/src/main/resources/db/migration/quote/V2026_12_24_1300__regles_renvois.sql`
- Modify : `quote/Quote.java`, `QuoteStatus.java` (`REFERRED`, `DECLINED`), `QuoteRepository.java`, `QuoteService.java`, `task/TaskKind.java` (`QUOTE_REFERRAL`, 24 h, « accorder ou refuser le renvoi du devis »), `shared-kernel/.../ErrorCode.java` (`DELEGATION_EXCEEDED(403, false, "Au-delà de la délégation", "Beyond delegation")`)
- Test : `QuoteServiceTest`, `QuoteRepositoryTest`, `ErrorCodeTest`

**Interfaces:**
- Colonnes : `rules jsonb not null default '[]'`, `referral_level int`, `decided_by text`, `decided_at timestamptz`, `decision_comment text` ; contrainte de statut élargie ; `REFERRED` exige `referral_level` et un prix ; `DECLINED` admet un prix.
- Tarification (`price`) : contrôle de la remise d'abord (pour chaque variable `adjustment` de valeur négative : `GRANT_DISCOUNT` avec la valeur absolue, au jour, sur le produit ; refus ⇒ 400 `VALIDATION_FAILED`, violation `/inputs/<variable>` `DISCOUNT_ABOVE_DELEGATION` avec la raison) ; puis vente ; puis issue : une exclusion ⇒ `DECLINED` ; sinon un renvoi ⇒ `REFERRED` au niveau le plus élevé, tâche `QUOTE_REFERRAL` (file `UNDERWRITER`, lien `/souscription/devis/{id}`) ; sinon `PRICED`. Les règles déclenchées (avertissements compris) sont enregistrées.
- `approveReferral(Actor, UUID, String comment, LongConsumer)` : `REFERRED` seulement ; `ARBITRATE_REFERRAL` avec le niveau ; refus ⇒ 403 `DELEGATION_EXCEEDED` ; sinon `PRICED`, décision enregistrée, tâche fermée (`APPROVED`), journal `quote.referral_approved`.
- `rejectReferral(Actor, UUID, String comment, LongConsumer)` : motif obligatoire (400 `/comment`) ; même contrôle ; `DECLINED`, tâche fermée (`REJECTED`), journal `quote.referral_rejected`.
- `update` d'un devis `REFERRED` ou `DECLINED` par une règle : retour en `DRAFT`, tâche fermée (`WITHDRAWN`) ; un devis refusé par un arbitre ne se modifie plus. `cancel` d'un devis `REFERRED` ferme la tâche.
- `allowedActions` : `approveReferral` et `rejectReferral` quand le devis est `REFERRED` et que « puis-je ? » autorise l'appelant à ce niveau.
- L'émission ne réévalue pas les règles : la définition d'une version publiée est figée et la saisie n'a pas changé.

- [ ] **Step 1:** tests : `une_regle_de_renvoi_met_le_devis_en_attente_et_ouvre_une_tache`, `un_arbitre_sans_le_niveau_est_refuse`, `accorder_le_renvoi_rend_le_devis_emettable`, `refuser_le_renvoi_demande_un_motif_et_termine_le_devis`, `modifier_un_devis_renvoye_ferme_sa_tache`, `une_exclusion_refuse_le_devis_mais_la_saisie_se_corrige`, `une_remise_au_dela_de_la_delegation_est_refusee_sous_sa_variable`, `un_avertissement_ne_bloque_pas`, `un_devis_renvoye_ne_s_emet_pas` ; QuoteRepositoryTest : `les_regles_et_la_decision_se_relisent`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** implémentation (fixtures de test : règles et variable de remise ajoutées au produit de test).
- [ ] **Step 4:** `-Dtest='Quote*Test,ErrorCodeTest,Task*Test,ModularityTest'` : succès.
- [ ] **Step 5:** commit `feat(quote): renvois arbitrés, exclusions et remise bornée par la délégation`.

### Task 4: Contrat et API des renvois ; client front

**Files:**
- Modify : `contracts/openapi/quote.yaml`, `quote/QuoteController.java`, `quote/QuoteViews.java`, `frontend/packages/api-client/src/{generated/quote.ts,types.ts,client.ts,testing.ts,index.ts,client.test.ts}`
- Test : `QuoteApiTest`, `ContractConformanceTest`, api-client

**Interfaces:**
- `QuoteStatus` : + `REFERRED`, `DECLINED`. `Quote` : `rules: QuoteRule[]` (`code`, `effect`, `message`, `level?`), `referral?: {level, decidedBy?, decidedAt?, comment?}`.
- `POST /api/v1/quotes/{id}/referral-approval` (`approveQuoteReferral`, corps facultatif `{comment}`) et `POST /api/v1/quotes/{id}/referral-rejection` (`rejectQuoteReferral`, corps `{comment}` obligatoire) : `If-Match`, `Idempotency-Key`, 200 avec le devis et son ETag ; 403 `DELEGATION_EXCEEDED` ; 409 hors `REFERRED`.
- Liens d'action `approveReferral`, `rejectReferral`.
- Client : `approveQuoteReferral(id, etag, comment?)`, `rejectQuoteReferral(id, etag, comment)`.

- [ ] **Step 1:** tests : `un_renvoi_s_accorde_sous_if_match` (QuoteApiTest), `un_renvoi_au_dela_de_la_delegation_rend_403` ; api-client `accorde_et_refuse_un_renvoi`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** implémentation.
- [ ] **Step 4:** tests ciblés, Spectral, `check-generated`, api-client : succès.
- [ ] **Step 5:** commit `feat(quote): contrat et API des renvois ; client front`.

### Task 5: Souscription : règles, renvois et remise à l'écran

**Files:**
- Create : `frontend/apps/mfe-subscription/src/quotes/RulesPanel.tsx`, `src/quotes/ReferralDecision.tsx`
- Modify : `src/quotes/QuotePage.tsx`, `src/quotes/labels.ts`, `src/quotes/QuoteListPage.tsx` (états), `src/i18n.ts`
- Test : `src/quotes/quote-rules.test.tsx`

**Interfaces:**
- Panneau « Règles de souscription » : chaque règle déclenchée avec son effet (Exclusion, Renvoi niveau n, Avertissement) et son message.
- Devis `REFERRED` : « Renvoyé au niveau {{level}} : en attente d'arbitrage. » ; avec les liens, « Accorder le renvoi » (commentaire facultatif) et « Refuser le renvoi » (motif obligatoire, champ « Motif du refus »).
- Devis `DECLINED` : motif (message de l'exclusion ou commentaire de l'arbitre).
- Remise refusée : l'erreur 400 s'affiche sous la variable (mécanisme existant).
- États « Renvoyé » et « Refusé » dans les badges et le filtre de la liste.

- [ ] **Step 1:** tests : `un_devis_renvoye_affiche_son_niveau_et_ses_regles`, `l_arbitre_accorde_le_renvoi_avec_un_commentaire`, `refuser_le_renvoi_exige_un_motif`, `une_exclusion_affiche_son_message`, `la_remise_refusee_s_affiche_sous_sa_variable`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** écrans.
- [ ] **Step 4:** succès ; `pnpm verify` ; budget.
- [ ] **Step 5:** commit `feat(souscription): règles, renvois et remise bornée à l'écran`.

### Task 6: Atelier : règles dans l'onglet Tarification, l'éditeur et le simulateur

**Files:**
- Create : `frontend/apps/mfe-product-studio/src/studio/RulesEditor.tsx`
- Modify : `src/studio/PricingView.tsx`, `src/studio/PricingEditor.tsx`, `src/studio/pricing-state.ts`, `src/studio/SimulatorPanel.tsx`, `src/studio/labels.ts`, `src/i18n.ts`
- Test : `pricing-view.test.tsx`, `pricing-editor.test.tsx`, `pricing-state.test.ts`

**Interfaces:**
- Lecture : tableau « Règles de souscription » (code, effet, condition, message, niveau).
- Éditeur : ajouter, modifier, retirer une règle (code, effet, condition, message fr et en, niveau visible pour un renvoi) ; erreurs des constats sous leur champ.
- Simulateur : règles déclenchées sous le résultat.

- [ ] **Step 1:** tests : `l_onglet_tarification_liste_les_regles`, `l_editeur_ajoute_une_regle_de_renvoi_et_l_enregistre`, `le_simulateur_montre_les_regles_declenchees`, `l_etat_de_l_editeur_garde_les_regles`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** écrans.
- [ ] **Step 4:** succès ; `pnpm verify` ; budget.
- [ ] **Step 5:** commit `feat(atelier): règles de souscription dans la tarification`.

### Task 7: Données de démonstration, parcours, ADR-0032 et documentation

**Files:**
- Create : `backend/core-platform/src/main/resources/db/dev-seed/V2026_12_24_1300__regles_dev.sql`, `docs/adr/0032-regles-de-souscription-renvois-remise.md`
- Modify : `frontend/scripts/e2e-subscription.mjs`, `docs/adr/README.md`, `docs/PLAN-DIRECTEUR.md` (0.16), `docs/ETAT-AVANCEMENT.md`, `frontend/README.md`

**Données :** Auto Particulier Guinée 0.1 gagne la variable `remise` (`NUMBER`, de −25 à 0, « Remise commerciale (%) ») lue par une étape `ADJUSTMENT` de la RC placée avant son plancher, et trois règles : `VALEUR_ELEVEE` (renvoi niveau 2 au-delà de 150 000 000 de valeur vénale), `PUISSANCE_HORS_CIBLE` (exclusion au-delà de 40 CV), `SANS_ANTIVOL` (avertissement sans antivol au-delà de 50 000 000).

**Parcours ajouté :** `agent` demande 12 % de remise : refus sous le champ (sa délégation : 10 %) ; 10 % passe. Il déclare une valeur vénale de 200 000 000 : le devis est renvoyé au niveau 2 ; `agent` (niveau 1) ne voit pas « Accorder le renvoi ». `adm` trouve la tâche dans sa corbeille, ouvre le devis, accorde le renvoi ; `agent` émet le devis.

- [ ] **Step 1:** données, parcours, ADR-0032 (règles dans le modèle tarifaire, effets du P0, renvoi par tâche et « puis-je ? », remise par variable d'ajustement et délégation, émission sans réévaluation, reports : ajustements imposés, pièces exigées, cotation manuelle, questionnaire).
- [ ] **Step 2:** pile complète : les quatre parcours affichent ✔ partout.
- [ ] **Step 3:** documentation.
- [ ] **Step 4:** commit `test(e2e): renvoi arbitré et remise bornée ; docs: ADR-0032`.

## Closing checks

- `cd backend && ./mvnw -B -q verify` : succès.
- `cd tools/spectral && npm run -s lint && npm test` : aucune alerte.
- `cd frontend/packages/api-client && pnpm -s check-generated` : « Types d'API à jour. »
- `cd frontend && pnpm verify && CHROMIUM_EXECUTABLE=/opt/pw-browsers/chromium pnpm budget` : succès.
- `cd tools/docs-site && npm run -s build` : succès.
