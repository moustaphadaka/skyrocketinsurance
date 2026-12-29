# Phase 3, incrément C : quittancement — plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Donner au contrat ses quittances (§5.8) :
- les échéances d'un contrat fractionné, émises dès l'émission du contrat et encaissées une à une par les moyens existants ;
- les quittances annulées par une résiliation ou une annulation ;
- les quittances de remboursement (ristourne, prime d'un contrat annulé), dont le remboursement effectif est enregistré.

**Architecture:** Le module `billing` reste le seul maître des quittances.
- **Échéancier émis :** à l'émission, `Invoices.issueSchedule` émet toutes les échéances du prix figé. La première est payée (comme au 2I), les suivantes sont émises (`ISSUED`) à leur date. Une échéance émise dont la date est passée se lit « en retard » ; c'est une condition, pas un état.
- **Encaissement d'une échéance :** une demande de paiement porte désormais sur un devis (`QUOTE`) ou sur une quittance (`INVOICE`). Tous les moyens de 2G et 2H servent (Orange Money, espèces, virement, chèque). La confirmation lettre la quittance dans la même transaction et publie `InvoicePaid`. Le module `policy` écoute cet événement, rend la quittance acquittée en PDF et la rattache.
- **Règlement d'une résiliation ou d'une annulation :** des fonctions pures (`InvoiceSettlement`) disent quelles quittances annuler et quel montant rembourser :
  - une résiliation annule les échéances non payées dont la date est au jour de la résiliation ou après ; le remboursement est la ristourne de 3A diminuée de la prime nette de ces échéances ;
  - une annulation annule toutes les échéances non payées ; l'erreur d'émission rembourse ce qui a été payé (TTC) ; la nullité ne rembourse rien.
- **Remboursement :** le remboursement dû devient une quittance `REFUND`. Une tâche `REFUND_PAYMENT` va à l'administrateur, qui enregistre le remboursement effectué (moyen, référence) sous `If-Match`. La quittance passe à `REFUNDED`, avec son PDF.

L'incrément suivant (3D, avenants tarifés) émettra des quittances de prime complémentaire ou de ristourne sur ce même socle.

**Tech Stack:** Java 25, Spring Boot 4.2, Spring Modulith, PostgreSQL 18 (RLS), Flyway, React 19, Vitest et MSW, Arazzo (exécuteur `tools/arazzo`). Maven, pas Gradle.

**Spec:** `docs/PLAN-DIRECTEUR.md`
- §5.8 (quittance, états émise, payée, annulée, remboursée ; lettrage ; arrondi, décision n°21) ;
- §5.4 (moyens de paiement, comptes marchands) ;
- §5.6 (ristourne de la résiliation, remboursement de l'annulation) ;
- §5.7 (échéances : relances plus tard) ;
- §3.4 (droits).
- ADR-0036 (paiements), ADR-0037 (caisse, virement, chèque), ADR-0038 (quittance), ADR-0006 (frise).

## Global Constraints

**Quittances : types et états**
- Types (`InvoiceKind`) : `PREMIUM` (avis de prime d'une échéance) et `REFUND` (quittance de remboursement).
- États (`InvoiceStatus`) : `ISSUED`, `PAID` (prime seulement), `CANCELLED` (prime seulement), `REFUNDED` (remboursement seulement).
- « En retard » : une prime `ISSUED` dont `dueDate` est avant aujourd'hui (UTC). Booléen `overdue` des vues, pas un état.
- `PARTIALLY_PAID` n'existe pas à ce lot : un paiement règle toute la quittance ⚠️.

**Numérotation et contenu**
- Une seule série `QUI-<année>-<n>` pour les deux types ⚠️ (Finance : série distincte pour les remboursements ?).
- Une prime porte `instalment` (n) et `instalments` (N) ; un remboursement n'en porte pas (`instalment` nul).
- Un remboursement porte `refundOf` : `CANCELLATION` ou `ANNULMENT`.

**Montants**
- Résiliation : remboursement net R′ = max(0, ristourne de la transaction − Σ prime nette des échéances annulées).
  - La quittance de remboursement d'une résiliation porte R′ en prime nette, sans accessoires ni taxes ⚠️ (comme la ristourne de 3A).
  - Son total suit la règle d'arrondi du pack du prix figé (décision n°21 : centaine en GNF, `HALF_UP`) ; l'écart va sur la ligne d'arrondi.
- Annulation pour erreur d'émission : remboursement = somme, composante par composante, des primes `PAID` (prime nette, accessoires, taxes, arrondi, total).
  - Le montant enregistré sur la transaction `ANNULMENT` devient ce total payé ; il ne vaut plus `policy.total()` quand le contrat est fractionné.
- Nullité, non-paiement : aucun remboursement. Aucune quittance `REFUND` pour un montant nul.

**Droits**
- Demander le paiement d'une échéance : `UNDERWRITER`, `TENANT_ADMIN` (règles de `requestPayment`).
- Enregistrer un remboursement : `TENANT_ADMIN` seulement.
- Lire : rôles de lecture du contrat (le courtier : ses contrats).

**Moyens de remboursement**
- `BANK_TRANSFER`, `CHEQUE`, `ORANGE_MONEY`, saisis à la main avec une référence obligatoire.
- `CASH` est refusé (400) : il faudrait des sorties de caisse ⚠️.

**API**
- Lecture : `getPolicyInvoice` (risque agent `read`).
- Demande de paiement : `requestPayment` existante, avec `invoiceId` au lieu de `quoteId`, exactement l'un des deux, sinon 400 (`high`).
- Remboursement : `recordInvoiceRefund` (`high`) sous `If-Match` (version de la quittance) et clé d'idempotence.

**Textes**
- Français pour les textes, anglais en second message (`LocalizedMessage`).

**Hors périmètre**
- Avis d'échéance et relances (J-30, J-7, J-1, J+1), procédure de non-paiement du pack.
- Paiement depuis l'espace client.
- Lettrage partiel, compensation d'une dette avec un remboursement, commissions, reversements, écritures Odoo.

## Review Focus

1. **Résiliation entre deux échéances.** Contrat trimestriel résilié entre deux échéances, l'échéance précédente étant impayée :
   - cette échéance reste `ISSUED` (en retard) ;
   - les suivantes sont `CANCELLED` ;
   - le remboursement vaut max(0, ristourne − nettes annulées), jamais la ristourne entière.
   
   Tests : tâches 1 et 3.
2. **Confirmation tardive.** Une confirmation Orange Money arrive pour une quittance annulée entre-temps. Sa demande a été annulée avec elle : l'anomalie `LATE_CONFIRMATION` de 2G s'applique et la quittance reste `CANCELLED`, jamais `PAID`. Test : tâche 4.
3. **Demandes concurrentes.** Deux demandes de paiement concurrentes sur la même échéance : une seule active (index unique), la seconde reçoit 409. Une échéance `PAID` ou `CANCELLED` ne se demande plus (409). Test : tâche 4.
4. **Annulation d'un contrat fractionné.** Un contrat mensuel est annulé pour erreur d'émission avant effet, première échéance payée. Le remboursement est le TTC de cette seule échéance, et non `policy.total()` ; les 11 autres échéances sont `CANCELLED`. Tests : tâches 1 et 3.
5. **Enregistrement du remboursement.**
   - Le total de la quittance de remboursement est arrondi à la centaine en GNF, avec sa ligne d'arrondi. Test : tâche 1.
   - Un second enregistrement reçoit 409, et un `If-Match` périmé reçoit 412. Test : tâche 5.

---

### Task 1: Règles de quittancement (Java pur)

**Files:**
- Create: `backend/core-platform/src/main/java/com/skyrocket/core/billing/InvoiceKind.java`, `RefundReason.java`, `InvoiceSettlement.java`
- Modify: `billing/InvoiceStatus.java` (`ISSUED`, `PAID`, `CANCELLED`, `REFUNDED`), `billing/Invoice.java`
- Test: `backend/core-platform/src/test/java/com/skyrocket/core/billing/InvoiceSettlementTest.java`

**Interfaces:**
- Produces:
  - `Invoice` gagne `kind`, `partyId`, `Integer instalment` (nul pour `REFUND`), `cancelledAt`, `cancelledBy`, `cancelReason`, `refundOf` (`RefundReason`), `refundMethod`, `refundReference`, `refundedAt`, `refundedBy`, `documentId`.
  - `boolean Invoice.overdue(LocalDate today)`.
  - `record InvoiceSettlement.Lines(BigDecimal netPremium, BigDecimal policyFee, BigDecimal taxes, BigDecimal rounding, BigDecimal total)`.
  - `record InvoiceSettlement.Settlement(List<Invoice> toCancel, Lines refund)` (`refund` nul : rien à rembourser).
  - `static Settlement onCancellation(List<Invoice> invoices, LocalDate from, BigDecimal ristourne, RoundingRule rounding)`.
  - `static Settlement onAnnulment(List<Invoice> invoices, boolean refundPaid)`.

- [ ] **Step 1: Write the failing test** `InvoiceSettlementTest`. Les quittances sont construites en mémoire : 4 trimestrielles de 25 000 net, 1 500 de taxes, total 26 500, accessoires sur la première.
  - `la_resiliation_annule_les_echeances_a_venir_et_deduit_leur_prime` : échéances 1 et 2 `PAID`, résiliation au jour de l'échéance 3, ristourne 49 863. Échéances 3 et 4 à annuler ; remboursement net max(0, 49 863 − 50 000) = 0, donc `refund` nul.
  - `l_echeance_echue_impayee_reste_due` : échéance 2 `ISSUED` à une date avant `from`. Elle n'est pas dans `toCancel`.
  - `le_remboursement_est_arrondi_a_la_centaine` : paiement unique `PAID`, ristourne 12 345. Lines net 12 345, taxes 0, accessoires 0, arrondi −45, total 12 300 (`RoundingRule.GNF_INVOICE_TOTAL`). Sans règle (`null`) : arrondi 0, total 12 345.
  - `l_annulation_rembourse_le_paye_ttc` : échéance 1 `PAID`, 2 à 4 `ISSUED`, `refundPaid` vrai. `toCancel` = 2, 3, 4 ; refund = composantes de l'échéance 1. Avec `refundPaid` faux : `refund` nul, `toCancel` inchangé.
  - `une_quittance_annulee_ou_payee_n_est_jamais_annulee_de_nouveau` : seules les primes `ISSUED` entrent dans `toCancel`.
  - `overdue` : vrai pour une prime `ISSUED` à `dueDate` hier ; faux le jour même, faux pour `PAID`, faux pour `REFUND`.
- [ ] **Step 2: Run** `./mvnw -B -pl core-platform test -Dtest=InvoiceSettlementTest`. Expected : échec de compilation (classes absentes).
- [ ] **Step 3: Implement** les enums, les champs d'`Invoice` (adapter `Invoices.draft`, `InvoiceRepository` et les vues qui construisent des `Invoice`) et `InvoiceSettlement`.
  - Les fonctions sont pures, sans Spring.
  - Le montant de la ristourne vient de l'appelant.
- [ ] **Step 4: Run** le même test, puis `-Dtest='Invoice*Test,Policy*Test,Payment*Test'`. Expected : PASS.
- [ ] **Step 5: Commit** `feat(billing): règles de quittancement des échéances et des remboursements (3C-T1)`.

### Task 2: Persistance et service des quittances

**Files:**
- Create: `backend/core-platform/src/main/resources/db/migration/billing/V2026_12_29_1900__quittancement.sql`
- Modify: `billing/InvoiceRepository.java`, `billing/Invoices.java`, `task/TaskKind.java` (+ migration du type de tâche dans le même fichier ou `migration/task/`)
- Test: `backend/core-platform/src/test/java/com/skyrocket/core/billing/InvoicesTest.java`

**Interfaces:**
- Consumes: tâche 1.
- Produces:
  - `Invoices.issueSchedule(String subjectType, UUID subjectId, String subjectLabel, UUID partyId, SalePrice price, LocalDate effectiveDate, PaymentRequest firstPayment, Instant at, String by) : List<Invoice>` remplace `issueFirstPaid`. Elle émet l'échéance 1 `PAID`, puis les échéances 2..N `ISSUED` (sans paiement) avec leurs montants et dates de l'échéancier ; avec le paiement unique, une seule quittance.
  - `Invoices.settle(Actor actor, UUID subjectId, Settlement settlement, RefundReason reason, String cancelReason, Instant at) : Optional<Invoice>` annule `toCancel`, annule les demandes actives de ces quittances, émet le remboursement s'il y en a un et ouvre la tâche `REFUND_PAYMENT` (assignée à `TENANT_ADMIN`, lien `/souscription/contrats/{subjectId}`).
  - `Invoices.forSubjectLocked(String subjectType, UUID subjectId) : List<Invoice>`.
  - `Invoices.find(UUID id) : Invoice`, avec 404 `NOT_FOUND` hors du locataire.
  - `Invoices.attachDocument(UUID invoiceId, UUID documentId)`.
  - `Invoices.recordRefund(Actor actor, UUID invoiceId, LongConsumer ifMatch, String method, String reference, String note, Instant at) : Invoice`.
  - Événements `InvoicePaid(UUID invoiceId, UUID subjectId, String number, int instalment)` (publié par la tâche 4) et `InvoiceRefunded(UUID invoiceId, UUID subjectId, String number)`, avec `Invoices.markPaid(PaymentRequest payment, Instant at) : Invoice` qui lettre une prime `ISSUED` et publie `InvoicePaid` (appelée par la tâche 4).

- [ ] **Step 1: Write the failing test** `InvoicesTest` (Testcontainers, comme `PaymentServiceTest`, avec un `PaymentRequest` confirmé de `BillingFixtures`) :
  - `l_echeancier_trimestriel_donne_quatre_quittances` : prix à 4 échéances (fixture `autoParticulierWithTerm`, `fractionnement` `TRIMESTRIEL`). La 1 est `PAID`, lettrée ; les 2 à 4 sont `ISSUED`, sans paiement, avec les dates et montants de l'échéancier ; numéros consécutifs ; `partyId` renseigné.
  - `le_reglement_annule_et_emet_le_remboursement` : `settle` avec deux échéances à annuler et un remboursement. Les deux sont `CANCELLED` (`cancelledBy`, `cancelReason`) ; le `REFUND` est `ISSUED`, `refundOf` `CANCELLATION`, `instalment` nul ; une tâche `REFUND_PAYMENT` est ouverte ; une demande active sur une échéance annulée est `CANCELLED`.
  - `le_remboursement_s_enregistre_une_fois` :
    - `recordRefund` `BANK_TRANSFER` avec la référence `VIR-REMB-1` → `REFUNDED`, `refundedBy`, audit `invoice.refunded`, tâche close, événement publié ;
    - deuxième appel → 409 `INVALID_STATE_TRANSITION` ;
    - `CASH` → 400 sur `/method` ;
    - sans référence → 400 sur `/reference` ;
    - `UNDERWRITER` → 403 ;
    - version périmée → 412.
  - `une_prime_ne_se_rembourse_pas` : `recordRefund` sur une prime → 409.
- [ ] **Step 2: Run** `-Dtest=InvoicesTest`. Expected : échec (méthodes et colonnes absentes).
- [ ] **Step 3: Implement** la migration :
  - colonnes `kind` (défaut `PREMIUM`), `party_id` (reprise depuis `policy.policy`), `instalment` nullable avec le contrôle `(kind = 'PREMIUM') = (instalment is not null)`, `cancelled_at`, `cancelled_by`, `cancel_reason`, `refund_of`, `refund_method`, `refund_reference`, `refunded_at`, `refunded_by`, `document_id` ;
  - contrôles d'état par type ; `invoice_paid_check` gardé pour `PAID` ; contrôles `CANCELLED` et `REFUNDED` sur leurs colonnes ;
  - index unique de l'échéance limité à `kind = 'PREMIUM'` ;
  - `grant update` ;
  - `billing.payment_request.subject_type` admet `INVOICE` ;
  - nouveau type de tâche `REFUND_PAYMENT` (délai 72 h comme `PAYMENT_VALIDATION`).
  
  Puis le service : verrou du sujet pour `settle` ; audit `invoice.cancelled` (une ligne par quittance), `invoice.refund_issued` et `invoice.refunded`.
- [ ] **Step 4: Run** `-Dtest='InvoicesTest,InvoiceSettlementTest,PaymentServiceTest,OfflinePaymentTest,PolicyServiceTest'`. Expected : PASS.
- [ ] **Step 5: Commit** `feat(billing): quittances émises, annulées et remboursées (3C-T2)`.

### Task 3: Le contrat règle ses quittances

**Files:**
- Modify: `policy/PolicyService.java` (émission), `policy/PolicyLifecycle.java` (résiliation, annulation, simulations), `policy/CancellationSimulation.java`, `policy/AnnulmentSimulation.java`, `policy/AnnulmentReason.java`, `policy/PolicyDocuments.java` (quittance d'échéance acquittée, quittance de remboursement)
- Create: `policy/InvoiceReceipts.java` (écouteur `InvoicePaid` et `InvoiceRefunded` : rend le PDF, `attachDocument`)
- Test: `backend/core-platform/src/test/java/com/skyrocket/core/policy/PolicyInvoicingTest.java`

**Interfaces:**
- Consumes: tâche 2 (`InvoicePaid`, `InvoiceRefunded`, `markPaid`) ; le paiement réel d'une échéance vient à la tâche 4, ici on appelle `markPaid` avec un paiement confirmé de fixture.
- Produces:
  - `CancellationSimulation` et `AnnulmentSimulation` gagnent `Lines refundDue` (nul : rien) et `int cancelledInvoices`.
  - `AnnulmentReason.refund(BigDecimal paidTotal)` reçoit le total payé.
  - Types de document `INSTALMENT_RECEIPT` (« Quittance d'échéance n/N ») et `REFUND_RECEIPT` (« Quittance de remboursement »).

- [ ] **Step 1: Write the failing test** `PolicyInvoicingTest`, sur un devis trimestriel émis (fixtures de `PolicyLifecycleTest`, prix à 4 échéances) :
  - `l_emission_emet_tout_l_echeancier` : `invoices(actor, policyId)` rend 4 primes, la 1 `PAID` et les autres `ISSUED`.
  - `la_resiliation_annule_les_echeances_a_venir` :
    - la simulation donne `cancelledInvoices` 3 et `refundDue` conforme à `InvoiceSettlement` (tâche 1) pour la ristourne simulée ;
    - la résiliation confirmée annule les échéances 2 à 4 et émet le remboursement s'il est positif ;
    - le montant de la transaction reste la ristourne ;
    - avec le motif `NON_PAYMENT`, aucun `REFUND`.
  - `l_annulation_d_un_contrat_fractionne_rembourse_le_paye` : contrat à J+5, `ISSUANCE_ERROR`. La transaction porte le total de l'échéance 1 ; un `REFUND` de ce total est émis ; les 2 à 4 sont `CANCELLED`. Avec la nullité, aucun `REFUND`, mais les 2 à 4 sont annulées.
  - `le_paiement_d_une_echeance_rend_sa_quittance` : `markPaid` sur l'échéance 2 avec un paiement confirmé de fixture. Un document `INSTALMENT_RECEIPT` est rangé parmi les documents du contrat et rattaché (`documentId`).
  - `le_remboursement_enregistre_rend_sa_quittance` : même chose avec `InvoiceRefunded` et `REFUND_RECEIPT`.
- [ ] **Step 2: Run** `-Dtest=PolicyInvoicingTest`. Expected : échec.
- [ ] **Step 3: Implement.**
  - L'émission appelle `issueSchedule` ; la quittance PDF de l'émission reste celle de l'échéance 1.
  - La résiliation et l'annulation appellent `InvoiceSettlement` sur `forSubjectLocked` puis `settle`, dans leur transaction. La règle d'arrondi vient du pack du prix figé, par le module `referential`.
  - Les simulations utilisent les mêmes fonctions sans rien enregistrer.
  - Les écouteurs sont synchrones (`@EventListener`) : la quittance et son PDF se font dans la même transaction.
- [ ] **Step 4: Run** `-Dtest='Policy*Test'`. Expected : PASS (les tests 3A et 3B restent verts ; ajuster leurs attentes de montant seulement si le contrat est fractionné, avec un `Ruling`).
- [ ] **Step 5: Commit** `feat(policy): échéancier émis, quittances annulées et remboursées à la résiliation et à l'annulation (3C-T3)`.

### Task 4: Encaisser une échéance

**Files:**
- Modify: `billing/PaymentService.java` (sujet `Payable` : devis ou quittance), `billing/PaymentConfirmed.java` (+ `subjectType`), `billing/PaymentInput.java` (+ `invoiceId`), `billing/Invoices.java` (écouteur de `PaymentConfirmed` : lettrage, `InvoicePaid`), `notification/internal/ClientNotifications.java` (ignore `INVOICE`)
- Test: `backend/core-platform/src/test/java/com/skyrocket/core/billing/InstalmentPaymentTest.java`

**Interfaces:**
- Consumes: tâches 2 et 3.
- Produces:
  - `PaymentService.invoiceProposal(Actor actor, UUID invoiceId) : Optional<Proposal>` : instalment et instalments de la quittance, téléphone du client (`partyId`), moyens offerts.
  - `PaymentService.request(Actor actor, PaymentInput input)` : le sujet est le devis ou la quittance de l'entrée ; la signature existante `request(actor, quoteId, input)` délègue.
  - `PaymentService.listForInvoice(Actor actor, UUID invoiceId) : List<PaymentRequest>`.

- [ ] **Step 1: Write the failing test** `InstalmentPaymentTest`, sur un contrat trimestriel émis :
  - `l_echeance_deux_se_paie_en_especes` : caisse ouverte, `request` `CASH` sur l'échéance 2. La demande a pour sujet `INVOICE`, le libellé de la quittance et l'échéance 2/4 ; la quittance est `PAID` avec la référence et le reçu ; `InvoicePaid` est publié une fois.
  - `le_virement_d_une_echeance_attend_le_valideur` : `BANK_TRANSFER`, puis `confirm` par un administrateur. Pas de lettrage avant la confirmation, lettrage après. La tâche `PAYMENT_VALIDATION` pointe vers `/souscription/contrats/{policyId}`.
  - `orange_money_lettre_a_la_notification` : `ORANGE_MONEY`, puis notification signée de succès du simulateur (comme `PaymentNotificationTest`) → `PAID`.
  - `une_echeance_payee_ou_annulee_ne_se_demande_plus` : 409 pour une échéance `PAID`, pour une `CANCELLED` et pour un `REFUND` ; la seconde demande active reçoit 409 ; `quoteId` et `invoiceId` ensemble ou absents → 400.
  - `une_confirmation_tardive_ne_paie_pas_une_quittance_annulee` : demande Orange Money en attente, résiliation qui annule l'échéance (et sa demande), puis notification de succès → anomalie `LATE_CONFIRMATION`, quittance toujours `CANCELLED`.
  - `la_notification_client_du_devis_est_inchangee` : `ClientNotifications` n'envoie rien et ne journalise pas d'avertissement pour un `PaymentConfirmed` de sujet `INVOICE`.
- [ ] **Step 2: Run** `-Dtest=InstalmentPaymentTest`. Expected : échec.
- [ ] **Step 3: Implement.**
  - Le sujet du paiement devient un `Payable` interne au module (type, id, libellé, montant, devise, n, N, téléphone, lien de la tâche, description Orange Money « Assurance POL-…, échéance n/N »). Les trois chemins (`mobile`, `cash`, `declare`) le reçoivent.
  - Le lettrage est un écouteur synchrone de `PaymentConfirmed` dans `Invoices` (même transaction) qui appelle `markPaid`. Il ignore les quittances non `ISSUED` : la confirmation d'une demande annulée suit déjà la règle d'anomalie de 2G.
- [ ] **Step 4: Run** `-Dtest='*Payment*Test,Invoice*Test,Cash*Test,PolicyInvoicingTest,ClientNotificationsTest'`. Expected : PASS.
- [ ] **Step 5: Commit** `feat(billing): encaissement des échéances sur leur quittance (3C-T4)`.

### Task 5: API des quittances et client front

**Files:**
- Modify:
  - `contracts/openapi/policy.yaml` :
    - `GET /api/v1/policies/{id}/invoices/{invoiceId}` (`getPolicyInvoice`) : quittance, `payments`, `proposal`, `_links` (policy, document), `_templates` (`requestPayment`, `recordInvoiceRefund`) ;
    - `POST /api/v1/policies/{id}/invoices/{invoiceId}/refund` (`recordInvoiceRefund`), sous `If-Match`, ETag de la quittance ;
    - `Invoice` gagne `kind`, `overdue`, `refundOf`, états, champs du remboursement, `_links.self` et `_links.document` ;
    - les simulations gagnent `refundDue` et `cancelledInvoices`.
  - `contracts/openapi/billing.yaml` : `PaymentRequestInput.invoiceId` (exactement l'un de `quoteId` et `invoiceId`) ; `subjectType` `INVOICE`.
  - `contracts/openapi/portal.yaml` : la quittance gagne `kind`, `instalment`, `instalments`, `dueDate` et `overdue`.
  - `policy/PolicyController.java`, `policy/PolicyViews.java`, `billing/PaymentController.java`, `portal/PortalViews.java`.
  - `tools/spectral` : verbe `record` s'il manque.
  - `frontend/packages/api-client` : types régénérés ; `getPolicyInvoice`, `recordInvoiceRefund` ; `requestPayment` accepte `invoiceId`.
- Test: `PolicyInvoiceApiTest.java` (nouveau), `PaymentApiTest`, `PortalApiTest`, `ContractConformanceTest` ; `frontend/packages/api-client/src/*.test.ts`.

**Interfaces:**
- Consumes: tâches 2 à 4.
- Produces: `api.getPolicyInvoice(policyId, invoiceId)`, `api.recordInvoiceRefund(policyId, invoiceId, etag, { method, reference, note? })`, `api.requestPayment({ invoiceId, method, ... })`.

- [ ] **Step 1: Write the failing tests.**
  - `PolicyInvoiceApiTest` :
    - lecture d'une échéance `ISSUED` : `overdue` faux, `proposal`, gabarit `requestPayment` pour `agent`, aucun gabarit pour `courtier` ;
    - le courtier hors de son portefeuille → 404 ;
    - une quittance d'un autre contrat → 404 ;
    - remboursement : `If-Match` absent → 428 ; périmé → 412 ; `agent` → 403 ; `admin` → 200 `REFUNDED` puis 409 ;
    - le gabarit `recordInvoiceRefund` n'apparaît que pour `admin` sur un `REFUND` `ISSUED`.
  - `PaymentApiTest` : `POST /payment-requests` avec `invoiceId` → 201 de sujet `INVOICE` ; `quoteId` et `invoiceId` ensemble → 400.
  - `PortalApiTest` : les quittances d'un contrat trimestriel avec `dueDate` et `overdue`.
  - Client : `getPolicyInvoice`, `recordInvoiceRefund` (en-tête `If-Match`, clé d'idempotence).
- [ ] **Step 2: Run** ces tests. Expected : échec.
- [ ] **Step 3: Implement** contrats, vues et contrôleurs, puis régénérer les types (`pnpm --filter @skyrocket/api-client generate`).
- [ ] **Step 4: Run** :
  - `./mvnw -B -pl core-platform test -Dtest='PolicyInvoiceApiTest,PaymentApiTest,PortalApiTest,ContractConformanceTest,PolicyApiTest,PolicyLifecycleApiTest'` ;
  - `cd tools/spectral && npm test` ;
  - `cd frontend && pnpm --filter @skyrocket/api-client test && pnpm --filter @skyrocket/api-client -s check-generated`.
  
  Expected : PASS.
- [ ] **Step 5: Commit** `feat(policy): API des quittances, paiement d'une échéance et remboursement ; client front (3C-T5)`.

### Task 6: Écrans des quittances

**Files:**
- Create: `frontend/apps/mfe-subscription/src/policies/InvoicesSection.tsx` (tableau et actions), `policies/InvoiceActions.tsx` (encaisser, rembourser)
- Modify:
  - `quotes/PaymentPanel.tsx` : son sujet devient un devis ou une quittance ; même formulaire des moyens et même suivi d'une demande en attente.
  - `policies/PolicyPage.tsx`, `policies/PolicyManagement.tsx` : simulations, avec « Remboursement à l'assuré » et le nombre d'échéances annulées.
  - `i18n.ts` (FR et EN) ; `quotes/labels.ts` (tons des états).
  - Portail `apps/mfe-customer-portal` : quittances avec échéance, état, retard, remboursement.
- Test: `policies/invoices.test.tsx` (nouveau), `policy-fixtures.ts`, `quote-payment.test.tsx` (non-régression), portail `contracts.test.tsx`.

**Interfaces:**
- Consumes: tâche 5.

- [ ] **Step 1: Write the failing tests** `invoices.test.tsx` (MSW) :
  - le tableau des quittances d'un contrat trimestriel montre « Payée », « À payer le jj/mm/aaaa », « En retard » (échéance passée), « Annulée » et « À rembourser », chacune avec son montant ;
  - « Encaisser l'échéance 2/4 » ouvre le panneau de paiement de la quittance : espèces, demande `requestPayment` avec `invoiceId`, puis la ligne passe à « Payée » et son PDF est téléchargeable ;
  - « Enregistrer le remboursement » pour `admin` seulement : moyen, référence ; sur 412, relecture et message ;
  - les simulations montrent « Remboursement à l'assuré » et « Échéances annulées : 3 ».
  
  Portail : « Échéance 2/4 à payer avant le … », « En retard », « Remboursement ».
- [ ] **Step 2: Run** `pnpm --filter mfe-subscription test -- invoices` et le test du portail. Expected : échec.
- [ ] **Step 3: Implement.** Garder `quote-payment.test.tsx` vert.
- [ ] **Step 4: Run** `cd frontend && pnpm verify` puis `CHROMIUM_EXECUTABLE=/opt/pw-browsers/chromium pnpm -s budget`. Expected : exit 0.
- [ ] **Step 5: Commit** `feat(subscription): quittances du contrat, encaissement d'une échéance et remboursement (3C-T6)`.

### Task 7: Workflows Arazzo, parcours, ADR et docs

**Files:**
- Create:
  - `contracts/arazzo/quittancement.arazzo.yaml` :
    - `encaisserEcheance` (`UNDERWRITER`, `TENANT_ADMIN` ; risque `high` ; entrées `policyId`, `invoiceId`, `method`, `externalReference`, `payerName`) ;
    - `rembourserAssure` (`TENANT_ADMIN` ; `high` ; `policyId`, `invoiceId`, `method`, `reference`).
  - `backend/core-platform/src/main/resources/db/dev-seed/V2026_12_29_1910__fractionnement_dev.sql` : variable texte facultative `fractionnement` (`ANNUEL` 12/0, `SEMESTRIEL` 6/3, `TRIMESTRIEL` 3/5) et `pricing.instalments` d'Auto Particulier Guinée 0.1, sans toucher aux jeux de tests, comme `V2026_12_24_1400__regles_dev.sql`.
  - `docs/adr/0045-quittancement.md`.
- Modify :
  - `DiscoveryControllerTest` (4 documents) ;
  - `frontend/scripts/e2e-arazzo.mjs` :
    - un troisième contrat `TRIMESTRIEL` dont la première échéance est payée par virement validé ;
    - 4 quittances ;
    - `encaisserEcheance` de l'échéance 2 par virement, validé par `adm` → `PAID` et PDF ;
    - `resilierContrat` aujourd'hui → échéances 3 et 4 `CANCELLED` et remboursement conforme à la simulation ;
    - `rembourserAssure` → `REFUNDED`.
  - Docs :
    - `llms.txt` ;
    - `docs/PLAN-DIRECTEUR.md` 0.33 ;
    - `docs/ETAT-AVANCEMENT.md` (quittancement partiel) ;
    - ADR-0038 (renvoi vers 0045) ;
    - READMEs.

- [ ] **Step 1: Write the failing test** : `DiscoveryControllerTest` attend le document `quittancement` et ses deux workflows (`agentRisk` `high`).
- [ ] **Step 2: Run** `-Dtest=DiscoveryControllerTest`. Expected : échec sur le document absent.
- [ ] **Step 3: Implement** :
  - les workflows (`cd tools/arazzo && npm run -s check && npm test` ; `cd tools/spectral && npm run -s lint:arazzo`) ;
  - la donnée de dev ; vérifier que les parcours existants passent sans saisir `fractionnement` (absent : paiement unique) ;
  - l'ADR, les docs, puis le parcours.
- [ ] **Step 4: Run** sur la pile locale (cœur en profil dev) `cd frontend && pnpm e2e:arazzo`. Expected : toutes les étapes ✔.
- [ ] **Step 5: Commit** `test(e2e): échéances encaissées et remboursement ; ADR-0045 et docs (3C-T7)`.
