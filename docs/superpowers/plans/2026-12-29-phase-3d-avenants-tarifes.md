# Phase 3, incrément D : avenants tarifés — plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Modifier un contrat en cours (§5.6, transaction « Avenant ») :
- changement de véhicule, de déclaration du risque, de formule ou de garanties ;
- re-tarification sur la version figée du contrat, différence de prime au prorata des jours restants ;
- prime complémentaire (quittance à payer) ou ristourne (quittance de remboursement) ;
- avenant PDF qui liste les changements, nouvelle attestation si l'immatriculation change ;
- toujours simulé avant d'être confirmé.

**Architecture:**
- **Domaine pur** (`policy`) :
  - `EndorsementChanges` fusionne les réponses actuelles et les réponses changées, contrôle qu'une seule réponse contractuelle, la formule ou les garanties changent, et dérive les variables tarifaires ;
  - `EndorsementPremium` calcule la différence entre l'ancien et le nouveau prix, composante par composante, au prorata des jours restants, avec l'arrondi du pack.
- **Re-tarification :** `ProductOffers.reprice` tarifie une version qui a été publiée (PUBLISHED, SUSPENDED ou RETIRED), à la date d'effet d'origine du contrat : même tarif, même pack ; seule la saisie change.
- **Contrat :** l'en-tête du contrat porte le risque courant (formule, garanties, réponses, variables, prix) ; la transaction `ENDORSEMENT` garde l'avant et l'après dans `policy.endorsement`.
- **Quittances :** une prime complémentaire est une quittance `PREMIUM` sans rang d'échéance, rattachée à l'avenant (`endorsement` = numéro de la transaction) ; elle se paie comme une échéance (3C). Une ristourne est une quittance `REFUND` d'origine `ENDORSEMENT`.

**Tech Stack:** Java 25, Spring Boot 4.2, Spring Modulith, PostgreSQL 18 (RLS), Flyway, React 19, Vitest et MSW, Arazzo (exécuteur `tools/arazzo`). Maven, pas Gradle.

**Spec:** `docs/PLAN-DIRECTEUR.md`
- §5.6 (transaction « Avenant » : prime complémentaire ou ristourne, nouvelles conditions, nouvelle attestation si nécessaire ; simulation avant validation) ;
- §5.8 (quittance d'avenant, arrondi décision n°21) ;
- §10 (modèle bi-temporel) ;
- ADR-0006 (frise), ADR-0045 (quittancement), ADR-0033 (questionnaire), ADR-0032 (règles de souscription).

## Global Constraints

**Transaction**
- Type `ENDORSEMENT`. Motifs (`EndorsementReason`) : `VEHICLE_CHANGE`, `RISK_CHANGE` (usage, zone, conducteur, antivol…), `PLAN_CHANGE`, `COVERAGE_CHANGE`.
- Droits : `UNDERWRITER`, `TENANT_ADMIN` (les `MANAGERS` de `PolicyLifecycle`). Le courtier lit seulement.
- Date d'effet : d'aujourd'hui (ou du début de la garantie s'il est futur) au dernier jour couvert. Le contrat doit être `IN_FORCE` à cette date.
- Ordre : aucune transaction datée (avenant, suspension, résiliation) ne prend effet avant le dernier avenant (409 `INVALID_STATE_TRANSITION`) ⚠️ : le risque courant vaut à partir de cette date.
- Sous `If-Match` (version du contrat) et clé d'idempotence ; verrou d'en-tête comme 3A (`lock`).

**Ce qui change**
- Avec un questionnaire : seules les réponses aux questions **contractuelles** changent ; une réponse non contractuelle (remise, fractionnement) → 400 `NOT_ALLOWED` sur `/answers/<code>` ⚠️.
- Formule (`plan`) et garanties optionnelles (`options`) de la version.
- Une réponse vide retire la réponse ; les réponses de questions masquées sont retirées, comme au devis.
- Rien ne change → 400 `NO_CHANGE` sur `/answers`.
- Questions obligatoires sans réponse → 400 `REQUIRED`, comme au devis.

