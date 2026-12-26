# Phase 2G — Demande de paiement et Orange Money : plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** L'agent fait le contrôle final d'un devis accepté (« prêt à émettre ») puis demande le paiement de la prime par Orange Money sur le téléphone du payeur ; la confirmation arrive par une notification signée de l'opérateur (ou par interrogation de statut en secours), horodate le paiement et le dirige vers le compte marchand du locataire ; les écarts (double paiement, confirmation tardive, montant différent) ouvrent une tâche de régularisation.

**Architecture:** Le module `quote` gagne l'action `finalCheck` (`ACCEPTED → READY_TO_BIND`, agent qui travaille seul). Un nouveau module `billing` porte les demandes de paiement (schéma `billing`, RLS), le compte marchand par moyen de paiement (décision n°8), le port `MobileMoneyGateway` (fournisseur `none` ou `simulator` de développement ; l'adaptateur Orange Money réel attend le contrat marchand), le point d'entrée des notifications signées hors de `/api/`, l'interrogation de statut (action et tâche planifiée) et les anomalies. `billing` lit `quote`, `party`, `task` et `audit` ; aucun module ne dépend de `billing`. Contrat `billing.yaml` ; la souscription montre un panneau « Paiement » sur le devis prêt à émettre.

**Tech Stack:** Java 25, Spring Boot 4.2, Spring Modulith, Jackson 3, JdbcClient, Flyway, PostgreSQL 18 ; React 19, TanStack Query 5, MSW, vitest, pnpm/nx ; Playwright.

**Spec:** `docs/PLAN-DIRECTEUR.md` §5.1 (étapes 10 « Encaisser » et diagramme : « Contrôle final et demande de paiement », « Paiement confirmé (notification signée) »), §5.2 (`ACCEPTED → READY_TO_BIND : pièces validées et contrôles au vert`), §5.4 (demande de paiement : montant, devise, payeur, moyen, référence unique, expiration ; états créée, en attente, confirmée, échouée, expirée, annulée ; mobile money : notifications signées, interrogation de statut en secours, paiements orphelins ou en double ; comptes marchands, décision n°8 ; garde-fous : aucune anomalie sans tâche), §3.3 (matrice : « Encaisser une prime » ADM ✔, AG ✔, CO ◐ mandat d'encaissement), R2 (prise d'effet subordonnée au paiement : horodatage du paiement confirmé), décision n°19 (moyens du lot 1) ; ADR-0016 (tâches), ADR-0031 (devis), ADR-0035 (transmission).

## Global Constraints

