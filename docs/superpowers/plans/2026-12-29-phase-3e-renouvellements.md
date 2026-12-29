# Phase 3, incrément E : renouvellements — plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Renouveler un contrat à son échéance (§5.6, transaction « Renouvellement » ; §5.7) :
- proposition de renouvellement dans les jours qui précèdent l'échéance, préparée par l'agent ou par une tâche planifiée ;
- re-tarification à la date de la nouvelle période, sur la version du contrat tant qu'elle est en vente, sinon sur la version en vente du produit ;
- remise commerciale et autres conditions de vente revues ; risque inchangé (il se modifie par avenant) ;
- quittances du nouveau terme émises avec la proposition ; le paiement de la première renouvelle le contrat ;
- contrat annuel à tacite reconduction : renouvelé à l'échéance même impayé ; contrat temporaire (court terme) : la proposition impayée expire et le contrat avec elle ;
- non-renouvellement à la demande de l'assuré ou de l'assureur, avant l'échéance ;
- portefeuille « À renouveler » de l'agent.

**Architecture:**
- **Domaine pur** (`policy`) :
  - `RenewalTerms` : fenêtre de proposition, période suivante, mode (tacite reconduction ou temporaire) ;
  - `RenewalChanges` : seules les conditions de vente (questions non contractuelles) changent, et les questions sans réponse au contrat (nouvelle version) se complètent ;
  - `PolicyTimeline.renew` : ajoute la période en vigueur suivante à la frise.
- **Produit :** `ProductOffers.renewalVersion` choisit la version de renouvellement ; `price` tarifie à la date de la nouvelle période (pack en vigueur à cette date).
- **Contrat :** la proposition vit dans `policy.renewal` (une par terme) ; la transaction `RENEWAL` est enregistrée à l'acceptation et l'en-tête du contrat porte alors la période courante la plus récente (`termStartsOn`, `endsOn`, version, risque, prix). `NON_RENEWAL` trace le refus.
- **Quittances :** les échéances du nouveau terme sont des quittances `PREMIUM` ordinaires, numérotées par terme (`term`), payables comme une échéance (3C). Le lettrage de la première (`InvoicePaid`) accepte la proposition.
- **Tâche planifiée :** `RenewalSweep` parcourt les locataires une fois par jour (désactivée par défaut) : préparation dans la fenêtre, puis, au lendemain de l'échéance, tacite reconduction ou expiration.

**Tech Stack:** Java 25, Spring Boot 4.2, Spring Modulith, PostgreSQL 18 (RLS), Flyway, React 19, Vitest et MSW, Arazzo (exécuteur `tools/arazzo`). Maven, pas Gradle.