**Prix**
- `reprice(code, version, new SaleRequest(plan, options, inputs, dateEffetDuContrat))`.
- Règle `EXCLUSION` ou `REFERRAL` déclenchée → 409 `UNDERWRITING_RULE`, avec les messages des règles ⚠️ (le renvoi à un souscripteur habilité viendra plus tard). `WARNING` : rendu dans la simulation.
- Différence = (nouveau − ancien) par composante (prime nette, taxes) × jours restants ÷ jours du terme.
  - Jours restants : de la date d'effet au dernier jour couvert, inclus. Jours du terme : du début au dernier jour couvert, inclus.
  - Composantes au franc près (échelle de la devise, `HALF_UP`).
  - Pas de coût de police d'avenant ⚠️.
  - Total arrondi selon le pack du prix figé (centaine en GNF, décision n°21) ; l'écart va sur la ligne d'arrondi.
- Total > 0 : prime complémentaire due à la date d'effet. Total < 0 : ristourne de |total|, composante par composante. Total nul : aucune quittance.
- Les échéances restantes d'un contrat fractionné ne changent pas ⚠️ : la différence est due en une fois.

**Documents et attestation**
- Avenant PDF : motif, date d'effet, chaque réponse changée (avant → après, libellés des questions), formule et garanties si elles changent, prime annuelle avant et après, différence au prorata.
- Pas de nouvelles conditions particulières ⚠️ : conditions d'origine et avenants forment le contrat.
- Nouvelle attestation seulement si l'immatriculation (`immatriculation`) change : l'ancienne est annulée à minuit UTC de la date d'effet, la nouvelle couvre de la date d'effet au terme.

