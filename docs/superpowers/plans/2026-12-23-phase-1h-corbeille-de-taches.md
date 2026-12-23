# Phase 1H — Corbeille de tâches : plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Donner à chaque collaborateur une corbeille des tâches qui l'attendent. Les tâches naissent du circuit de visas (revue juridique, visa du porteur, publication, reprise après corrections) et des délégations à approuver. Elles sont rangées dans des files par rôle, portent une échéance, se prennent et se rendent, et se ferment d'elles-mêmes quand l'action attendue est faite. L'administrateur peut aussi confier une tâche libre.

**Architecture:**
- **Module.** Nouveau module `task` (paquet `com.skyrocket.core.task`, schéma `task`, table `task.task` sous RLS par locataire). Il ne dépend d'aucun autre module métier.
- **Port public.** Les modules qui créent des tâches appellent le port public `Tasks` (`open`, `closeFor`) dans leur propre transaction. Une tâche naît donc si et seulement si la transition qui la crée est validée. Il n'y a ni événement ni boîte d'envoi tant que l'ADR-0015 n'est pas mise en œuvre.
- **Files et séparation des tâches.** Une tâche appartient à une file, c'est-à-dire à un rôle, et peut être attribuée à un utilisateur. Elle porte la liste des sujets (`sub`) et des identifiants exclus par la séparation des tâches : la corbeille ne la montre pas à ces personnes. L'action elle-même reste autorisée par le module qui la porte.
- **Échéances.** L'échéance vaut la date de création plus un délai par type, configuré en heures calendaires (le choix entre heures ouvrées et calendaires est le point §17.2 n°7, encore ouvert). Le retard est calculé à la lecture.
- **Interface.** Nouveau microfrontend `mfe-tasks`, monté par le shell sous `/taches` et ouvert à tous les rôles internes. Le shell gagne l'entrée « Tâches » et son compteur, lu par un simple `fetch` du résumé, sans client d'API.

**Tech Stack:**
- Back : Java 25, Spring Boot 4.2, JdbcClient, Flyway, PostgreSQL 18 (RLS), Spring Modulith.
- Front : React 19, TanStack Query 5, Module Federation 2, Rsbuild, MSW, Vitest, Playwright.

