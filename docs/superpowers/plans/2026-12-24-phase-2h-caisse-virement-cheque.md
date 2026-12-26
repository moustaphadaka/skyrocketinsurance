# Phase 2H — Caisse agence, virement et chèque : plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Achever le livrable « Paiements » du lot 1 : l'agent encaisse la prime en espèces dans sa caisse (session ouverte avec un fonds, reçu numéroté, plafond, clôture avec écart justifié et bordereau de dépôt, validation par un administrateur qui n'est pas le caissier) ou déclare un virement ou un chèque, que seul un second valideur confirme à réception ou rejette (impayé) ; tout passe par les demandes de paiement de 2G.

**Architecture:** Le module `billing` gagne trois moyens (`CASH`, `BANK_TRANSFER`, `CHEQUE`) sur la même table `payment_request`, un compte bancaire du locataire (`merchant_account` de moyen `BANK`), les sessions de caisse (`billing.cash_session`) et la numérotation des reçus (`billing.receipt_counter`). Les détails propres aux moyens hors ligne vont dans un enregistrement `PaymentDetails`. Les tâches `PAYMENT_VALIDATION` et `CASH_CLOSING` (file `TENANT_ADMIN`) portent la double validation. Contrat `billing.yaml` étendu ; la souscription choisit le moyen dans le panneau « Paiement » et gagne une page « Caisse ».

**Tech Stack:** Java 25, Spring Boot 4.2, Spring Modulith, Jackson 3, JdbcClient, Flyway, PostgreSQL 18 ; React 19, TanStack Query 5, MSW, vitest, pnpm/nx ; Playwright.

**Spec:** `docs/PLAN-DIRECTEUR.md` §5.4 (caisse agence : session de caisse par agent, reçus numérotés, plafond d'encaissement, clôture journalière avec écarts justifiés, dépôt bancaire, validation par le superviseur ; virement et chèque : rapprochement, prise d'effet du chèque selon le pack ⚠️, impayés ; garde-fous : aucun marquage manuel « payé » sans preuve et double validation, toute anomalie crée une tâche), §5.1 étape 10, §3.3 (« Encaisser une prime »), décision n°19, ADR-0036.

## Global Constraints