**API**
- `POST /api/v1/policies/{id}/endorsement-simulations` (`simulatePolicyEndorsement`, lecture, `read`).
- `POST /api/v1/policies/{id}/endorsements` (`endorsePolicy`, `high`) : 200 avec le contrat relu.
- Gabarit HAL-FORMS `endorsePolicy` sur le contrat quand l'acte est possible.
- Transactions : `endorsement` (motif, changements, prime annuelle avant et après, différence, quittance).
- Quittances : `endorsement` (numéro de l'avenant) ; `refundOf` accepte `ENDORSEMENT`.

**Textes**
- Français pour les textes, anglais en second message (`LocalizedMessage`).

**Hors périmètre**
- Avenant rétroactif ; avenant à la demande du courtier ou du client.
- Renvoi d'un avenant à un souscripteur habilité ; coût d'avenant du pack.
- Nouvelles conditions particulières ; changement de client ou de produit ; ajout d'un véhicule de flotte.
- Risque « à une date » (`coverage` reste l'état) ; rééchelonnement des échéances.

## Review Focus

1. **Prorata exact et arrondi.** Prime nette annuelle 300 000 → 360 000 GNF le jour 92 d'un terme de 365 jours, taxes 30 000 → 36 000 :
   - jours restants 274 ;
   - différence nette 45 041, taxes 4 504 ;
   - total 49 545 arrondi à 49 500 (arrondi −45).
   
   Test : tâche 1.
2. **Ristourne.** Formule moins chère : quittance `REFUND` d'origine `ENDORSEMENT`, jamais une prime négative. Tâche 4 : tâche de remboursement ouverte et `recordInvoiceRefund` fonctionne. Tests : tâches 1 et 4.
3. **Questions non contractuelles.** Changer la remise ou le fractionnement → 400 sur `/answers/remise`, sans rien écrire. Test : tâche 1.
4. **Résiliation après un avenant.**
   - Ristourne de résiliation calculée sur le nouveau prix.
   - La prime complémentaire due avant la résiliation reste due ; celle due à sa date ou après est annulée et déduite.
   - Résilier avant la date du dernier avenant → 409.
   
   Test : tâche 4.
5. **Version retirée.** Un contrat dont la version est retirée du catalogue (`RETIRED`) se modifie encore ; une version jamais publiée (`DRAFT`) → 409 `PRODUCT_NOT_SELLABLE`. Test : tâche 2.

---

### Task 1: Changements et prime d'avenant (Java pur)

**Files:**
- Create :
  - `backend/core-platform/src/main/java/com/skyrocket/core/policy/EndorsementReason.java` ;
  - `.../policy/EndorsementChanges.java` ;
  - `.../policy/EndorsementPremium.java`.
- Test : `backend/core-platform/src/test/java/com/skyrocket/core/policy/EndorsementChangesTest.java`, `EndorsementPremiumTest.java`.

**Interfaces:**
- Produces :
  - `enum EndorsementReason { VEHICLE_CHANGE, RISK_CHANGE, PLAN_CHANGE, COVERAGE_CHANGE }`.
  - `record EndorsementChanges.Change(String question, JsonNode before, JsonNode after)`.
  - `record EndorsementChanges.Result(String plan, List<String> options, Map<String, JsonNode> answers, Map<String, JsonNode> inputs, List<Change> changes)`.
  - `static Result EndorsementChanges.apply(Offer offer, String plan, List<String> options, Map<String, JsonNode> answers, String newPlan, List<String> newOptions, Map<String, JsonNode> changedAnswers)`.
    - `newPlan` / `newOptions` nuls : inchangés.
    - Lève `BusinessException` 400 (`NOT_ALLOWED`, `UNKNOWN_FIELD`, `NO_CHANGE`, `REQUIRED` et erreurs de type de `QuestionnaireAnswers.check`).
  - `record EndorsementPremium.Lines(BigDecimal netPremium, BigDecimal taxes, BigDecimal rounding, BigDecimal total)`.
  - `static Lines EndorsementPremium.prorata(SaleInvoice before, SaleInvoice after, LocalDate start, LocalDate endsOn, LocalDate effectiveOn, RoundingRule rounding)`.
    - Signée : total négatif = ristourne.
    - Taxes = somme des `SaleTax.amount`.
    - `rounding` nul : sans arrondi.

- [ ] **Step 1: Write the failing tests**
  - `EndorsementPremiumTest` :
    - `le_prorata_de_la_difference_est_arrondi_a_la_centaine` : valeurs de la Review Focus n°1 → `(45041, 4504, -45, 49500)`.
    - `une_formule_moins_chere_donne_une_difference_negative` : 360 000 → 300 000 le jour 92 → total `-49500`.
    - `au_dernier_jour_couvert_il_reste_un_jour` : 1/365 de la différence.
    - `sans_difference_le_total_est_nul`.
  - `EndorsementChangesTest`, sur une offre à questionnaire construite dans le test (questions `immatriculation` contractuelle sans variable, `usage` contractuelle liée à `usage`, `remise` non contractuelle liée) :
    - `la_nouvelle_immatriculation_est_un_changement_sans_variable` ;
    - `changer_l_usage_change_la_variable` ;
    - `la_remise_ne_change_pas_par_avenant` → 400 `/answers/remise` `NOT_ALLOWED` ;
    - `rien_ne_change_est_refuse` → 400 `NO_CHANGE` ;
    - `une_question_inconnue_est_refusee` ;
    - `la_formule_et_les_garanties_changent` ;
    - `une_formule_inconnue_est_refusee` → 400 `/plan`.
- [ ] **Step 2: Run** `./mvnw -B -pl core-platform test -Dtest='Endorsement*Test'`. Expected : échec de compilation (classes absentes).
- [ ] **Step 3: Implement.** `EndorsementChanges` réutilise `QuestionnaireAnswers.check` et `QuestionnaireAnswers.visible` (comme `QuoteAnswers.declare`). Sans questionnaire, les changements portent sur les variables (`/inputs/<variable>`).
- [ ] **Step 4: Run** la même commande. Expected : PASS.
- [ ] **Step 5: Commit** `feat(policy): changements et prime d'avenant (3D-T1)`.

### Task 2: Re-tarifer une version publiée

**Files:**
- Modify :
  - `product/ProductOffers.java` (`reprice`) ;
  - `product/studio/StudioProductOffers.java` ;
  - `ProductStudioService` (`priceable(code, version)` : PUBLISHED, SUSPENDED ou RETIRED).
- Test : `backend/core-platform/src/test/java/com/skyrocket/core/product/ProductRepriceTest.java`.

**Interfaces:**
- Produces : `SalePrice ProductOffers.reprice(String code, String version, SaleRequest request)`. Mêmes erreurs que `price`, sauf qu'une version suspendue ou retirée se tarifie ; 409 `PRODUCT_NOT_SELLABLE` pour une version jamais publiée.

- [ ] **Step 1: Write the failing test** `ProductRepriceTest` :
  - `une_version_retiree_se_retarifie_au_meme_prix` (publier, tarifer, retirer, re-tarifer → même `SalePrice`) ;
  - `une_version_en_brouillon_ne_se_retarifie_pas` → 409 `PRODUCT_NOT_SELLABLE` ;
  - `price_refuse_toujours_une_version_retiree`.
- [ ] **Step 2: Run** `-Dtest=ProductRepriceTest`. Expected : échec de compilation.
- [ ] **Step 3: Implement** : `price` et `reprice` partagent le calcul ; seule la garde de statut diffère.
- [ ] **Step 4: Run.** Expected : PASS.
- [ ] **Step 5: Commit** `feat(product): re-tarifer une version publiée, suspendue ou retirée (3D-T2)`.

### Task 3: Persistance de l'avenant et quittances d'avenant

**Files:**
- Create :
  - `backend/core-platform/src/main/resources/db/migration/policy/V2026_12_29_2100__avenants.sql` ;
  - `backend/core-platform/src/main/resources/db/migration/billing/V2026_12_29_2105__quittances_avenant.sql` ;
  - `policy/PolicyEndorsement.java`.
- Modify :
  - `policy/PolicyTransactionType.java` (`ENDORSEMENT`) ;
  - `policy/Policy.java` (`answers`) ;
  - `policy/PolicyRepository.java` ;
  - `policy/PolicyLedger.java` ;
  - `billing/Invoice.java` (`endorsement`) ;
  - `billing/RefundReason.java` (`ENDORSEMENT`) ;
  - `billing/InvoiceRepository.java` ;
  - `billing/Invoices.java` (`issueEndorsement`).
- Test : `PolicyEndorsementPersistenceTest`, `EndorsementInvoicesTest` (Testcontainers).

**Interfaces:**
- Migration `policy` :
  - colonne `answers jsonb not null default '{}'`, reprise des réponses du devis d'origine (`update … from quote.quote`) ;
  - type `ENDORSEMENT` accepté par `policy.transaction` ;
  - table `policy.endorsement` (RLS du locataire comme `policy.transaction`) : `transaction_id` (clé), `reason`, `changes jsonb`, `plan_before`, `plan_after`, `options_before`, `options_after`, `price_before jsonb`, `price_after jsonb`, `net_change`, `taxes_change`, `rounding_change`, `total_change`, `invoice_id`.
- Migration `billing` :
  - colonne `endorsement integer` ;
  - contrainte : une prime porte une échéance n/N ou un numéro d'avenant, jamais les deux ;
  - `refund_of` accepte `ENDORSEMENT`.
- Produces :
  - `record PolicyEndorsement(UUID transactionId, EndorsementReason reason, List<EndorsementChanges.Change> changes, String planBefore, String planAfter, List<String> optionsBefore, List<String> optionsAfter, SalePrice priceBefore, SalePrice priceAfter, EndorsementPremium.Lines premium, UUID invoiceId)` ;
  - `PolicyRepository.replaceRisk(UUID policyId, String plan, List<String> options, Map<String, JsonNode> inputs, Map<String, JsonNode> answers, SalePrice price)` ;
  - `PolicyLedger.recordEndorsement(Policy, PolicyTransaction, PolicyEndorsement)` et `endorsement(UUID transactionId) : Optional<PolicyEndorsement>` ;
  - `Optional<Invoice> Invoices.issueEndorsement(Actor actor, String subjectType, UUID subjectId, String subjectLabel, UUID partyId, int endorsement, String currency, EndorsementPremium.Lines lines, LocalDate dueDate, Instant at)` :
    - total > 0 : prime `ISSUED` ;
    - total < 0 : `REFUND` de la valeur absolue, d'origine `ENDORSEMENT`, et tâche `REFUND_PAYMENT` ;
    - total nul : vide.
    - Prend `MANDATORY`.

- [ ] **Step 1: Write the failing tests.**
  - `PolicyEndorsementPersistenceTest` :
    - `les_reponses_du_devis_sont_reprises_sur_le_contrat` ;
    - `l_avenant_garde_l_avant_et_l_apres` ;
    - `un_autre_locataire_ne_lit_pas_l_avenant` (RLS).
  - `EndorsementInvoicesTest` :
    - `une_prime_complementaire_se_paie_comme_une_echeance` (demande `CASH` par `invoiceId` → `PAID`) ;
    - `une_ristourne_ouvre_la_tache_de_remboursement` ;
    - `une_difference_nulle_n_emet_rien` ;
    - `une_prime_ne_porte_pas_echeance_et_avenant` (contrainte, insertion SQL directe refusée).
- [ ] **Step 2: Run** `-Dtest='PolicyEndorsementPersistenceTest,EndorsementInvoicesTest'`. Expected : échec.
- [ ] **Step 3: Implement** les migrations, les enregistrements et `issueEndorsement`.
  - `InvoiceSettlement` reste inchangé : une prime complémentaire est une prime émise comme une autre (annulée et déduite à la résiliation si sa date est au jour de la résiliation ou après).
- [ ] **Step 4: Run** les tests de la tâche et `-Dtest='Invoice*Test,InstalmentPaymentTest,Policy*Test'`. Expected : PASS.
- [ ] **Step 5: Commit** `feat(policy,billing): avenant enregistré et quittance d'avenant (3D-T3)`.

### Task 4: Service de l'avenant

**Files:**
- Modify :
  - `policy/PolicyLifecycle.java` (`simulateEndorsement`, `endorse`, ordre des dates, `allowedActions`) ;
  - `policy/PolicyDocuments.java` (avenant : changements et prime) ;
  - `policy/PolicyTimeline.java` (`requireInForce(segments, on, endsOn)`).
- Create :
  - `policy/EndorsementInput.java` ;
  - `policy/EndorsementSimulation.java` ;
  - `policy/PolicyEndorsed.java` (événement).
- Test : `backend/core-platform/src/test/java/com/skyrocket/core/policy/PolicyEndorsementTest.java`.

**Interfaces:**
- Produces :
  - `record EndorsementInput(LocalDate effectiveOn, EndorsementReason reason, String plan, List<String> options, Map<String, JsonNode> answers, String note)`.
  - `record EndorsementSimulation(LocalDate effectiveOn, EndorsementReason reason, List<Change> changes, SalePrice priceBefore, SalePrice priceAfter, EndorsementPremium.Lines premium, List<SalePrice.SaleRule> warnings, boolean newAttestation)`.
  - `EndorsementSimulation PolicyLifecycle.simulateEndorsement(Actor, UUID policyId, EndorsementInput)`.
  - `Policy PolicyLifecycle.endorse(Actor, UUID policyId, LongConsumer ifMatch, EndorsementInput)`.
  - Action `endorsePolicy` dans `allowedActions` quand le contrat est `IN_FORCE` aujourd'hui et que l'acteur est un `MANAGER`.
  - Audit `policy.endorsed`, événement `PolicyEndorsed(policyId, partyId, number, effectiveOn, totalChange, currency)`.

- [ ] **Step 1: Write the failing test** `PolicyEndorsementTest` sur un contrat émis du produit de test :
  - `la_simulation_ne_change_rien` ;
  - `changer_d_usage_emet_une_prime_complementaire_au_prorata` (montants contrôlés contre `EndorsementPremium`) ;
  - `une_formule_moins_chere_emet_une_ristourne_remboursable` (`recordInvoiceRefund` → `REFUNDED`) ;
  - `une_nouvelle_immatriculation_delivre_une_nouvelle_attestation` (ancienne `REVOKED` depuis minuit de la date d'effet, nouvelle avec la plaque) ;
  - `une_regle_d_exclusion_refuse_l_avenant` → 409 `UNDERWRITING_RULE` ;
  - `un_contrat_suspendu_ne_se_modifie_pas` → 409 ;
  - `if_match_perime_refuse_412` ;
  - `le_courtier_ne_modifie_pas` → 403 ;
  - `resilier_avant_le_dernier_avenant_est_refuse` → 409 ;
  - `la_ristourne_de_resiliation_suit_le_nouveau_prix` ;
  - `l_avenant_et_son_pdf_s_inscrivent_a_l_historique`.
- [ ] **Step 2: Run** `-Dtest=PolicyEndorsementTest`. Expected : échec.
- [ ] **Step 3: Implement.**
  - Ordre de `endorse` : rôle, contrat, `If-Match`, motif, note, date, ordre des dates, état (`requireInForce`), changements, re-tarification, règles, `lock`, prime, transaction et avenant PDF, `replaceRisk`, `recordEndorsement`, quittance, attestation, audit, événement.
  - L'ordre des dates s'applique aussi à `cancel` et `suspend`.
- [ ] **Step 4: Run** `-Dtest='Policy*Test,Invoice*Test,InstalmentPaymentTest'`. Expected : PASS.
- [ ] **Step 5: Commit** `feat(policy): avenant tarifé simulé puis confirmé (3D-T4)`.

### Task 5: API de l'avenant et client front

**Files:**
- Modify :
  - `contracts/openapi/policy.openapi.yaml` (deux opérations, schémas `EndorsementCommand`, `EndorsementSimulation`, `PolicyEndorsement`, `endorsement` des transactions et quittances, `ENDORSEMENT` dans les énumérations) ;
  - `contracts/openapi/portal.openapi.yaml` (`endorsement` des quittances) ;
  - `policy/PolicyController.java`, `policy/PolicyViews.java`, `portal/PortalViews.java` ;
  - le client front (`frontend/libs/api-client`, types régénérés, `simulatePolicyEndorsement`, `endorsePolicy`).
- Test :
  - `PolicyEndorsementApiTest` ;
  - `ContractConformanceTest` ;
  - `frontend/libs/api-client/src/policies.test.ts`.

**Interfaces:**
- Produces :
  - `POST /api/v1/policies/{id}/endorsement-simulations` → 200 `EndorsementSimulation`, avec `Idempotency-Key`.
  - `POST /api/v1/policies/{id}/endorsements` → 200 `Policy`, avec `If-Match` et `Idempotency-Key` (428 sans `If-Match`, 412 périmé).
  - Gabarit `endorsePolicy` (titre « Modifier le contrat »).
  - `PolicyTransaction.endorsement` : `{ reason, changes[{ question, label, before, after }], planBefore, planAfter, annualPremiumBefore, annualPremiumAfter, premiumChange, invoice }`.

- [ ] **Step 1: Write the failing tests**
  - `PolicyEndorsementApiTest` :
    - `la_simulation_donne_la_difference_et_les_changements` ;
    - `l_avenant_se_confirme_sous_if_match` ;
    - `sans_if_match_428` ;
    - `le_gabarit_est_absent_pour_le_courtier` ;
    - `les_transactions_portent_l_avenant` ;
    - `la_quittance_porte_le_numero_de_l_avenant`.
  - Client : `simulatePolicyEndorsement_et_endorsePolicy_suivent_le_contrat`.
- [ ] **Step 2: Run** `-Dtest='PolicyEndorsementApiTest,ContractConformanceTest'` et `pnpm --filter @skyrocket/api-client test`. Expected : échec.
- [ ] **Step 3: Implement** ; `cd tools/spectral && npm test` sans alerte ; `pnpm --filter @skyrocket/api-client check-generated`.
- [ ] **Step 4: Run** les mêmes commandes. Expected : PASS.
- [ ] **Step 5: Commit** `feat(api): avenant simulé et confirmé ; client front (3D-T5)`.

### Task 6: Écrans de l'avenant

**Files:**
- Create :
  - `frontend/apps/mfe-subscription/src/policies/EndorsementForm.tsx` ;
  - `frontend/apps/mfe-subscription/src/policies/endorsement.test.tsx`.
- Modify :
  - `policies/PolicyManagement.tsx` (action « Modifier le contrat ») ;
  - `policies/PolicyPage.tsx` (historique : changements de l'avenant) ;
  - `policies/InvoicesSection.tsx` et `quotes/labels.ts` (« Prime complémentaire — avenant n°k », « Ristourne — avenant n°k ») ;
  - `i18n.ts` ;
  - `mfe-customer-portal/src/ContractPage.tsx` et `i18n.ts` (objet « Avenant n°k »).

**Interfaces:**
- Consumes : client de la tâche 5 ; `@skyrocket/questionnaire` pour les questions contractuelles, préremplies avec les réponses du contrat.
- Le formulaire :
  - motif, date d'effet, formule, garanties, questions contractuelles ;
  - « Simuler » montre les changements, la prime annuelle avant et après, la différence (« Prime complémentaire » ou « Ristourne ») et l'annonce d'une nouvelle attestation ;
  - « Confirmer l'avenant » envoie sous `If-Match` ; un 412 relit le contrat et le dit.

- [ ] **Step 1: Write the failing tests** `endorsement.test.tsx` (MSW) :
  - `la_simulation_d_un_changement_d_usage_montre_la_prime_complementaire` ;
  - `une_formule_moins_chere_montre_la_ristourne` ;
  - `la_remise_n_est_pas_proposee` ;
  - `confirmer_inscrit_l_avenant_a_l_historique` ;
  - `un_contrat_change_entre_temps_est_relu_sur_412`.
  - Portail : `la_prime_complementaire_d_un_avenant_dit_quoi_payer`.
- [ ] **Step 2: Run** `pnpm --filter @skyrocket/mfe-subscription test` (et le portail). Expected : FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `cd frontend && pnpm verify` puis le budget. Expected : PASS.
- [ ] **Step 5: Commit** `feat(subscription): modifier un contrat par avenant (3D-T6)`.

### Task 7: Workflow Arazzo, parcours, ADR et docs

**Files:**
- Modify :
  - `contracts/arazzo/gestion-contrat.arazzo.yaml` (`modifierContrat` : simulation puis avenant sous `If-Match`, risque `high`, rôles `UNDERWRITER`, `TENANT_ADMIN`) ;
  - `DiscoveryControllerTest` ;
  - `frontend/scripts/e2e-arazzo.mjs` : sur le contrat trimestriel, avant sa résiliation, `modifierContrat` (changement d'usage plus cher) → prime complémentaire due, puis encaissée ;
  - `frontend/scripts/e2e-subscription.mjs` : avenant de changement d'immatriculation depuis l'écran → nouvelle attestation ;
  - Docs :
    - ADR-0006 (amendement) ;
    - `docs/adr/0046-avenants-tarifes.md` ;
    - `llms.txt` ;
    - `docs/PLAN-DIRECTEUR.md` 0.34 ;
    - `docs/ETAT-AVANCEMENT.md` ;
    - READMEs.

- [ ] **Step 1: Write the failing test** : `DiscoveryControllerTest` attend `modifierContrat` (`high`) dans `gestion-contrat`.
- [ ] **Step 2: Run** `-Dtest=DiscoveryControllerTest`. Expected : échec.
- [ ] **Step 3: Implement** le workflow (`cd tools/arazzo && npm run -s check && npm test` ; `cd tools/spectral && npm run -s lint:arazzo`), puis les parcours, l'ADR et les docs.
- [ ] **Step 4: Run** sur la pile locale (cœur en profil dev) tous les parcours de la CI. Expected : toutes les étapes ✔.
- [ ] **Step 5: Commit** `test(e2e): avenant tarifé ; ADR-0046 et docs (3D-T7)`.
