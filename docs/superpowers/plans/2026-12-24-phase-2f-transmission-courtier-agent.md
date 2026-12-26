# Phase 2F — Transmission du courtier vers l'agent : plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Le courtier transmet un devis accepté par son client à la corbeille des agents souscripteurs ; un agent le prend en charge (« prêt à émettre »), demande un complément que le courtier fournit, ou le refuse avec un motif ; le courtier suit chaque statut.

**Architecture:** Le module `quote` gagne les états `TRANSFERRED` et `READY_TO_BIND` et une trace `transfer` (jsonb : transmission, échanges de complément, prise en charge ou refus). Chaque action passe par `QuoteService` sous `If-Match`, journalise un fait et ouvre ou ferme une tâche par le port `Tasks` : `QUOTE_TRANSFER` (file `UNDERWRITER`, 72 h) et `QUOTE_COMPLEMENT` (confiée directement au courtier qui a transmis). Le contrat `quote` expose cinq actions ; la souscription montre un panneau « Transmission » ; la corbeille montre les deux nouveaux types de tâche.

**Tech Stack:** Java 25, Spring Boot 4.2, Spring Modulith, Jackson 3, JdbcClient, Flyway, PostgreSQL 18 ; React 19, TanStack Query 5, MSW, vitest, pnpm/nx ; Playwright.