- Build Maven (`./mvnw`), jamais Gradle. Migrations : `billing/V2026_12_24_2100__caisse_virement_cheque.sql`, `task/V2026_12_24_2110__taches_encaissement.sql` ; données de développement `db/dev-seed/V2026_12_24_2120__compte_bancaire_dev.sql`.
- Moyens : `ORANGE_MONEY` (compte marchand `ORANGE_MONEY`), `CASH`, `BANK_TRANSFER`, `CHEQUE` (compte `BANK` du locataire : titulaire, nom, RIB). La proposition liste les moyens dont le compte existe, chacun avec son compte. `payerPhone` n'est exigé que pour `ORANGE_MONEY` ; `expiresAt` n'existe que pour `ORANGE_MONEY` (les autres n'expirent pas) ; seul `ORANGE_MONEY` passe par la passerelle, la table `payment_lookup` et l'interrogation.
- Espèces : exige une session de caisse `OPEN` de l'acteur (409 `CASH_SESSION_REQUIRED`), dans la devise de la session ; total de la session + montant ≤ `skyrocket.payments.cash.ceiling` (20 000 000 par défaut, 409 `CASH_CEILING_EXCEEDED`). La demande naît `CONFIRMED` : reçu `REC-<année>-<n sur 6 chiffres>` par locataire et par année, `transactionId` = numéro du reçu, `confirmedBy` = caissier. Pas d'annulation d'un reçu à ce lot.
- Virement et chèque : `externalReference` obligatoire (référence du virement, numéro du chèque ; 1 à 100 caractères, 400 sous `/externalReference`), `bankName` obligatoire pour le chèque (400 sous `/bankName`), `payerName` facultatif (≤ 200). La demande naît `PENDING` et ouvre une tâche `PAYMENT_VALIDATION` (file `TENANT_ADMIN`, 72 h, lien vers le devis). `confirm` (référence de relevé facultative ≤ 100) et `reject` (motif obligatoire, 400 sous `/reason`) : rôle `TENANT_ADMIN`, jamais l'auteur de la déclaration (403 `ACCESS_DENIED`), sous `If-Match` ; la tâche se termine (`DONE`) ; l'annulation par le déclarant la retire (`WITHDRAWN`). Journal : `payment.confirmed` (avec `confirmedBy`), `payment.failed`.
- Caisse : `OPEN` → `CLOSED` (caissier : montant compté, écart = compté − (fonds + espèces encaissées), justification obligatoire si écart ≠ 0 (400 sous `/justification`), bordereau de dépôt facultatif) → `APPROVED` (`TENANT_ADMIN` qui n'est pas le caissier, commentaire facultatif). Une session ouverte par caissier (409). La clôture ouvre une tâche `CASH_CLOSING` (file `TENANT_ADMIN`, 24 h, lien `/souscription/caisse/{id}`), terminée à l'approbation. Rôles : ouvrir et clôturer `UNDERWRITER` ou `TENANT_ADMIN` ; lire : le caissier ses sessions, `TENANT_ADMIN` toutes. Journal : `cash.opened`, `cash.closed`, `cash.approved` (type d'objet `CASH_SESSION`).
- API : `requestPayment` accepte les nouveaux moyens et champs ; `confirmPaymentRequest` (POST `/{id}/confirmation`, `high`), `rejectPaymentRequest` (POST `/{id}/rejection`, `high`) ; `createCashSession` (POST `/api/v1/cash-sessions`, `low`), `listCashSessions` (GET, `cursor`, `limit`, `status`, `mine`), `getCashSession` (ETag, reçus), `closeCashSession` (POST `/{id}/closure`, `high`), `approveCashSession` (POST `/{id}/approval`, `high`). `PaymentProposal.methods` devient une liste `{ method, merchant }` (contrat non publié).
- Libellés en français et en anglais. Prochain ADR : 0037. Plan directeur 0.21.

## Review Focus

1. Un administrateur qui a déclaré un virement ou un chèque ne peut pas le confirmer ni le rejeter lui-même ; un caissier ne valide pas sa propre clôture.
2. Deux encaissements simultanés dans la même caisse ne dépassent pas le plafond (verrou de la session) ; deux reçus n'ont jamais le même numéro.
3. Une demande hors ligne en attente n'expire pas et n'est jamais interrogée chez l'opérateur ; une demande Orange Money garde le comportement de 2G.
4. La clôture fige l'écart calculé par le serveur (jamais lu dans la requête) ; une session close n'accepte plus d'encaissement.
5. Le montant encaissé, viré ou chèque vient du devis figé, jamais de la requête.

---

### Task 1: Sessions de caisse et reçus

**Files:**
- Create : `db/migration/billing/V2026_12_24_2100__caisse_virement_cheque.sql`, `db/migration/task/V2026_12_24_2110__taches_encaissement.sql`, `billing/{CashSession,CashSessionStatus,CashSessionRepository,CashDesk,PaymentDetails}.java`, tests `billing/CashDeskTest.java`
- Modify : `ErrorCode` (`CASH_SESSION_REQUIRED` 409, `CASH_CEILING_EXCEEDED` 409), `TaskKind` (`PAYMENT_VALIDATION` 72 h, `CASH_CLOSING` 24 h), `application.yml` (`due-hours`, `skyrocket.payments.cash`), `PaymentProperties` (`Cash(ceiling, currency)`), `contracts/openapi/task.yaml` (types)

**Interfaces:**
- Produces : `CashDesk.open(Actor, BigDecimal openingFloat)` → `CashSession` ; `current(Actor)` → `Optional<CashSession>` ; `find(Actor, UUID)` ; `list(Actor, CashQuery)` → `CashPage` ; `close(Actor, UUID, BigDecimal counted, String justification, String depositReference, LongConsumer precondition)` ; `approve(Actor, UUID, String comment, LongConsumer precondition)` ; `allowedActions(Actor, CashSession)` (`close`, `approve`) ; `lockOpen(Actor)` → session `OPEN` de l'acteur verrouillée (pour T2) ; `CashSessionRepository.nextReceipt(int year)` → `REC-…`.

- [ ] **Step 1:** tests `CashDeskTest` : `l_agent_ouvre_sa_caisse_une_seule_fois`, `la_cloture_calcule_l_ecart_et_exige_une_justification`, `l_administrateur_approuve_une_cloture_mais_pas_la_sienne`, `le_caissier_ne_voit_que_ses_sessions`, `les_recus_se_numerotent_par_annee_sans_doublon`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** implémentation (session verrouillée `for update` pour clôturer et encaisser).
- [ ] **Step 4:** `./mvnw -B -q -pl core-platform test -Dtest='CashDeskTest,TaskServiceTest,ModularityTest'` : succès.
- [ ] **Step 5:** commit `feat(billing): sessions de caisse, reçus numérotés et clôture validée`.

### Task 2: Espèces, virement et chèque dans les demandes de paiement

**Files:**
- Modify : `billing/{PaymentRequest,PaymentRequestRepository,PaymentService,PaymentNotifications}.java`, tests `billing/{OfflinePaymentTest,BillingFixtures}.java` (nouveau test), `PaymentServiceTest` (proposition)

**Interfaces:**
- Consumes : `CashDesk.lockOpen`, `CashSessionRepository.nextReceipt`.
- Produces : `PaymentService.request(Actor, UUID quoteId, PaymentInput)` avec `PaymentInput(method, payerPhone, externalReference, bankName, payerName)` ; `confirm(Actor, UUID, String statementReference, LongConsumer)` ; `reject(Actor, UUID, String reason, LongConsumer)` ; `Proposal.methods` → `List<MethodOffer(method, merchant)>` ; `allowedActions` ajoute `confirm` et `reject` ; `PaymentRequest.details()` → `PaymentDetails(payerName, externalReference, bankName, receiptNumber, cashSessionId, confirmedBy)`.

- [ ] **Step 1:** tests `OfflinePaymentTest` : `l_agent_encaisse_en_especes_avec_un_recu`, `sans_caisse_ouverte_409_et_au_dela_du_plafond_409`, `un_cheque_attend_un_second_valideur_qui_le_confirme`, `le_declarant_ne_confirme_pas_son_virement`, `un_cheque_rejete_garde_le_motif_et_libere_le_devis`, `une_demande_hors_ligne_n_expire_pas_et_n_est_pas_interrogee` ; `PaymentServiceTest.la_proposition_liste_les_moyens_selon_les_comptes`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** implémentation.
- [ ] **Step 4:** `./mvnw -B -q -pl core-platform test -Dtest='Payment*Test,OfflinePaymentTest,CashDeskTest,ModularityTest'` : succès.
- [ ] **Step 5:** commit `feat(billing): encaissement en espèces, virement et chèque à double validation`.

### Task 3: Contrat, API et client front

**Files:**
- Modify : `contracts/openapi/billing.yaml`, `billing/{PaymentController,PaymentViews}.java`, `frontend/packages/api-client/src/{client,types,index,client.test}.ts`, `generated/billing.ts`
- Create : `billing/{CashSessionController,CashViews}.java`, test `billing/CashApiTest.java`

**Interfaces:**
- Produces (client) : `requestPayment({ quoteId, method, payerPhone?, externalReference?, bankName?, payerName? })`, `confirmPaymentRequest(id, etag, statementReference?)`, `rejectPaymentRequest(id, etag, reason)`, `createCashSession(openingFloat)` → `CashSessionWithEtag`, `listCashSessions(query)` → `CashSessionPage`, `getCashSession(id)` → `CashSessionWithEtag`, `closeCashSession(id, etag, { countedAmount, justification?, depositReference? })`, `approveCashSession(id, etag, comment?)` ; types `CashSession`, `CashReceipt`, `PaymentMethodOffer`.

- [ ] **Step 1:** tests `CashApiTest` : `la_caisse_s_ouvre_encaisse_se_cloture_et_s_approuve`, `un_ecart_sans_justification_rend_400_sous_justification` ; `PaymentApiTest.un_cheque_se_declare_puis_se_confirme_par_un_autre_administrateur` ; `client.test.ts` : `encaisse_en_especes_et_cloture_la_caisse`, `confirme_et_rejette_un_paiement_hors_ligne`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** implémentation.
- [ ] **Step 4:** tests backend, `ContractConformanceTest`, Spectral, `check-generated`, typecheck, vitest : succès.
- [ ] **Step 5:** commit `feat(api): caisse, virement et chèque ; client front`.

### Task 4: Souscription : moyen de paiement, validation et page « Caisse »

**Files:**
- Create : `frontend/apps/mfe-subscription/src/cash/{CashPage,CashSessionPage}.tsx`, `cash/cash.test.tsx`
- Modify : `quotes/PaymentPanel.tsx`, `quote-payment.test.tsx`, `fixtures.ts`, routes et navigation de `mfe-subscription`, `i18n.ts`, `subscription.css`, `frontend/apps/mfe-tasks/src/{i18n,TaskActions}.ts(x)`, `inbox.test.tsx`

**Interfaces:**
- Produces : panneau « Paiement » : choix du moyen parmi la proposition (Orange Money, Espèces, Virement, Chèque) et champs propres ; reçu affiché après un encaissement ; demande hors ligne en attente : « Confirmer la réception » et « Rejeter » pour l'administrateur qui n'est pas le déclarant. Page « Caisse » (`/caisse`) : ouvrir avec un fonds, reçus du jour, clôture (montant compté, justification si écart, bordereau) ; administrateur : caisses à valider ; page d'une session (`/caisse/:id`) avec approbation. Corbeille : « Paiement à valider », « Clôture de caisse ».

- [ ] **Step 1:** tests `quote-payment.test.tsx` : `l_agent_encaisse_en_especes_et_voit_le_recu`, `l_agent_declare_un_cheque_qui_attend_validation`, `l_administrateur_confirme_un_virement_declare_par_un_autre` ; `cash.test.tsx` : `l_agent_ouvre_sa_caisse_et_la_cloture_avec_un_ecart_justifie`, `l_administrateur_approuve_une_cloture` ; `inbox.test.tsx` : `les_taches_d_encaissement_ont_leur_libelle`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** implémentation.
- [ ] **Step 4:** `pnpm verify` puis budget : succès.
- [ ] **Step 5:** commit `feat(souscription): espèces, virement et chèque ; page Caisse`.

### Task 5: Données, parcours, ADR-0037, documentation

**Files:**
- Create : `db/dev-seed/V2026_12_24_2120__compte_bancaire_dev.sql`, `docs/adr/0037-caisse-virement-cheque.md`
- Modify : `DevSeedTest`, `frontend/scripts/e2e-subscription.mjs`, `docs/adr/README.md`, `docs/PLAN-DIRECTEUR.md` (0.21), `docs/ETAT-AVANCEMENT.md`

**Interfaces:**
- Parcours, après le paiement Orange Money : sur R2 prêt à émettre, l'agent déclare un chèque ; `adm` trouve « Paiement à valider » dans sa corbeille et le rejette (« Chèque sans provision ») ; l'agent ouvre sa caisse avec un fonds, encaisse R2 en espèces (reçu `REC-…`) et clôture avec un écart justifié ; `adm` trouve « Clôture de caisse » et l'approuve.
- ADR-0037 : moyens hors ligne, compte bancaire, caisse (session, reçus, plafond, clôture, approbation), double validation ; reportés : import des relevés bancaires et rapprochement automatique, annulation de reçu, impression du reçu (émission des documents), dépôt bancaire rapproché, plafond par agent ou par agence, carte et prélèvement, prise d'effet du chèque selon le pack.

- [ ] **Step 1:** parcours écrit ; exécution sur la pile remise à zéro (quatre parcours).
- [ ] **Step 2:** ADR, index, plan directeur 0.21, état d'avancement (paiements : livré), site de la documentation.
- [ ] **Step 3:** commit `test(e2e): caisse et chèque ; docs: ADR-0037`.

## Closing checks

- `cd backend && ./mvnw -B -q verify` : succès.
- `cd tools/spectral && npm run -s lint && npm test` : aucun constat.
- `cd frontend/packages/api-client && pnpm -s check-generated` : « Types d'API à jour. »
- `cd frontend && pnpm verify` puis `CHROMIUM_EXECUTABLE=/opt/pw-browsers/chromium pnpm budget` : succès.
- `cd tools/docs-site && npm run -s build` : succès.