- Build Maven (`./mvnw`), jamais Gradle. Migrations : `quote/V2026_12_24_1900__controle_final.sql`, `billing/V2026_12_24_1910__paiements.sql`, `task/V2026_12_24_1920__anomalie_paiement.sql`, données de développement `db/dev-seed/` (compte marchand du locataire de démonstration). Le dossier `db/migration/billing` s'ajoute aux `locations` de Flyway (application.yml et application-dev.yml).
- Contrôle final : `finalCheck`, rôles `UNDERWRITER` ou `TENANT_ADMIN`, devis `ACCEPTED` effectif → `READY_TO_BIND` ; journal `quote.final_checked`. La contrainte de base « `READY_TO_BIND` exige une transmission » devient « exige une acceptation ». Le courtier n'a pas l'action (il transmet).
- Demande de paiement : sur un devis `READY_TO_BIND` seulement ; rôles `UNDERWRITER` ou `TENANT_ADMIN` (403 sinon : le courtier attend le mandat d'encaissement). Montant = montant de la première échéance de l'échéancier du prix figé (ou la prime TTC sans échéancier), devise du prix ; jamais lu dans la requête. Moyen `ORANGE_MONEY` seul à ce lot. Téléphone du payeur obligatoire (par défaut le téléphone principal du client), normalisé E.164 par `PhoneNumbers` (400 sous `/payerPhone` sinon).
- Référence unique `PAI-` + 10 caractères Crockford base32 tirés au hasard (unique sur toute la plateforme, table `billing.payment_lookup`).
- États stockés : `CREATED`, `PENDING`, `CONFIRMED`, `FAILED`, `EXPIRED`, `CANCELLED`. Une demande `PENDING` dont l'échéance est passée se lit `EXPIRED` (état effectif). Expiration : `skyrocket.payments.expiry` (PT15M).
- Une seule demande active (`CREATED` ou `PENDING` non échue) par devis : 409 `INVALID_STATE_TRANSITION` sinon ; un devis payé (demande `CONFIRMED`) refuse toute nouvelle demande (409). Sans compte marchand du moyen : 409 `MERCHANT_ACCOUNT_MISSING`. Fournisseur `none` ou en panne : 503 `PAYMENT_UNAVAILABLE` (la demande passe `FAILED`, motif gardé).
- Notifications : `POST /webhooks/payments/{provider}` (hors `/api/`, hors contrat, public), vérifiées par l'adaptateur. Simulateur : en-têtes `Skyrocket-Timestamp` (secondes epoch, écart ≤ `skyrocket.payments.notification-tolerance`, PT5M) et `Skyrocket-Signature: v1=<hex HMAC-SHA256(secret, timestamp + "." + corps)>`, comparaison en temps constant ; 401 sinon. Corps : `eventId`, `reference`, `transactionId`, `status` (`SUCCESS` | `FAILED`), `amount`, `currency`, `occurredAt`, `reason`. Réponse 204, y compris pour une notification déjà traitée (même `eventId`) ou orpheline (référence inconnue, gardée dans `billing.orphan_notification`).
- Effet d'une confirmation : `CONFIRMED`, `confirmedAt` = horodatage de l'opérateur, `transactionId`. Anomalies (`anomaly`) : `DOUBLE_PAYMENT` (le devis a déjà une demande confirmée), `LATE_CONFIRMATION` (demande annulée, expirée ou échouée : l'argent est reçu, la demande passe `CONFIRMED`), `AMOUNT_MISMATCH` (montant ou devise différents : l'état ne change pas). Chaque anomalie ouvre une tâche `PAYMENT_ANOMALY` (file `TENANT_ADMIN`, 72 h) et un fait `payment.anomaly`.
- Interrogation de statut : action `check` (rôles de la demande) et tâche planifiée `skyrocket.payments.poller` (`enabled`, `interval` PT1M, `after` PT2M) sur les demandes ouvertes de `billing.payment_lookup` ; même traitement qu'une notification (`eventId` = `poll:` + référence + statut) ; une demande échue sans paiement chez l'opérateur passe `EXPIRED`.
- Journal : `payment.requested`, `payment.confirmed`, `payment.failed`, `payment.expired`, `payment.cancelled`, `payment.anomaly` (type d'objet `PAYMENT_REQUEST`). Les notifications et l'interrogation agissent sous l'acteur système `payments:<provider>`.
- API (`contracts/openapi/billing.yaml`, `Problem` identique aux autres contrats) : `requestPayment` (POST `/api/v1/payment-requests`, risque `high`), `listPaymentRequests` (GET `?quoteId=`, avec la proposition et le lien `request` quand une demande est possible), `getPaymentRequest` (ETag), `cancelPaymentRequest` (POST `/{id}/cancellation`, If-Match, `low`), `checkPaymentRequest` (POST `/{id}/status-check`, `low`). Quote : `completeQuoteFinalCheck` (POST `/api/v1/quotes/{id}/final-check`, If-Match, `high`).
- Libellés en français et en anglais. Prochain ADR : 0036.

## Review Focus

1. Une notification au corps modifié, à la signature d'un autre secret ou à l'horodatage trop ancien est refusée (401) sans rien changer ; la même notification rejouée ne confirme qu'une fois.
2. Notification et interrogation simultanées sur la même demande : une seule confirmation, un seul fait journalisé (verrou de ligne).
3. Confirmation d'une demande annulée ou expirée, ou d'une seconde demande d'un devis déjà payé : l'argent est tracé et une tâche de régularisation s'ouvre, jamais un échec silencieux.
4. Le montant demandé vient du prix figé du devis, jamais de la requête ; un devis non prêt à émettre ou d'un autre locataire n'a pas de demande (409 ou 404).
5. Le point d'entrée des notifications ne dépend d'aucun jeton ni locataire de requête : il retrouve le locataire par la référence et n'expose aucune donnée.

---

### Task 1: Contrôle final du devis (`ACCEPTED → READY_TO_BIND`)

**Files:**
- Create : `db/migration/quote/V2026_12_24_1900__controle_final.sql`, `src/test/java/com/skyrocket/core/quote/QuoteFinalCheckTest.java`
- Modify : `quote/{Quote,QuoteService,QuoteController,QuoteViews}.java`, `contracts/openapi/quote.yaml`, `frontend/packages/api-client/src/{client,generated/quote}.ts`, `client.test.ts`, `frontend/apps/mfe-subscription/src/quotes/{QuotePage,…}.tsx`, `i18n.ts`, tests de la souscription

**Interfaces:**
- Produces : `QuoteService.finalCheck(Actor, UUID, LongConsumer)` → `Quote` ; `Quote.finalChecked(String by)` ; action `finalCheck` → lien `/final-check` ; `completeQuoteFinalCheck(id, etag)` côté client.

- [ ] **Step 1:** tests `QuoteFinalCheckTest` : `l_agent_fait_le_controle_final_d_un_devis_accepte`, `le_courtier_n_a_pas_le_controle_final`, `un_devis_accepte_expire_refuse_le_controle_final` ; API : `le_controle_final_rend_le_devis_pret_a_emettre` ; client : `fait_le_controle_final` ; souscription : `l_agent_fait_le_controle_final`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** implémentation (migration de la contrainte, service, contrôleur, contrat, client, bouton « Contrôle final », historique « Contrôle final »).
- [ ] **Step 4:** `./mvnw -B -q -pl core-platform test -Dtest='Quote*Test,ContractConformanceTest'`, Spectral, `pnpm -s check-generated`, vitest api-client et souscription : succès.
- [ ] **Step 5:** commit `feat(quote): contrôle final de l'agent, devis prêt à émettre`.

### Task 2: Module `billing` : demandes, compte marchand, passerelle

**Files:**
- Create : `db/migration/billing/V2026_12_24_1910__paiements.sql`, `billing/{package-info,PaymentRequest,PaymentStatus,PaymentRequestRepository,PaymentService,PaymentProperties,MerchantAccount,MobileMoneyGateway,GatewayRequest,GatewayStatus,BillingConfiguration}.java`, `billing/internal/{SimulatorGateway,UnavailableGateway}.java`, tests `billing/{PaymentServiceTest,PaymentRequestRepositoryTest,BillingFixtures}.java`
- Modify : `ErrorCode` (`MERCHANT_ACCOUNT_MISSING` 409, `PAYMENT_UNAVAILABLE` 503), `application*.yml` (locations, `skyrocket.payments`), configuration de test

**Interfaces:**
- Consumes : `QuoteService.find`, `Quote.price().schedule()`, `PartyService.find(...).primaryPhone()`, `PhoneNumbers.normalize`, `AuditTrail`.
- Produces : `PaymentService.request(Actor, UUID quoteId, String method, String payerPhone)` → `PaymentRequest` ; `list(Actor, UUID quoteId)` ; `find(Actor, UUID)` ; `cancel(Actor, UUID, LongConsumer)` ; `proposal(Actor, Quote)` → `Optional<Proposal>` (montant, devise, échéance n/N, téléphone, moyens, compte marchand) ; `allowedActions(Actor, PaymentRequest)` ; `MobileMoneyGateway.request(GatewayRequest)`, `status(String reference)` → `GatewayStatus`, `cancel(String reference)`.

- [ ] **Step 1:** tests `PaymentServiceTest` : `l_agent_demande_le_paiement_de_la_premiere_echeance`, `le_courtier_ne_demande_pas_de_paiement`, `un_devis_non_pret_n_a_pas_de_demande`, `une_seule_demande_active_par_devis`, `une_demande_echue_se_lit_expiree_et_libere_le_devis`, `sans_compte_marchand_409`, `le_telephone_du_payeur_est_normalise_ou_refuse`, `l_agent_annule_une_demande_en_attente`, `la_passerelle_en_panne_rend_503_et_garde_l_echec` ; `PaymentRequestRepositoryTest.une_demande_se_relit_et_reste_dans_son_locataire`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** implémentation.
- [ ] **Step 4:** `./mvnw -B -q -pl core-platform test -Dtest='Payment*Test,ModularityTest'` : succès.
- [ ] **Step 5:** commit `feat(billing): demandes de paiement mobile money et compte marchand`.

### Task 3: Notifications signées, interrogation de statut, anomalies

**Files:**
- Create : `billing/{PaymentNotification,PaymentNotifications,PaymentWebhookController,PaymentPoller}.java`, `billing/internal/DevPaymentsController.java`, `db/migration/task/V2026_12_24_1920__anomalie_paiement.sql`, tests `billing/{PaymentNotificationTest,PaymentWebhookTest,PaymentPollerTest}.java`
- Modify : `TaskKind` (`PAYMENT_ANOMALY`), `SecurityConfig` (POST `/webhooks/payments/*` et `/dev/payments/**` publics), `SimulatorGateway` (confirmation, échec, notification signée), `contracts/openapi/task.yaml` (type)

**Interfaces:**
- Produces : `PaymentNotifications.apply(PaymentNotification)` (verrou, idempotence, anomalies) ; `PaymentService.check(Actor, UUID)` ; `PaymentPoller.poll()` ; `MobileMoneyGateway.parse(Map<String,String> headers, byte[] body)` → `PaymentNotification` ou 401 ; simulateur : `GET /dev/payments?phone=`, `POST /dev/payments/{reference}/confirmation` et `/failure` (`?notify=false` pour perdre la notification).

- [ ] **Step 1:** tests `PaymentWebhookTest` : `une_notification_signee_confirme_le_paiement`, `une_signature_fausse_ou_un_horodatage_ancien_rend_401`, `la_meme_notification_rejouee_ne_confirme_qu_une_fois`, `une_reference_inconnue_est_gardee_comme_orpheline` ; `PaymentNotificationTest` : `un_echec_garde_le_motif`, `une_confirmation_apres_annulation_ouvre_une_anomalie`, `un_second_paiement_du_meme_devis_ouvre_une_anomalie`, `un_montant_different_ne_confirme_pas`, `notification_et_interrogation_simultanees_une_seule_confirmation` ; `PaymentPollerTest` : `l_interrogation_rattrape_une_notification_perdue`, `une_demande_echue_sans_paiement_passe_expiree`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** implémentation.
- [ ] **Step 4:** `./mvnw -B -q -pl core-platform test -Dtest='Payment*Test,Task*Test,ModularityTest'` : succès.
- [ ] **Step 5:** commit `feat(billing): notifications signées, interrogation de statut et anomalies de paiement`.

### Task 4: Contrat et API des paiements ; client front

**Files:**
- Create : `contracts/openapi/billing.yaml`, `billing/{PaymentController,PaymentViews}.java`, test `billing/PaymentApiTest.java`
- Modify : `ContractConformanceTest` si la liste des contrats y est écrite, `frontend/packages/api-client/src/{client,types,index}.ts`, `generated/billing.ts`, `client.test.ts`

**Interfaces:**
- Produces : client `listPaymentRequests(quoteId)` → `{ items, proposal?, _links }`, `requestPayment({ quoteId, method, payerPhone })`, `getPaymentRequest(id)`, `cancelPaymentRequest(id, etag)`, `checkPaymentRequest(id)` ; types `PaymentRequest`, `PaymentProposal`.

- [ ] **Step 1:** tests `PaymentApiTest` : `le_paiement_se_demande_se_suit_et_se_confirme`, `un_telephone_invalide_rend_400_sous_payerPhone`, `le_courtier_lit_mais_ne_demande_pas` ; `client.test.ts` : `demande_suit_et_annule_un_paiement`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** implémentation.
- [ ] **Step 4:** tests backend, `ContractConformanceTest`, Spectral, `check-generated`, typecheck, vitest : succès.
- [ ] **Step 5:** commit `feat(api): contrat et API des demandes de paiement ; client front`.

### Task 5: Souscription : panneau « Paiement » ; corbeille

**Files:**
- Create : `frontend/apps/mfe-subscription/src/quotes/PaymentPanel.tsx`, `quote-payment.test.tsx`
- Modify : `QuotePage.tsx`, `i18n.ts`, `fixtures.ts`, `subscription.css`, `frontend/apps/mfe-tasks/src/i18n.ts` (type `PAYMENT_ANOMALY`)

**Interfaces:**
- Consumes : client de la tâche 4.
- Produces : section « Paiement » : proposition (montant, échéance, compte marchand), téléphone du payeur, « Demander le paiement » ; en attente : « Vérifier le statut », « Annuler la demande », rafraîchissement toutes les 3 s ; échouée, expirée ou annulée : motif puis nouvelle demande ; confirmée : date, montant, transaction, compte ; anomalie signalée ; historique des demandes.

- [ ] **Step 1:** tests `quote-payment.test.tsx` : `l_agent_demande_le_paiement`, `la_demande_en_attente_se_confirme`, `un_echec_montre_le_motif_et_permet_une_nouvelle_demande`, `l_agent_annule_la_demande`, `le_courtier_suit_le_paiement_sans_le_demander`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** implémentation.
- [ ] **Step 4:** `pnpm verify` puis budget : succès.
- [ ] **Step 5:** commit `feat(souscription): demande et suivi du paiement Orange Money`.

### Task 6: Données, parcours, ADR-0036, documentation

**Files:**
- Create : `db/dev-seed/…__compte_marchand.sql`, `docs/adr/0036-paiement-mobile-money.md`
- Modify : `application-dev.yml` (`skyrocket.payments.provider: simulator`, secret de développement), `frontend/scripts/e2e-subscription.mjs`, `docs/adr/README.md`, `docs/PLAN-DIRECTEUR.md` (0.20), `docs/ETAT-AVANCEMENT.md`

**Interfaces:**
- Parcours, à la fin de la souscription : l'agent fait le contrôle final de R2 (« Prêt à émettre ») ; sur le devis transmis par le courtier, il demande le paiement au téléphone du client ; le client refuse (échec simulé : motif affiché) ; nouvelle demande, confirmée par le simulateur : « Paiement confirmé » avec la transaction ; le courtier voit le paiement confirmé.
- ADR-0036 : module `billing`, états, référence, montant, compte marchand, notifications signées, interrogation, anomalies ; reportés : adaptateur Orange Money réel (contrat marchand), caisse agence, virement et chèque (incrément suivant), carte, prélèvement, remboursements, rapprochement quotidien, reversements et bordereaux, mandat d'encaissement du courtier, rôle Finance, écran des comptes marchands ; options écartées.

- [ ] **Step 1:** parcours écrit ; exécution sur la pile remise à zéro (quatre parcours).
- [ ] **Step 2:** ADR, index, plan directeur 0.20, état d'avancement (paiements : ½ livrable), site de la documentation.
- [ ] **Step 3:** commit `test(e2e): paiement Orange Money simulé ; docs: ADR-0036`.

## Closing checks

- `cd backend && ./mvnw -B -q verify` : succès.
- `cd tools/spectral && npm run -s lint && npm test` : aucun constat.
- `cd frontend/packages/api-client && pnpm -s check-generated` : « Types d'API à jour. »
- `cd frontend && pnpm verify` puis `CHROMIUM_EXECUTABLE=/opt/pw-browsers/chromium pnpm budget` : succès.
- `cd tools/docs-site && npm run -s build` : succès.