**Spec:** `docs/PLAN-DIRECTEUR.md` §3.2 E (courtier jusqu'à la contractualisation, puis transmission), §5.1 étape 9 « Transmettre (courtier) », §5.2 (états `ACCEPTED → TRANSFERRED → READY_TO_BIND`, `TRANSFERRED → TRANSFERRED` complément, `TRANSFERRED → DECLINED` refus motivé), §5.3 (contenu du dossier, statuts visibles, délai de 72 h, responsabilités tracées), décision n°20 (prise en charge sous 72 h) ; ADR-0016 (corbeille), ADR-0031 (devis), ADR-0034 (acceptation).

## Global Constraints

- Build Maven (`./mvnw`), jamais Gradle. Migrations : `quote` en `V2026_12_24_1720__transmission.sql`, `task` en `V2026_12_24_1730__transmission_devis.sql`.
- États : `TRANSFERRED` et `READY_TO_BIND` s'ajoutent à `quote_status_check` et à `QuoteStatus` (après `ACCEPTED`). Une ligne `TRANSFERRED` ou `READY_TO_BIND` porte `acceptance` et `transfer` (contrainte). Ces deux états n'expirent pas à la date de validité (l'émission, incrément suivant, re-vérifie le prix).
- Transitions et rôles (rôle manquant : 403 `FORBIDDEN` ; état refusé : 409 du même code que les autres changements d'état refusés) :
  - `transfer` : `BROKER`, devis `ACCEPTED` (effectif, donc non expiré) → `TRANSFERRED` ; message facultatif ≤ 1000 caractères ; ouvre `QUOTE_TRANSFER` (file `UNDERWRITER`, l'auteur exclu, lien `/souscription/devis/{id}`).
  - `requestComplement` : `UNDERWRITER`, `TRANSFERRED` sans complément en attente ; message obligatoire ≤ 1000 ; ouvre `QUOTE_COMPLEMENT` confiée à l'auteur de la transmission.
  - `sendComplement` : `BROKER`, `TRANSFERRED` avec complément en attente ; message obligatoire ≤ 1000 ; ferme `QUOTE_COMPLEMENT` (`PROVIDED`).
  - `claimTransfer` : `UNDERWRITER`, `TRANSFERRED` sans complément en attente → `READY_TO_BIND` ; ferme `QUOTE_TRANSFER` (`CLAIMED`).
  - `rejectTransfer` : `UNDERWRITER`, `TRANSFERRED` → `DECLINED` ; motif obligatoire ≤ 1000 ; ferme `QUOTE_TRANSFER` (`REJECTED`) et `QUOTE_COMPLEMENT` (`WITHDRAWN`). Un devis refusé à la transmission n'a plus aucune action.
- Chaque action change la version (ETag) et journalise : `quote.transferred` {comment}, `quote.complement_requested` {message}, `quote.complement_provided` {message}, `quote.transfer_claimed`, `quote.transfer_rejected` {reason}.
- Trace `transfer` : `transferredAt`, `transferredBy`, `comment`, `exchanges` (liste ordonnée de {`kind` : `REQUEST` ou `RESPONSE`, `at`, `by`, `message`}), `claimedAt`, `claimedBy`, `rejectedAt`, `rejectedBy`, `reason`. Complément en attente ⇔ dernier échange de type `REQUEST`.
- Tâches : `QUOTE_TRANSFER` 72 h (décision n°20), action « prendre en charge, demander un complément ou refuser le dossier transmis dans la souscription » ; `QUOTE_COMPLEMENT` 72 h, action « fournir le complément demandé dans la souscription ». `OpenTask` gagne `assignee` (tâche sans file confiée à une personne) ; l'ancien constructeur reste.
- Liste des devis : filtres `TRANSFERRED` (« Transmis ») et `READY_TO_BIND` (« Prêt à émettre ») ; le résumé porte `complementRequested: true` quand un complément attend, affiché « Complément demandé ».
- Libellés en français et en anglais. Prochain ADR : 0035.

## Review Focus

1. Un agent ne transmet pas, un courtier ne prend pas en charge et ne refuse pas ; le courtier qui transmet n'est pas proposé sur la tâche `QUOTE_TRANSFER`.
2. Prise en charge ou nouvelle demande pendant qu'un complément attend : 409 ; refus possible même alors, et il retire la tâche du courtier.
3. Deux agents prennent en charge le même dossier avec le même ETag : un seul réussit (412 pour l'autre), une seule fermeture de tâche.
4. Transmettre un devis accepté dont la validité est passée : 409 (état effectif `EXPIRED`).
5. Les tâches naissent et se ferment dans la transaction de l'action : une action refusée ne laisse ni tâche ouverte ni fait journalisé.

---

### Task 1: Transmission dans le module `quote` et types de tâche

**Files:**
- Create : `backend/core-platform/src/main/resources/db/migration/quote/V2026_12_24_1720__transmission.sql`, `db/migration/task/V2026_12_24_1730__transmission_devis.sql`, `src/test/java/com/skyrocket/core/quote/QuoteTransferTest.java`
- Modify : `quote/{Quote,QuoteStatus,QuoteRepository,QuoteService}.java`, `task/{TaskKind,OpenTask,TaskService,TaskRepository}.java` si besoin, `QuoteRepositoryTest`, `TaskServiceTest`

**Interfaces:**
- Produces : `QuoteService.transfer(Actor, UUID, String comment, LongConsumer)`, `requestComplement(Actor, UUID, String message, LongConsumer)`, `sendComplement(Actor, UUID, String message, LongConsumer)`, `claimTransfer(Actor, UUID, LongConsumer)`, `rejectTransfer(Actor, UUID, String reason, LongConsumer)` → `Quote` ; `Quote.Transfer` (record ci-dessus) avec `complementRequested()` ; actions `transfer`, `requestComplement`, `sendComplement`, `claimTransfer`, `rejectTransfer` dans `allowedActions` selon l'état et les rôles de l'appelant ; `OpenTask(kind, title, subjectType, subjectId, subjectLabel, link, queue, assignee, excludedSubjects, excludedUsernames)`.

- [ ] **Step 1:** tests `QuoteTransferTest` : `le_courtier_transmet_un_devis_accepte_a_la_corbeille_des_agents`, `un_agent_ne_transmet_pas`, `un_devis_expire_ne_se_transmet_pas`, `l_agent_demande_un_complement_que_le_courtier_fournit`, `pas_de_prise_en_charge_pendant_un_complement`, `l_agent_prend_en_charge_le_dossier`, `le_refus_motive_ferme_les_taches_et_retire_les_actions`, `deux_prises_en_charge_simultanees_une_seule_reussit`, `un_devis_transmis_n_expire_pas` ; `QuoteRepositoryTest.la_transmission_se_relit` ; `TaskServiceTest.une_tache_confiee_a_une_personne_n_a_pas_de_file`.
- [ ] **Step 2:** échec attendu (symboles manquants).
- [ ] **Step 3:** implémentation (migrations, modèle, dépôt, service, tâches).
- [ ] **Step 4:** `./mvnw -B -q -pl core-platform test -Dtest='Quote*Test,Task*Test,ModularityTest'` : succès.
- [ ] **Step 5:** commit `feat(quote): transmission du courtier vers l'agent, complément, prise en charge et refus`.

### Task 2: Contrat et API de la transmission ; client front

**Files:**
- Modify : `contracts/openapi/quote.yaml`, `contracts/openapi/task.yaml` (types `QUOTE_TRANSFER`, `QUOTE_COMPLEMENT`), `quote/{QuoteController,QuoteViews}.java`, `frontend/packages/api-client/src/{client,types,index,testing}.ts`, `client.test.ts`
- Test : `quote/QuoteTransferApiTest.java`, `ContractConformanceTest`, `client.test.ts`

**Interfaces:**
- `POST /api/v1/quotes/{id}/transfer` (`transferQuote`, `{comment?}`, risque `high`), `POST …/complement-request` (`requestQuoteComplement`, `{message}`, `low`), `POST …/complement` (`sendQuoteComplement`, `{message}`, `low`), `POST …/transfer-claim` (`claimQuoteTransfer`, sans corps, `high`), `POST …/transfer-rejection` (`rejectQuoteTransfer`, `{reason}`, `high`) ; tous sous `If-Match` et `Idempotency-Key`, réponse `Quote` + `ETag`.
- `Quote.transfer` (schéma `QuoteTransfer`, échanges `QuoteTransferExchange`), liens `transfer`, `requestComplement`, `sendComplement`, `claimTransfer`, `rejectTransfer` ; `QuoteStatus` + `TRANSFERRED`, `READY_TO_BIND` ; `QuoteSummary.complementRequested`.
- Client : `transferQuote(id, etag, comment?)`, `requestQuoteComplement(id, etag, message)`, `sendQuoteComplement(id, etag, message)`, `claimQuoteTransfer(id, etag)`, `rejectQuoteTransfer(id, etag, reason)` → `QuoteWithEtag` ; types `QuoteTransfer`, `QuoteTransferExchange`.

- [ ] **Step 1:** tests `QuoteTransferApiTest` : `le_dossier_va_du_courtier_a_l_agent_et_revient_pret_a_emettre`, `un_motif_vide_rend_400_sous_reason`, `le_resume_signale_le_complement_demande` ; `client.test.ts` : `transmet_complete_et_prend_en_charge_un_devis`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** implémentation ; `pnpm -s generate`.
- [ ] **Step 4:** tests backend ciblés, Spectral, `check-generated`, `typecheck`, `vitest` : succès.
- [ ] **Step 5:** commit `feat(quote): contrat et API de la transmission ; client front`.

### Task 3: Souscription et corbeille : panneau « Transmission »

**Files:**
- Create : `frontend/apps/mfe-subscription/src/quotes/TransferPanel.tsx`, `src/quotes/quote-transfer.test.tsx`
- Modify : `src/quotes/{QuotePage,QuoteListPage,QuoteTable,labels,fixtures}.ts|tsx`, `src/i18n.ts`, `src/subscription.css`, `frontend/apps/mfe-tasks/src/i18n.ts`

**Interfaces:**
- `TransferPanel` (section « Transmission ») :
  - devis `ACCEPTED` avec `transfer` : champ « Message pour l'agent » (facultatif) et bouton « Transmettre à un agent » ;
  - devis `TRANSFERRED` : « Transmis le … par … » et le message ; échanges dans l'ordre (« Complément demandé par … le … », « Complément fourni par … le … ») ;
  - agent : boutons « Prendre en charge », « Demander un complément » (message obligatoire), « Refuser le dossier » (motif obligatoire, sous le champ) ;
  - courtier, complément en attente : champ « Complément » et bouton « Envoyer le complément » ;
  - `READY_TO_BIND` : « Pris en charge le … par … » ; refus : « Refusé le … par … : motif ».
- États : `TRANSFERRED` « Transmis » / « Transferred », `READY_TO_BIND` « Prêt à émettre » / « Ready to bind » ; liste : « Complément demandé » quand `complementRequested`. Corbeille : `QUOTE_TRANSFER` « Dossier transmis » / « Transferred file », `QUOTE_COMPLEMENT` « Complément demandé » / « Complement requested ».

- [ ] **Step 1:** tests `quote-transfer.test.tsx` : `le_courtier_transmet_le_devis_accepte`, `l_agent_prend_en_charge_le_dossier`, `l_agent_demande_un_complement_et_le_courtier_le_fournit`, `refuser_exige_un_motif`, `un_dossier_refuse_montre_le_motif` ; liste : `la_liste_signale_le_complement_demande`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** implémentation.
- [ ] **Step 4:** `pnpm verify`, budget : succès.
- [ ] **Step 5:** commit `feat(souscription): transmission du courtier vers l'agent`.

### Task 4: Parcours, ADR-0035, documentation

**Files:**
- Create : `docs/adr/0035-transmission-courtier-agent.md`
- Modify : `frontend/scripts/e2e-subscription.mjs`, `docs/adr/README.md`, `docs/PLAN-DIRECTEUR.md` (0.19), `docs/ETAT-AVANCEMENT.md`

**Interfaces:**
- Parcours de la souscription, à la fin : le courtier établit un devis pour le client, le fait accepter par code, le transmet avec un message ; l'agent trouve « Dossier transmis » dans sa corbeille, demande un complément ; le courtier voit « Complément demandé » et le fournit ; l'agent prend en charge ; le courtier voit « Prêt à émettre ».
- ADR-0035 : états et trace, corbeille d'agence, tâches et délais, responsabilités tracées ; reportés : choix d'un agent nommé et routage automatique (convention de distribution), relance à mi-délai et escalade au superviseur, périmètre par organisation, pièces, mandat et preuve de paiement dans le dossier, rémunération ; options écartées.

- [ ] **Step 1:** parcours écrit ; exécution sur la pile locale remise à zéro (quatre parcours).
- [ ] **Step 2:** ADR, index, plan directeur 0.19, état d'avancement (phase 2 : 6 livrables sur 14), site de la documentation.
- [ ] **Step 3:** commit `test(e2e): transmission du courtier vers l'agent ; docs: ADR-0035`.

## Closing checks

- `cd backend && ./mvnw -B -q verify` : succès.
- `cd tools/spectral && npm run -s lint && npm test` : aucun constat.
- `cd frontend/packages/api-client && pnpm -s check-generated` : « Types d'API à jour. »
- `cd frontend && pnpm verify` puis `CHROMIUM_EXECUTABLE=/opt/pw-browsers/chromium pnpm budget` : succès.
- `cd tools/docs-site && npm run -s build` : succès.