**Spec:** `docs/PLAN-DIRECTEUR.md`
- §5.6 (transaction « Renouvellement » : nouvelle période, nouvelle quittance, remise commerciale revue ; « IN_FORCE → EXPIRED : terme atteint sans renouvellement ») ;
- §5.7 (proposition N jours avant l'échéance, politique de migration de version, tacite reconduction, contrat temporaire, portefeuille à renouveler) ;
- §4.2 (paramètres de cycle de vie ; politique de migration au renouvellement) ;
- §10 (modèle bi-temporel) ;
- ADR-0006 (frise), ADR-0045 (quittancement), ADR-0046 (avenants), ADR-0033 (questionnaire), ADR-0032 (règles de souscription).

## Global Constraints

**Fenêtre et mode**
- Fenêtre de proposition : du jour `endsOn − noticeDays` au dernier jour couvert `endsOn`, inclus. `noticeDays` = propriété `skyrocket.renewals.notice-days` (défaut 30) ⚠️ : le paramètre de produit viendra avec les paramètres de cycle de vie de l'atelier. Le profil dev la met à 400 pour qu'un contrat émis le jour même se renouvelle dans les parcours.
- Période suivante : du lendemain du dernier jour couvert (`endsOn + 1`) au dernier jour couvert du nouveau terme (`début + termMonths du nouveau prix − 1 jour`).
- Mode : `TACIT` (tacite reconduction) si le terme en cours dure 12 mois, `TEMPORARY` sinon ⚠️.
- Le contrat doit être `IN_FORCE` à son dernier jour couvert (409 `INVALID_STATE_TRANSITION` sinon : suspendu, résilié, annulé). Hors de la fenêtre → 409 `INVALID_STATE_TRANSITION` avec la date d'ouverture.

**Version et prix**
- Version de renouvellement : la version du contrat si elle est `PUBLISHED` ; sinon la version `PUBLISHED` la plus récente du produit ⚠️ (politique « maintenir la version d'origine tant qu'elle est en vente ») ; aucune → 409 `PRODUCT_NOT_SELLABLE`.
- `price(code, versionDeRenouvellement, new SaleRequest(plan, options, inputs, débutDeLaNouvellePériode))` : pack en vigueur à cette date.
- Règle `EXCLUSION` ou `REFERRAL` → 409 `UNDERWRITING_RULE` (comme l'avenant) ; `WARNING` rendu dans la simulation.
- Pas de bonus-malus au P0.

**Ce qui change**
- Avec un questionnaire : une réponse change si la question est **non contractuelle** (remise, fractionnement, durée), ou si le contrat n'y a pas répondu (question ajoutée par une nouvelle version). Une réponse contractuelle différente → 400 `NOT_ALLOWED` sur `/answers/<code>` (« modifiez le contrat par avenant ») ⚠️.
- Réponses reprises du contrat, re-contrôlées sur le questionnaire de la version de renouvellement ; une obligatoire manquante → 400 `REQUIRED`.
- Sans questionnaire : `answers` porte les variables changées (rien ne distingue une variable contractuelle) ; les autres sont reprises du contrat.
- Formule et garanties : inchangées (avenant). Une formule ou garantie absente de la version de renouvellement → 409 `INVALID_STATE_TRANSITION` (« faites d'abord un avenant ») ⚠️.
- Aucun changement : permis (renouvellement à l'identique).

**Proposition**
- États : `PROPOSED`, `ACCEPTED`, `DECLINED`, `LAPSED`, `WITHDRAWN`. Au plus une proposition non close (`PROPOSED`) par contrat ; `term` = numéro du terme proposé (2 pour le premier renouvellement).
- La préparer : `UNDERWRITER`, `TENANT_ADMIN` (les `MANAGERS`), ou la tâche planifiée (acteur `system:renewal`). Sous `If-Match` (version du contrat) et clé d'idempotence ; verrou d'en-tête (`lock`).
- Préparer de nouveau une proposition `PROPOSED` la remplace : ses quittances non payées sont annulées (motif « Proposition de renouvellement revue »), de nouvelles sont émises. Impossible quand le renouvellement est accepté (409).
- Quittances du terme : l'échéancier du nouveau prix, toutes `ISSUED`, échues à partir du début de la nouvelle période, `term` = terme proposé.
- Un avenant, une suspension ou une résiliation enregistrés pendant qu'une proposition est `PROPOSED` la retirent (`WITHDRAWN`, quittances non payées annulées) ⚠️ : l'agent la prépare de nouveau sur le risque courant.

**Acceptation et renouvellement**
- Le lettrage de la première échéance du terme proposé (`InvoicePaid`, `term` de la proposition, `instalment` 1) accepte la proposition et renouvelle le contrat, quel que soit le mode, une seule fois.
- Tacite reconduction : au lendemain du dernier jour couvert, la tâche planifiée renouvelle un contrat dont la proposition est restée `PROPOSED`, même impayée ⚠️ (procédure de non-paiement du pack à venir).
- Temporaire : au lendemain du dernier jour couvert, la proposition `PROPOSED` expire (`LAPSED`), ses quittances non payées sont annulées ; le contrat se lit `EXPIRED`.
- Renouveler (transaction `RENEWAL`) :
  - date d'effet = début de la nouvelle période ; `endsOn` de la transaction = nouveau dernier jour couvert ;
  - frise : `PolicyTimeline.renew` ajoute `IN_FORCE [début, nouveau terme + 1)` ;
  - en-tête : `termStartsOn`, `endsOn`, version, formule, garanties, variables, réponses, prix de la nouvelle période ;
  - conditions particulières de renouvellement (PDF : nouvelle période, version, prime, conditions) = document de la transaction ;
  - nouvelle attestation du début au terme de la nouvelle période (« Pas encore en vigueur » d'ici là) ;
  - journal `policy.renewed`, événement `PolicyRenewed(policyId, partyId, number, startsOn, endsOn, total, currency)`.
- Ordre des dates : aucune transaction datée (avenant, suspension, résiliation) ne prend effet avant le dernier avenant **ou renouvellement** (règle de la 3D généralisée) ; la date d'effet possible va de max(aujourd'hui, `termStartsOn`) à `endsOn`.
- Les calculs de terme (ristourne de résiliation, prorata d'avenant, date de re-tarification d'un avenant) partent de `termStartsOn`, plus de la date d'émission.

**Non-renouvellement**
- `declinePolicyRenewal` : motif `INSURED_REQUEST` (demande de l'assuré) ou `INSURER_DECISION` (décision de l'assureur, qui demande le pouvoir de résilier de la délégation, comme la résiliation : 403 `DELEGATION_EXCEEDED`), note facultative.
- Jusqu'au dernier jour couvert inclus ; refusé si le renouvellement est accepté (409 : résilier alors) ou déjà refusé (409).
- Transaction `NON_RENEWAL` datée du lendemain du dernier jour couvert, sans changement de frise ; avis de non-renouvellement (PDF) ; proposition `PROPOSED` → `DECLINED`, quittances non payées annulées ; journal `policy.renewal.declined`.
- Après un non-renouvellement, plus de proposition pour ce terme (409), et la tâche planifiée l'ignore.
- Pas de préavis ⚠️ (le préavis du pack viendra avec les paramètres de cycle de vie).

**Tâche planifiée**
- `RenewalSweep.sweep(LocalDate today)` : pour chaque locataire (`TenantDirectory.tenantIds()`), dans `TenantContext.callAs` et une transaction par contrat :
  1. prépare une proposition pour chaque contrat `IN_FORCE` dont le dernier jour couvert est dans la fenêtre, sans proposition pour ce terme ni non-renouvellement ;
  2. traite chaque proposition `PROPOSED` dont le dernier jour couvert est passé : tacite → renouvelle ; temporaire → expire.
- Un échec sur un contrat est journalisé et n'arrête pas les autres ; relancer la tâche ne change rien de plus (idempotente).
- Planifiée chaque jour avec `skyrocket.renewals.sweep.enabled=true` (`SchedulingConfigurer`, comme l'interrogation des paiements) ; désactivée par défaut et en dev.

**API**
- `POST /api/v1/policies/{id}/renewal-simulations` (`simulatePolicyRenewal`, lecture, `read`) : `{ answers? }` → période, mode, version avant et après, prime annuelle avant et après, changements, avertissements.
- `POST /api/v1/policies/{id}/renewals` (`preparePolicyRenewal`, `medium`) : `If-Match`, `{ answers?, note? }` → 200 `PolicyRenewal`.
- `GET /api/v1/policies/{id}/renewal` (`getPolicyRenewal`) : la proposition du terme suivant (ou la dernière) ; 404 sans proposition.
- `POST /api/v1/policies/{id}/non-renewal` (`declinePolicyRenewal`, `high`) : `If-Match`, `{ reason, note? }` → 200 `Policy`.
- `GET /api/v1/renewals` (`listRenewals`) : portefeuille « À renouveler » (`MANAGERS`), curseur : contrats `IN_FORCE` dont le dernier jour couvert est dans la fenêtre, ou dont la proposition est `PROPOSED`, triés par jours restants puis prime annuelle décroissante ⚠️.
- Gabarits sur le contrat : `preparePolicyRenewal` (dans la fenêtre, contrat `IN_FORCE` à son terme, pas de renouvellement accepté ni refusé pour ce terme), `declinePolicyRenewal` (mêmes conditions).
- `Policy` : `termStartsOn`, `renewal` (résumé : terme, état, période, prime) ; transactions `RENEWAL`, `NON_RENEWAL` (motif) ; quittances : `term`.

**Textes**
- Français pour les textes, anglais en second message (`LocalizedMessage`).

**Hors périmètre**
- Avis d'échéance et relances (J-30, J-7, J-1, J+1), notifications de l'assuré ; procédure de non-paiement du pack (mise en demeure, suspension, résiliation).
- Paramètres de cycle de vie du produit dans l'atelier (délai de proposition, politique de migration, préavis) ; délai de grâce ; renouvellement après l'échéance.
- Contrôle des pièces expirées et des engagements de régularisation ; bonus-malus ; renouvellement demandé par le courtier ou l'espace client ; changement de formule ou de garanties au renouvellement.

## Review Focus

1. **Un seul renouvellement par terme.** Le paiement de la première échéance renouvelle une fois ; le paiement de la deuxième, un second lettrage, ou la tâche planifiée qui passe ensuite ne renouvellent pas de nouveau. Tests : tâches 5 et 6.
2. **Calculs après renouvellement.** Résilier dans la nouvelle période calcule la ristourne sur le nouveau prix et les jours du nouveau terme ; un avenant re-tarifie à la date de la nouvelle période ; un acte daté dans l'ancienne période après l'acceptation est refusé. Test : tâche 5.
3. **Échéance atteinte.** Au lendemain du terme : tacite reconduction → renouvelé impayé, quittances dues ; temporaire → `LAPSED`, quittances annulées, contrat `EXPIRED` ; une deuxième passe ne change rien. Test : tâche 6.
4. **Version retirée.** Version du contrat retirée → renouvellement sur la version en vente, re-tarifé ; une question obligatoire nouvelle sans réponse → 400 `REQUIRED`, complétée par la proposition. Tests : tâches 2 et 4.
5. **Proposition et gestion.** Un avenant pendant une proposition ouverte la retire et annule ses quittances ; un non-renouvellement après l'acceptation est refusé ; préparer après un non-renouvellement est refusé. Test : tâche 4.

---

### Task 1: Termes du renouvellement (Java pur)

**Files:**
- Create :
  - `backend/core-platform/src/main/java/com/skyrocket/core/policy/RenewalMode.java` ;
  - `.../policy/NonRenewalReason.java` ;
  - `.../policy/RenewalTerms.java` ;
  - `.../policy/RenewalChanges.java`.
- Modify : `.../policy/PolicyTimeline.java` (`renew`).
- Test : `RenewalTermsTest`, `RenewalChangesTest`, `PolicyTimelineTest` (cas ajoutés).

**Interfaces:**
- Produces :
  - `enum RenewalMode { TACIT, TEMPORARY }` ; `enum NonRenewalReason { INSURED_REQUEST, INSURER_DECISION }` (`insurer()` vrai pour la seconde).
  - `record RenewalTerms.Window(LocalDate opensOn, LocalDate closesOn)` et `boolean contains(LocalDate)`.
  - `static Window RenewalTerms.window(LocalDate endsOn, int noticeDays)`.
  - `record RenewalTerms.Period(LocalDate startsOn, LocalDate endsOn)` ; `static Period RenewalTerms.next(LocalDate endsOn, int termMonths)`.
  - `static RenewalMode RenewalTerms.mode(LocalDate termStartsOn, LocalDate endsOn)` : `TACIT` si `termStartsOn.plusYears(1).minusDays(1)` égale `endsOn`.
  - `record RenewalChanges.Result(Map<String, JsonNode> answers, Map<String, JsonNode> inputs, List<EndorsementChanges.Change> changes)`.
  - `static Result RenewalChanges.apply(Offer offer, Map<String, JsonNode> inputs, Map<String, JsonNode> answers, Map<String, JsonNode> changed)` : lève 400 (`NOT_ALLOWED`, `UNKNOWN_FIELD`, `REQUIRED`, type) ; `changed` nul ou vide : reprise à l'identique, re-contrôlée.
  - `static List<Segment> PolicyTimeline.renew(List<Segment> segments, LocalDate endsOn, LocalDate newEndsOn)` : 409 si le contrat n'est pas `IN_FORCE` à `endsOn`.

- [ ] **Step 1: Write the failing tests**
  - `RenewalTermsTest` :
    - `la_fenetre_s_ouvre_trente_jours_avant_le_dernier_jour_couvert` (31/12/2027, 30 → 01/12/2027–31/12/2027) ;
    - `la_periode_suivante_commence_le_lendemain` (31/12/2027, 12 → 01/01/2028–31/12/2028 ; 31/01/2028, 1 → 01/02/2028–29/02/2028) ;
    - `un_contrat_annuel_est_a_tacite_reconduction` ; `un_contrat_d_un_mois_est_temporaire`.
  - `RenewalChangesTest` (même offre de test que `EndorsementChangesTest` : `immatriculation` et `usage` contractuelles, `remise` non contractuelle) :
    - `la_remise_change_au_renouvellement` ;
    - `l_usage_ne_change_pas_au_renouvellement` → 400 `/answers/usage` `NOT_ALLOWED` ;
    - `une_question_nouvelle_sans_reponse_se_complete` ;
    - `une_question_obligatoire_nouvelle_est_exigee` → 400 `REQUIRED` ;
    - `sans_changement_le_risque_est_repris`.
  - `PolicyTimelineTest` : `renouveler_ajoute_la_periode_suivante` ; `un_contrat_suspendu_a_son_terme_ne_se_renouvelle_pas` → 409 ; `un_contrat_resilie_ne_se_renouvelle_pas` → 409.
- [ ] **Step 2: Run** `cd backend && ./mvnw -B -q test -pl core-platform -Dtest='RenewalTermsTest,RenewalChangesTest,PolicyTimelineTest' -Dsurefire.failIfNoSpecifiedTests=false`. Expected : échec de compilation.
- [ ] **Step 3: Implement.** `RenewalChanges` réutilise `QuestionnaireAnswers.check` et `visible`, et `EndorsementChanges.Change` pour les changements.
- [ ] **Step 4: Run** la même commande. Expected : PASS.
- [ ] **Step 5: Commit** `feat(policy): termes et changements d'un renouvellement (3E-T1)`.

### Task 2: Version de renouvellement

**Files:**
- Modify :
  - `product/ProductOffers.java` (`renewalVersion`) ;
  - `product/studio/StudioProductOffers.java` ;
  - `product/studio/StudioRepository.java` (dernière version publiée d'un produit, si besoin).
- Test : `backend/core-platform/src/test/java/com/skyrocket/core/product/ProductRenewalVersionTest.java`.

**Interfaces:**
- Produces : `String ProductOffers.renewalVersion(String code, String version)` :
  - `version` si elle est `PUBLISHED` ;
  - sinon le numéro de la version `PUBLISHED` la plus récemment publiée du produit ;
  - 409 `PRODUCT_NOT_SELLABLE` si aucune ; 404 si le produit est inconnu.

- [ ] **Step 1: Write the failing test** `ProductRenewalVersionTest` :
  - `une_version_en_vente_se_renouvelle_sur_elle_meme` ;
  - `une_version_retiree_se_renouvelle_sur_la_version_en_vente` ;
  - `sans_version_en_vente_le_renouvellement_est_refuse` → 409 `PRODUCT_NOT_SELLABLE`.
- [ ] **Step 2: Run** `-Dtest=ProductRenewalVersionTest`. Expected : échec de compilation.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run.** Expected : PASS.
- [ ] **Step 5: Commit** `feat(product): version de renouvellement d'un contrat (3E-T2)`.

### Task 3: Persistance de la proposition et quittances du terme

**Files:**
- Create :
  - `backend/core-platform/src/main/resources/db/migration/policy/V2026_12_30_0900__renouvellements.sql` ;
  - `backend/core-platform/src/main/resources/db/migration/billing/V2026_12_30_0905__quittances_terme.sql` ;
  - `policy/PolicyRenewal.java`, `policy/RenewalState.java`.
- Modify :
  - `policy/PolicyTransactionType.java` (`RENEWAL`, `NON_RENEWAL`) ;
  - `policy/Policy.java` (`termStartsOn`) ;
  - `policy/PolicyRepository.java` (`renew`, lecture de `term_starts_on`) ;
  - `policy/PolicyLedger.java` (propositions) ;
  - `billing/Invoice.java` (`term`), `billing/InvoiceRepository.java` ;
  - `billing/Invoices.java` (`issueTerm`, `cancelTerm`).
- Test : `PolicyRenewalPersistenceTest`, `TermInvoicesTest` (Testcontainers).

**Interfaces:**
- Migration `policy` :
  - colonne `term_starts_on date not null`, reprise depuis `starts_at` (date UTC) ;
  - types `RENEWAL` et `NON_RENEWAL` acceptés par `policy.transaction` ;
  - table `policy.renewal` (RLS du locataire comme `policy.transaction`, droits select, insert, update) : `id`, `policy_id`, `term`, `state`, `mode`, `starts_on`, `ends_on`, `version_number`, `plan`, `options jsonb`, `inputs jsonb`, `answers jsonb`, `changes jsonb`, `price jsonb`, `note`, `prepared_at`, `prepared_by`, `decided_at`, `decided_by`, `transaction_id`, `version` ; unicité partielle d'une proposition `PROPOSED` par contrat.
- Migration `billing` : colonne `term integer not null default 1` (≥ 1).
- Produces :
  - `enum RenewalState { PROPOSED, ACCEPTED, DECLINED, LAPSED, WITHDRAWN }`.
  - `record PolicyRenewal(UUID id, UUID policyId, int term, RenewalState state, RenewalMode mode, LocalDate startsOn, LocalDate endsOn, String versionNumber, String plan, List<String> options, Map<String, JsonNode> inputs, Map<String, JsonNode> answers, List<EndorsementChanges.Change> changes, SalePrice price, String note, Instant preparedAt, String preparedBy, Instant decidedAt, String decidedBy, UUID transactionId, long version)`.
  - `PolicyLedger.insertRenewal(PolicyRenewal)`, `renewal(UUID policyId, int term) : Optional<PolicyRenewal>`, `openRenewal(UUID policyId) : Optional<PolicyRenewal>`, `closeRenewal(UUID id, RenewalState state, Instant at, String by, UUID transactionId)`, `openRenewalsEndedBefore(LocalDate day) : List<PolicyRenewal>`.
  - `PolicyRepository.renew(UUID id, LocalDate termStartsOn, LocalDate endsOn, String versionNumber, String plan, List<String> options, Map<String, JsonNode> inputs, Map<String, JsonNode> answers, SalePrice price)`.
  - `List<Invoice> Invoices.issueTerm(Actor actor, String subjectType, UUID subjectId, String subjectLabel, UUID partyId, int term, SalePrice price, LocalDate startsOn, Instant at)` : échéancier, toutes `ISSUED`, `MANDATORY`.
  - `List<Invoice> Invoices.cancelTerm(Actor actor, UUID subjectId, int term, String reason, Instant at)` : annule les quittances `ISSUED` du terme, `MANDATORY`.

- [ ] **Step 1: Write the failing tests.**
  - `PolicyRenewalPersistenceTest` :
    - `le_debut_du_terme_est_repris_de_l_emission` ;
    - `la_proposition_garde_la_periode_le_prix_et_les_conditions` ;
    - `une_seule_proposition_ouverte_par_contrat` (seconde insertion `PROPOSED` refusée) ;
    - `un_autre_locataire_ne_lit_pas_la_proposition` (RLS).
  - `TermInvoicesTest` :
    - `les_echeances_du_terme_sont_emises_sans_paiement` (term 2, dates à partir du début du terme) ;
    - `une_echeance_du_terme_se_paie_comme_une_autre` (demande `CASH` par `invoiceId` → `PAID`, `InvoicePaid`) ;
    - `annuler_le_terme_laisse_les_quittances_payees`.
- [ ] **Step 2: Run** `-Dtest='PolicyRenewalPersistenceTest,TermInvoicesTest'`. Expected : échec.
- [ ] **Step 3: Implement** les migrations, les enregistrements, `issueTerm` et `cancelTerm`.
- [ ] **Step 4: Run** les tests de la tâche et `-Dtest='Invoice*Test,InstalmentPaymentTest,Policy*Test'`. Expected : PASS.
- [ ] **Step 5: Commit** `feat(policy,billing): proposition de renouvellement et quittances du terme (3E-T3)`.

### Task 4: Service : simulation, proposition, non-renouvellement

**Files:**
- Create :
  - `policy/PolicyRenewals.java` (service) ;
  - `policy/RenewalInput.java`, `policy/RenewalSimulation.java`, `policy/NonRenewalInput.java` ;
  - `policy/RenewalProperties.java` (`skyrocket.renewals.notice-days`, `sweep.enabled`).
- Modify :
  - `policy/PolicyLifecycle.java` (retrait de la proposition par un avenant, une suspension ou une résiliation ; ordre des dates généralisé ; `termStartsOn` dans les calculs ; gabarits) ;
  - `policy/PolicyDocuments.java` (avis de non-renouvellement) ;
  - `application.yml` et `application-dev.yml` (`notice-days` 30 et 400).
- Test : `backend/core-platform/src/test/java/com/skyrocket/core/policy/PolicyRenewalTest.java`.

**Interfaces:**
- Produces :
  - `record RenewalInput(Map<String, JsonNode> answers, String note)`.
  - `record RenewalSimulation(int term, RenewalMode mode, LocalDate startsOn, LocalDate endsOn, String versionBefore, String versionAfter, SalePrice priceBefore, SalePrice priceAfter, List<EndorsementChanges.Change> changes, List<SalePrice.SaleRule> warnings, Offer offer)`.
  - `record NonRenewalInput(NonRenewalReason reason, String note)`.
  - `RenewalSimulation PolicyRenewals.simulate(Actor, UUID policyId, RenewalInput)`.
  - `PolicyRenewal PolicyRenewals.prepare(Actor, UUID policyId, LongConsumer ifMatch, RenewalInput)`.
  - `Optional<PolicyRenewal> PolicyRenewals.current(Actor, UUID policyId)`.
  - `Policy PolicyRenewals.decline(Actor, UUID policyId, LongConsumer ifMatch, NonRenewalInput)`.
  - `void PolicyRenewals.withdrawOpen(Actor, Policy, String reason, Instant at)` (appelé par `PolicyLifecycle`).
  - Actions `preparePolicyRenewal` et `declinePolicyRenewal` dans `allowedActions`.
  - Audit `policy.renewal.prepared`, `policy.renewal.withdrawn`, `policy.renewal.declined`.

- [ ] **Step 1: Write the failing test** `PolicyRenewalTest` sur un contrat émis du produit de test, `notice-days` à 400 :
  - `la_simulation_ne_change_rien_et_donne_la_periode_suivante` ;
  - `preparer_emet_les_echeances_du_terme_suivant` (term 2, `ISSUED`, montants du prix re-tarifé à la nouvelle date) ;
  - `la_remise_revue_change_la_prime_proposee` ;
  - `l_usage_ne_change_pas_au_renouvellement` → 400 ;
  - `preparer_de_nouveau_remplace_la_proposition` (anciennes quittances `CANCELLED`) ;
  - `une_version_retiree_se_renouvelle_sur_la_version_en_vente` ;
  - `une_regle_d_exclusion_refuse_le_renouvellement` → 409 `UNDERWRITING_RULE` ;
  - `hors_de_la_fenetre_le_renouvellement_est_refuse` (`notice-days` 30 par la propriété du test, ou contrat de 2 ans) → 409 ;
  - `un_avenant_retire_la_proposition_ouverte` ;
  - `ne_pas_renouveler_trace_le_refus_et_annule_la_proposition` (transaction `NON_RENEWAL` datée du lendemain du terme, PDF) ;
  - `preparer_apres_un_refus_est_refuse` → 409 ;
  - `la_decision_de_l_assureur_demande_le_pouvoir_de_resilier` → 403 `DELEGATION_EXCEEDED` ;
  - `le_courtier_ne_renouvelle_pas` → 403 ;
  - `if_match_perime_refuse_412`.
- [ ] **Step 2: Run** `-Dtest=PolicyRenewalTest`. Expected : échec.
- [ ] **Step 3: Implement.**
  - Ordre de `prepare` : rôle, contrat, `If-Match`, note, état et fenêtre, pas de refus ni d'acceptation pour ce terme, version de renouvellement, offre, changements, prix, règles, `lock`, proposition ouverte remplacée, quittances du terme, proposition, audit.
- [ ] **Step 4: Run** `-Dtest='Policy*Test,Invoice*Test,InstalmentPaymentTest'`. Expected : PASS.
- [ ] **Step 5: Commit** `feat(policy): proposition de renouvellement et non-renouvellement (3E-T4)`.

### Task 5: Acceptation et renouvellement du contrat

**Files:**
- Modify :
  - `policy/PolicyRenewals.java` (`accept`, `renew`) ;
  - `policy/InvoiceReceipts.java` ou un écouteur `RenewalPayments` (lettrage de la première échéance du terme) ;
  - `policy/PolicyDocuments.java` (conditions particulières de renouvellement) ;
  - `policy/PolicyLifecycle.java` (`termStartsOn` dans la ristourne, le prorata et la date de re-tarification).
- Create : `policy/PolicyRenewed.java` (événement).
- Test : `PolicyRenewalAcceptanceTest`.

**Interfaces:**
- Produces :
  - `Policy PolicyRenewals.renew(Actor, UUID policyId, PolicyRenewal proposal, Instant at)` (privé au paquet, utilisé par l'écouteur et la tâche planifiée) ;
  - `PolicyRenewed(UUID policyId, UUID partyId, String number, LocalDate startsOn, LocalDate endsOn, BigDecimal total, String currency)` ;
  - audit `policy.renewed`.

- [ ] **Step 1: Write the failing test** `PolicyRenewalAcceptanceTest` :
  - `payer_la_premiere_echeance_renouvelle_le_contrat` (transaction `RENEWAL`, `endsOn` et `termStartsOn` de la nouvelle période, proposition `ACCEPTED`, couverture `IN_FORCE` au début de la nouvelle période) ;
  - `le_renouvellement_delivre_l_attestation_de_la_nouvelle_periode` ;
  - `les_conditions_particulieres_de_renouvellement_sont_produites` ;
  - `payer_la_deuxieme_echeance_ne_renouvelle_pas_de_nouveau` ;
  - `resilier_dans_la_nouvelle_periode_calcule_la_ristourne_sur_le_nouveau_prix` ;
  - `un_acte_date_dans_l_ancienne_periode_est_refuse_apres_le_renouvellement` → 400 ;
  - `ne_pas_renouveler_apres_le_paiement_est_refuse` → 409.
- [ ] **Step 2: Run** `-Dtest=PolicyRenewalAcceptanceTest`. Expected : échec.
- [ ] **Step 3: Implement.** L'écouteur relit la proposition `PROPOSED` du contrat et ne fait rien si la quittance payée n'est pas sa première échéance ; acteur `system:renewal` (rôle `UNDERWRITER`) quand le lettrage vient d'un système.
- [ ] **Step 4: Run** `-Dtest='Policy*Test,Invoice*Test,InstalmentPaymentTest'`. Expected : PASS.
- [ ] **Step 5: Commit** `feat(policy): le paiement de la première échéance renouvelle le contrat (3E-T5)`.

### Task 6: Tâche planifiée des renouvellements

**Files:**
- Create :
  - `policy/RenewalSweep.java` ;
  - `policy/RenewalConfiguration.java` (`SchedulingConfigurer` quotidien, `skyrocket.renewals.sweep.enabled`).
- Modify : `org/TenantDirectory.java` (`tenantIds()`).
- Test : `RenewalSweepTest`.

**Interfaces:**
- Produces : `RenewalSweep.Result sweep(LocalDate today)` avec `record Result(int prepared, int renewed, int lapsed, int failed)`.

- [ ] **Step 1: Write the failing test** `RenewalSweepTest` (dates passées en paramètre, contrats de test d'un mois et d'un an) :
  - `la_tache_prepare_les_contrats_entres_dans_la_fenetre` ;
  - `elle_ignore_un_contrat_non_renouvele` ;
  - `au_lendemain_du_terme_un_contrat_annuel_est_reconduit_impaye` ;
  - `au_lendemain_du_terme_un_contrat_temporaire_expire` (proposition `LAPSED`, quittances annulées, état `EXPIRED`) ;
  - `une_seconde_passe_ne_change_rien` ;
  - `un_echec_sur_un_contrat_n_arrete_pas_les_autres` ;
  - `elle_parcourt_chaque_locataire`.
- [ ] **Step 2: Run** `-Dtest=RenewalSweepTest`. Expected : échec.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `-Dtest='Renewal*Test,Policy*Test'`. Expected : PASS.
- [ ] **Step 5: Commit** `feat(policy): tâche planifiée des renouvellements (3E-T6)`.

### Task 7: API des renouvellements et client front

**Files:**
- Modify :
  - `contracts/openapi/policy.yaml` (cinq opérations, schémas `PolicyRenewalRequest`, `PolicyRenewalSimulation`, `PolicyRenewal`, `PolicyNonRenewalRequest`, `RenewalSummary`, `termStartsOn`, `renewal`, `RENEWAL` et `NON_RENEWAL`, `term` des quittances) ;
  - `contracts/openapi/portal.yaml` (`term` des quittances, période du contrat) ;
  - `tools/spectral` (verbes `prepare`, `decline` si la règle des operationId l'exige) ;
  - `policy/PolicyController.java`, `policy/PolicyViews.java`, `portal/PortalViews.java` ;
  - le client front (`frontend/packages/api-client`, types régénérés, `simulatePolicyRenewal`, `preparePolicyRenewal`, `getPolicyRenewal`, `declinePolicyRenewal`, `listRenewals`).
- Test : `PolicyRenewalApiTest`, `ContractConformanceTest`, `frontend/packages/api-client/src/client.test.ts`.

- [ ] **Step 1: Write the failing tests**
  - `PolicyRenewalApiTest` :
    - `la_simulation_donne_la_periode_et_la_prime` ;
    - `preparer_sous_if_match_rend_la_proposition` ; `sans_if_match_428` ;
    - `la_proposition_se_lit` ; `sans_proposition_404` ;
    - `ne_pas_renouveler_rend_le_contrat` ;
    - `le_portefeuille_liste_les_contrats_a_renouveler` (tri, curseur) ;
    - `les_gabarits_suivent_la_fenetre_et_le_role` ;
    - `les_quittances_portent_leur_terme`.
  - Client : `les_renouvellements_suivent_le_contrat`.
- [ ] **Step 2: Run** `-Dtest='PolicyRenewalApiTest,ContractConformanceTest'` et `pnpm --filter @skyrocket/api-client test`. Expected : échec.
- [ ] **Step 3: Implement** ; `cd tools/spectral && npm test` sans alerte ; `pnpm --filter @skyrocket/api-client check-generated`.
- [ ] **Step 4: Run** les mêmes commandes. Expected : PASS.
- [ ] **Step 5: Commit** `feat(api): renouvellements et portefeuille à renouveler ; client front (3E-T7)`.

### Task 8: Écrans, workflow Arazzo, parcours, ADR et docs

**Files:**
- Create :
  - `frontend/apps/mfe-subscription/src/policies/RenewalSection.tsx` et `renewal.test.tsx` ;
  - `frontend/apps/mfe-subscription/src/policies/RenewalsPage.tsx` (portefeuille « À renouveler », route et entrée de navigation) ;
  - `contracts/arazzo/renouvellement.arazzo.yaml` (`renouvelerContrat` : simulation, lecture de l'ETag, proposition ; `nePasRenouveler`) ;
  - `docs/adr/0047-renouvellements.md`.
- Modify :
  - `policies/PolicyPage.tsx` (section « Renouvellement », historique `RENEWAL` et `NON_RENEWAL`) ;
  - `policies/InvoicesSection.tsx` et libellés (« Renouvellement — échéance n/N ») ;
  - `i18n.ts` ; `mfe-customer-portal` (objet « Renouvellement », période du contrat) ;
  - `DiscoveryControllerTest` ;
  - `frontend/scripts/e2e-arazzo.mjs` : un contrat annuel de plus, `renouvelerContrat`, première échéance du terme 2 encaissée par virement validé → contrat renouvelé (nouvelle période, transaction `RENEWAL`, nouvelle attestation) ; `nePasRenouveler` sur le contrat trimestriel avant sa résiliation ;
  - `frontend/scripts/e2e-subscription.mjs` : proposition de renouvellement préparée depuis l'écran (période, prime, échéance du terme 2) ;
  - Docs : ADR-0006 (amendement), ADR-0045, `llms.txt`, `docs/PLAN-DIRECTEUR.md` 0.35, `docs/ETAT-AVANCEMENT.md`, READMEs.

- [ ] **Step 1: Write the failing tests**
  - `renewal.test.tsx` (MSW) :
    - `la_section_annonce_l_ouverture_de_la_fenetre` ;
    - `preparer_montre_la_periode_la_prime_et_l_echeance` ;
    - `la_remise_se_revoit_mais_pas_l_usage` ;
    - `ne_pas_renouveler_demande_un_motif` ;
    - `le_portefeuille_trie_par_jours_restants`.
  - Portail : `une_echeance_de_renouvellement_dit_quoi_payer`.
  - `DiscoveryControllerTest` attend `renouvellement` (`renouvelerContrat` `medium`, `nePasRenouveler` `high`).
- [ ] **Step 2: Run** `pnpm --filter @skyrocket/mfe-subscription test`, le portail et `-Dtest=DiscoveryControllerTest`. Expected : FAIL.
- [ ] **Step 3: Implement** les écrans, le workflow (`cd tools/arazzo && npm run -s check && npm test` ; `cd tools/spectral && npm run -s lint:arazzo`), les parcours, l'ADR et les docs.
- [ ] **Step 4: Run** `cd frontend && pnpm verify`, le budget, puis sur la pile locale (cœur en profil dev) tous les parcours de la CI. Expected : toutes les étapes ✔.
- [ ] **Step 5: Commit** `feat(subscription): renouvellements à l'écran ; workflow, parcours, ADR-0047 et docs (3E-T8)`.