**Spec:** `docs/PLAN-DIRECTEUR.md` :
- §4.4 : une tâche est créée pour la DJ à la soumission ;
- §8.2 : module `task`, avec ses corbeilles, tâches humaines, délais et escalades ;
- §9.11 : `GET /api/v1/tasks?assignee=me` et `POST /api/v1/tasks/{id}/complete` ;
- §15.2 : corbeille de tâches de la phase 1 ;
- §17.1 n°20 : niveaux de service ;
- §17.2 n°7 : décompte des délais ;
- ADR-0016 (moteur de tâches interne plutôt qu'un BPMN au P0), à rédiger.

## Global Constraints

- Maven, pas Gradle ; Java 25 ; Jackson 3 (`tools.jackson.*`).
- Contract-first. Nouveau contrat `contracts/openapi/task.yaml`, conforme aux règles Spectral :
  - verbes d'`operationId` autorisés ; description d'au moins 80 caractères ; `x-agent-risk` ;
  - `Idempotency-Key` sur les `POST` ;
  - curseur et limite sur les listes.
- La méthode Java porte le nom de l'`operationId`. Un composant qui porte le nom d'un composant d'un autre contrat lui est identique à l'octet près.
- Erreurs en RFC 9457, en français et en anglais. Les pointeurs suivent la convention en place, sans préfixe `/body` : `/title`, `/queue`, `/assignee`.
- Un locataire ne voit jamais les tâches d'un autre. Toute création, prise, remise, fin ou annulation est journalisée (`task.created`, `task.claimed`, `task.released`, `task.completed`, `task.cancelled`).
- Écrans en français et en anglais ; rôles ARIA et noms accessibles comme dans l'administration.
- Budgets : 150 Ko gzip pour le shell, 250 Ko pour chaque microfrontend.

## Review Focus

1. Celui qui a soumis une version ouvre sa corbeille : la revue juridique n'y figure pas. S'il la demande par son identifiant, la prise est refusée (403 `SEPARATION_OF_DUTIES`).
2. Deux personnes prennent la même tâche en même temps : une seule réussit, l'autre reçoit 409.
3. Une tâche du circuit (revue juridique) ne se termine pas par `complete` : 409, avec l'action à faire dans l'atelier. Elle se ferme quand la DJ vise ou demande des corrections.
4. Une transition refusée par l'atelier (412, 409) ne crée ni ne ferme aucune tâche : même transaction.
5. Un utilisateur d'un autre locataire demande une tâche par son identifiant : 404.

---

### Task 1: Schéma `task`, dépôt, port `Tasks` et service

**Files:**
- Create :
  - `backend/core-platform/src/main/resources/db/migration/task/V2026_12_23_1300__taches.sql`
  - dans `backend/core-platform/src/main/java/com/skyrocket/core/task/` : `package-info.java`, `Tasks.java` (port public), `OpenTask.java`, `TaskKind.java`, `TaskStatus.java`, `Task.java`, `TaskRepository.java`, `TaskService.java`, `TaskProperties.java`
- Modify : `application.yml` (dossier Flyway `task`, délais `skyrocket.tasks.due-hours`)
- Test : `backend/core-platform/src/test/java/com/skyrocket/core/task/TaskServiceTest.java`

**Interfaces:**
- Produces :
  - `TaskKind` = `PRODUCT_LEGAL_REVIEW`, `PRODUCT_CARRIER_REVIEW`, `PRODUCT_PUBLICATION`, `PRODUCT_REWORK`, `DELEGATION_APPROVAL`, `MANUAL`. `boolean manual()` est vrai pour `MANUAL` seulement.
  - `OpenTask(TaskKind kind, LocalizedMessage title, String subjectType, UUID subjectId, String subjectLabel, String link, String queue, Set<String> excludedSubjects, Set<String> excludedUsernames)`.
  - `Tasks` :
    - `UUID open(OpenTask task, Actor actor)` : échéance selon le type, journalisé ;
    - `void closeFor(String subjectType, UUID subjectId, Set<TaskKind> kinds, String outcome, Actor actor)` : ferme les tâches ouvertes de ce sujet et de ces types (`COMPLETED`, avec l'issue) ; journalisé.
  - `Task(UUID id, TaskKind kind, LocalizedMessage title, String description, String subjectType, UUID subjectId, String subjectLabel, String link, String queue, String assignee, TaskStatus status, String outcome, Instant createdAt, String createdBy, Instant dueAt, Instant completedAt, String completedBy, long version)`, avec `boolean overdue(Instant now)`.
  - `TaskService` :
    - `inbox(Actor, Scope scope, TaskStatus status)`. Pour `MINE` : les tâches attribuées à l'appelant, plus les tâches non attribuées des files de ses rôles dont il n'est pas exclu. `ALL` est réservé à `TENANT_ADMIN`. Tri par échéance croissante ;
    - `summary(Actor)` : nombre de tâches ouvertes, en retard, attribuées à l'appelant ;
    - `find(Actor, UUID)` ;
    - `claim(Actor, UUID)` ; `release(Actor, UUID)` ; `complete(Actor, UUID, String comment)` ;
    - `create(Actor, CreateTaskRequest(title, description, queue, assignee, dueAt))`.
- Délais par défaut, en heures calendaires : revue juridique 120, visa du porteur 120, publication 48, reprise 120, approbation de délégation 48, tâche libre 72 sauf `dueAt` fourni.

- [ ] **Step 1:** tests (Testcontainers) :
  - `ouvrir_une_tache_fixe_l_echeance_selon_le_type_et_l_ecrit_au_journal` ;
  - `la_corbeille_montre_mes_taches_et_celles_de_mes_files_sauf_exclusion` ;
  - `prendre_une_tache_deja_prise_rend_409` ;
  - `un_exclu_ne_peut_pas_prendre_la_tache` (403 `SEPARATION_OF_DUTIES`) ;
  - `une_tache_du_circuit_ne_se_termine_pas_a_la_main` (409 `INVALID_STATE_TRANSITION`, message qui nomme l'action) ;
  - `fermer_pour_un_sujet_ferme_les_taches_ouvertes_de_ces_types` ;
  - `le_resume_compte_ouvertes_en_retard_et_attribuees` ;
  - `un_autre_locataire_ne_voit_pas_la_tache` (404) ;
  - `une_tache_libre_se_cree_pour_une_file_ou_une_personne_et_se_termine_avec_un_commentaire`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** migration (RLS et droits du rôle applicatif, comme `org`), dépôt, service et port. La prise se fait par un `update … where assignee is null and status = 'OPEN' and version = :v`.
- [ ] **Step 4:** succès attendu ; `ModularityTest` vert.
- [ ] **Step 5:** commit `feat(task): corbeille de tâches, files par rôle et échéances`.

### Task 2: Tâches du circuit de visas et des délégations

**Files:**
- Modify : `product/studio/ProductStudioService.java` (après chaque transition, dans la même transaction), `org/DelegationService.java` (proposition et décision)
- Create : `product/studio/StudioTasks.java` (traduction d'une transition en tâches)
- Test : `product/studio/StudioTasksTest.java`, `org/DelegationTasksTest.java`

**Interfaces:**
- Consumes : `Tasks`, `OpenTask`, `TaskKind` (Task 1).
- Règles :
  - `SUBMIT` : ferme `PRODUCT_REWORK` et ouvre `PRODUCT_LEGAL_REVIEW` pour la file `LEGAL_REVIEWER`, en excluant l'auteur et le soumissionnaire ;
  - `APPROVE_LEGAL` : ferme la revue (`APPROVED`), puis ouvre `PRODUCT_CARRIER_REVIEW` (`RISK_CARRIER`, qui exclut l'auteur, le soumissionnaire et le juriste) si le porteur est un tiers, sinon `PRODUCT_PUBLICATION` (`TENANT_ADMIN`, qui exclut les auteurs des visas) ;
  - `REQUEST_LEGAL_CHANGES`, `REQUEST_CARRIER_CHANGES` : ferment la revue en cours (`CHANGES_REQUESTED`) et ouvrent `PRODUCT_REWORK` (`PRODUCT_DESIGNER`) ;
  - `REJECT` : ferme la revue (`REJECTED`) ;
  - `APPROVE_CARRIER` : ferme le visa du porteur (`APPROVED`) et ouvre `PRODUCT_PUBLICATION` ;
  - `PUBLISH` : ferme la publication (`PUBLISHED`).
- Titres : « Revue juridique de {libellé} », « Visa du porteur pour {libellé} », « Publier {libellé} », « Corriger {libellé} », « Approuver la délégation de {titulaire} ». Liens : `/produits/atelier/{code}/{version}`, `/administration/delegations?type={type}&holder={titulaire}`.
- Délégations : la proposition ouvre `DELEGATION_APPROVAL` (`TENANT_ADMIN`, qui exclut le proposant par son identifiant) ; la décision la ferme (`APPROVED` ou `REJECTED`).

- [ ] **Step 1:** tests :
  - `soumettre_ouvre_la_revue_juridique_sans_l_auteur` ;
  - `le_visa_juridique_ouvre_le_visa_du_porteur_tiers_ou_la_publication` ;
  - `une_demande_de_corrections_ouvre_la_reprise_et_la_soumission_la_ferme` ;
  - `publier_ferme_la_derniere_tache` ;
  - `une_transition_refusee_ne_touche_pas_aux_taches` ;
  - `proposer_une_delegation_ouvre_son_approbation_pour_les_autres_administrateurs` ;
  - `decider_ferme_l_approbation`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** branchement.
- [ ] **Step 4:** succès attendu, `ModularityTest` vert, suite du backend verte.
- [ ] **Step 5:** commit `feat(task): tâches du circuit de visas et des délégations`.

### Task 3: Contrat et API des tâches

**Files:**
- Create : `contracts/openapi/task.yaml`, `task/TaskController.java`
- Test : `task/TaskApiTest.java` ; le contrôle de conformité au contrat découvre `task.yaml`.

**Interfaces:**
- Opérations :
  - `listTasks` : `GET /api/v1/tasks?assignee=me|unassigned|any&status=OPEN|COMPLETED&cursor&limit`. `me` rend les tâches attribuées à l'appelant ; `unassigned` les tâches à prendre de ses files ; `any` réunit les deux pour l'appelant, ou toutes les tâches si l'appelant est `TENANT_ADMIN`. `any` est la valeur par défaut ;
  - `getTaskSummary` : `GET /api/v1/tasks/summary` ;
  - `getTask` ;
  - `createTask` (`POST`, 201, `Location`) ;
  - `claimTask`, `releaseTask`, `completeTask` (`POST …/{id}/claim|release|complete`).
- Représentation `Task` :
  - `id`, `kind`, `title`, `description`, `subject` (`type`, `id`, `label`), `link`, `queue`, `assignee`, `status`, `outcome` ;
  - `createdAt`, `createdBy`, `dueAt`, `overdue`, `completedAt`, `completedBy` ;
  - `_links` : `self`, plus `claim`, `release` et `complete` quand l'appelant peut les exécuter.
- `createTask` est réservé à `TENANT_ADMIN`.

- [ ] **Step 1:** tests :
  - `ma_corbeille_par_defaut_reunit_mes_taches_et_celles_a_prendre` ;
  - `les_liens_annoncent_les_actions_possibles` ;
  - `prendre_puis_rendre` ;
  - `creer_une_tache_libre_rend_201` ;
  - `une_demande_mal_formee_signale_chaque_champ` ;
  - `seul_l_administrateur_voit_toutes_les_taches` ;
  - `le_resume_alimente_le_compteur`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** contrat et contrôleur ; Spectral sans alerte.
- [ ] **Step 4:** succès attendu.
- [ ] **Step 5:** commit `feat(task): API des tâches`.

### Task 4: Client API

**Files:**
- Modify : `frontend/packages/api-client` (`src/generated/task.ts` généré, `types.ts`, `client.ts`, `index.ts`, `client.test.ts`)

**Interfaces:**
- `listTasks({ assignee?, status? }, page?)`, `getTaskSummary()`, `getTask(id)`, `createTask(req, key?)`, `claimTask(id, key?)`, `releaseTask(id, key?)`, `completeTask(id, comment?, key?)`.
- Types : `Task`, `TaskPage`, `TaskSummary`, `TaskKind`, `CreateTaskRequest`.

- [ ] **Step 1:** tests (`describe('tâches')`) : paramètres de la liste, clé d'idempotence des `POST`, corps de `completeTask`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** génération et méthodes ; `check-generated` à jour.
- [ ] **Step 4:** succès attendu.
- [ ] **Step 5:** commit `feat(api-client): tâches`.

### Task 5: Microfrontend `mfe-tasks` et entrée du shell

**Files:**
- Create : `frontend/apps/mfe-tasks/`, sur le modèle de `mfe-admin` : `package.json`, `rsbuild.config.ts` (port 3003, nom `mfe_tasks`), `tsconfig.json`, `vitest.config.ts`, `src/App.tsx`, `src/api.tsx`, `src/i18n.ts`, `src/tasks.css`, `src/InboxPage.tsx`, `src/TaskActions.tsx`, `src/NewTaskForm.tsx`, `src/inbox.test.tsx`
- Modify :
  - shell : `navigation.ts` (module `tasks`, `/taches`, tous les rôles internes), `remotes.ts`, `federated-remotes.ts`, `rsbuild.config.ts`, `i18n.ts`, `Layout.tsx` (compteur), tests ;
  - `frontend/scripts/browser-support.mjs`, `check-bundle-budget.mjs`, `check-remote-recovery.mjs` si elle liste les distants ;
  - `.github/workflows/ci.yml` (build).

**Interfaces:**
- Corbeille :
  - onglets « À traiter » (`assignee=any`, `OPEN`) et « Terminées » (`status=COMPLETED`), plus « Toutes » pour `TENANT_ADMIN` ;
  - tableau : titre (lien vers `link`), objet, file (libellé du rôle), échéance (date, avec la pastille « En retard »), attribuée à, actions ;
  - actions « Prendre », « Rendre » et « Terminer » (tâche libre, commentaire facultatif), selon les `_links`. Après chaque action, la liste et le compteur sont relus ;
  - « Nouvelle tâche » pour `TENANT_ADMIN` : titre, description, file ou personne, échéance.
- Shell : l'entrée « Tâches » affiche « Tâches (n) », où n = ouvertes pour moi (`summary.open`). Le compteur est relu toutes les 60 s et à chaque navigation, avec le jeton de la session. Si le compteur échoue, l'entrée reste sans nombre.

- [ ] **Step 1:** tests (MSW) :
  - `la_corbeille_liste_les_taches_par_echeance_avec_le_retard` ;
  - `prendre_une_tache_l_attribue_et_relit_la_liste` ;
  - `terminer_une_tache_libre_envoie_le_commentaire` ;
  - `une_tache_du_circuit_renvoie_vers_l_atelier_sans_bouton_terminer` ;
  - `l_administrateur_cree_une_tache_pour_une_file` ;
  - `les_terminees_montrent_l_issue`.
  - Shell :
    - `l_entree_taches_affiche_le_nombre_de_taches_ouvertes` ;
    - `le_compteur_en_echec_laisse_l_entree_sans_nombre` ;
    - `taches_est_ouvert_a_tous_les_roles_internes`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** microfrontend, câblage du shell, des scripts et de la CI.
- [ ] **Step 4:** `pnpm verify` et `pnpm budget`, en succès.
- [ ] **Step 5:** commit `feat(mfe-tasks): corbeille de tâches et compteur du shell`.

### Task 6: Parcours, ADR-0016 et documentation

**Files:**
- Modify :
  - `frontend/scripts/e2e-product-circuit.mjs` : étapes de la corbeille ;
  - `frontend/scripts/e2e-organization.mjs` : la délégation proposée apparaît chez `adm2` ;
  - les deux scripts servent aussi `mfe-tasks`.
- Create : `docs/adr/0016-moteur-de-taches-interne.md`
- Modify : `docs/adr/README.md`, `docs/PLAN-DIRECTEUR.md` (0.12), `docs/ETAT-AVANCEMENT.md`, `frontend/README.md`

**Parcours :**
1. Circuit : après la soumission de `dt`, `dj` ouvre « Tâches ». Il y trouve « Revue juridique de … » avec son échéance, et le lien ouvre la version. Après son visa, la tâche n'est plus « À traiter ».
2. `dt` ne voit pas la revue juridique dans sa corbeille.
3. Après la publication par `adm`, plus aucune tâche de cette version n'est ouverte.
4. Organisation : après la proposition de `adm`, `adm2` trouve « Approuver la délégation de agent.matoto » dans sa corbeille ; le lien ouvre les délégations.

- [ ] **Step 1:** scripts et ADR-0016 :
  - moteur interne plutôt que BPMN au P0 ;
  - port appelé dans la transaction ;
  - files par rôle et exclusions ;
  - délais en heures calendaires configurables ;
  - retard calculé à la lecture ;
  - reportés : escalades et relances planifiées (ShedLock), notifications (module `notification`), réattribution par un responsable, heures ouvrées (§17.2 n°7).
- [ ] **Step 2:** lancer la pile complète ; `pnpm e2e:organization`, `pnpm e2e:circuit` et `pnpm e2e:referentials` affichent chacun ✔ partout.
- [ ] **Step 3:** documentation.
- [ ] **Step 4:** commit `test(e2e): corbeille dans les parcours ; docs: ADR-0016`.

## Closing checks

- `cd backend && ./mvnw -B -q verify` : succès, aucun test en échec.
- `cd tools/spectral && npm run -s lint && npm test` : aucune alerte.
- `cd frontend/packages/api-client && pnpm -s check-generated` : « Types d'API à jour. »
- `cd frontend && pnpm verify && CHROMIUM_EXECUTABLE=/opt/pw-browsers/chromium pnpm budget` : succès, budgets tenus.
- `cd tools/docs-site && npm run -s build` : succès.
