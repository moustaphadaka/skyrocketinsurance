# Phase 2A — Clients et KYC : plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Première étape du parcours de souscription (§5.1, étape 1). L'agent souscripteur ou le courtier :
- retrouve un client par son téléphone, son numéro de pièce ou son nom, même mal orthographié ;
- crée une personne physique ou morale, avec ses identifiants, ses contacts, son adresse et ses consentements ;
- est averti quand le client ressemble à un client existant ;
- consulte et modifie la fiche du client ;
- recueille ou retire un consentement daté ;
- voit le niveau de KYC atteint.

**Architecture:**
- **Module.** Nouveau module `party` (paquet `com.skyrocket.core.party`, schéma `party`, RLS par locataire). Il ne dépend d'aucun autre module métier, sauf du journal d'audit.
- **Tables.** `party.party` porte la personne ou l'organisation (colonnes propres à chaque nature, contrainte de cohérence) et son adresse unique. `party.identifier`, `party.contact` et `party.consent` sont ses tables filles. Les consentements ne s'écrivent qu'en ajout : le dernier par finalité fait foi.
- **Recherche.** Extensions `pg_trgm`, `unaccent` et `fuzzystrmatch` (§8.6). Le nom est replié (minuscules, sans accents, espaces réduits) dans `search_name`, sous index trigramme. Ses mots donnent des clés phonétiques `dmetaphone` dans `phonetic`, sous index GIN. Un téléphone ou un identifiant exact passe avant un nom approché.
- **Doublons.** `POST /parties/duplicate-checks` rend les clients qui ressemblent à celui qu'on va créer. La création refuse (409 `PARTY_DUPLICATE_SUSPECTED`) tant que chaque candidat n'est pas reconnu dans `acknowledgedDuplicates`. Un identifiant déjà porté est toujours refusé (409 `RESOURCE_ALREADY_EXISTS`).
- **KYC.** Le niveau est calculé, jamais saisi :
  - `NONE` : nom seul ;
  - `BASIC` : nom et téléphone ;
  - `IDENTIFIED` : plus une pièce d'identité (CNI, passeport ou permis pour une personne ; RCCM ou NIF pour une organisation) en cours de validité ;
  - `VERIFIED` viendra avec la validation des pièces (2I).
- **Interface.** Nouveau microfrontend `mfe-subscription` (§8.5), monté par le shell sous `/souscription`, pour `UNDERWRITER`, `BROKER` et `TENANT_ADMIN`. Il offre la recherche, la création avec l'alerte de doublon, la fiche et sa modification, et les consentements.

**Tech Stack:**
- Back : Java 25, Spring Boot 4.2, JdbcClient, Flyway, PostgreSQL 18 (RLS, `pg_trgm`, `unaccent`, `fuzzystrmatch`), Spring Modulith.
- Front : React 19, TanStack Query 5, Module Federation 2, Rsbuild, MSW, Vitest, Playwright.

**Spec:** `docs/PLAN-DIRECTEUR.md` :
- §5.1, étape 1 : recherche approximative et phonétique, alerte de doublon, consentements, niveau de KYC ;
- §8.2 : module `party` ;
- §8.5 : `mfe-subscription` ;
- §8.6 : extensions de recherche, numéros E.164 ;
- §9.11 : `POST /api/v1/parties`, `POST /api/v1/parties/search`, `GET /api/v1/parties/{id}`, `POST /api/v1/parties/{id}/consents` ;
- §10.2 : partie polymorphe, identifiants multiples, contacts E.164, adresse souple, consentements datés ;
- R9 du §1.2 : KYC proportionné.

## Global Constraints

- Maven, pas Gradle ; Java 25 ; Jackson 3 (`tools.jackson.*`).
- Contract-first. Nouveau contrat `contracts/openapi/party.yaml`, conforme aux règles Spectral :
  - verbes d'`operationId` autorisés ; description d'au moins 80 caractères ; `x-agent-risk` ;
  - `Idempotency-Key` sur les `POST`.
- La méthode Java porte le nom de l'`operationId`. Un composant qui porte le nom d'un composant d'un autre contrat lui est identique à l'octet près.
- Erreurs en RFC 9457, en français et en anglais. Les pointeurs n'ont pas de préfixe `/body` : `/person/lastName`, `/contacts/0/value`, `/identifiers/1/value`.
- Un locataire ne voit jamais les clients d'un autre (RLS et test d'isolation).
- Toute création, modification ou prise de consentement est journalisée : `party.created`, `party.updated`, `party.consent_recorded`. La création dont un doublon a été reconnu garde les candidats écartés dans le journal.
- Téléphones en E.164 : `+` suivi de 8 à 15 chiffres. Un numéro guinéen saisi sans indicatif (9 chiffres commençant par 6) reçoit `+224`.
- Écrans en français et en anglais ; rôles ARIA et noms accessibles ; budgets de 150 Ko gzip pour le shell et de 250 Ko pour chaque microfrontend.

## Review Focus

1. « Mamadou Dialo » retrouve « Mamadou DIALLO » ; « Mamadu Bah » retrouve « Mamadou Bah ». Un téléphone saisi `622 12 34 56` retrouve `+224622123456`.
2. Créer un second client au même téléphone sans le reconnaître : 409 `PARTY_DUPLICATE_SUSPECTED`, et rien n'est créé. Le reconnaître : création, et le journal garde le candidat écarté.
3. Un identifiant (type, pays, valeur) déjà porté par un autre client : 409 `RESOURCE_ALREADY_EXISTS`, même avec la reconnaissance des doublons ; la casse et les espaces de la valeur sont ignorés.
4. Retirer un consentement ajoute une ligne. La fiche montre le dernier état par finalité et l'historique ; aucune ligne n'est modifiée ni supprimée.
5. `PRODUCT_DESIGNER` ou `CLAIMS_HANDLER` qui cherche ou crée un client : 403. Un autre locataire qui lit un client par son identifiant : 404.

---

### Task 1: Schéma `party`, normalisation et recherche

**Files:**
- Create :
  - `backend/core-platform/src/main/resources/db/migration/party/V2026_12_24_1000__clients.sql`
  - dans `backend/core-platform/src/main/java/com/skyrocket/core/party/` : `package-info.java`, `PartyKind.java`, `Party.java`, `PartyIdentifier.java`, `PartyContact.java`, `Consent.java`, `KycLevel.java`, `PartyRepository.java`, `PhoneNumbers.java`, `PartyMatch.java`
- Modify : `application.yml` (dossier Flyway `party`)
- Test : `backend/core-platform/src/test/java/com/skyrocket/core/party/PartyRepositoryTest.java`, `PhoneNumbersTest.java`

**Interfaces:**
- Produces :
  - `PartyKind` = `PERSON`, `ORGANIZATION`.
  - `Party(UUID id, PartyKind kind, Person person, Organization organization, Address address, List<PartyIdentifier> identifiers, List<PartyContact> contacts, List<Consent> consents, String preferredLanguage, Instant createdAt, String createdBy, Instant updatedAt, String updatedBy, long version)`, avec :
    - `Person(String firstName, String lastName, LocalDate birthDate, String gender)` ;
    - `Organization(String legalName, String legalForm)` ;
    - `Address(String divisionCode, String line, BigDecimal latitude, BigDecimal longitude, String plusCode)` ;
    - `String displayName()` (« Prénom NOM » ou raison sociale) et `KycLevel kycLevel(LocalDate today)`.
  - `PartyIdentifier(String type, String country, String value, LocalDate validUntil)`. Les types sont `NATIONAL_ID`, `PASSPORT`, `DRIVING_LICENCE`, `RCCM`, `TAX_ID`. La valeur est normalisée en majuscules, sans espaces ni tirets.
  - `PartyContact(ContactKind kind, String value, boolean primary, boolean whatsapp)`, avec `ContactKind` = `PHONE`, `EMAIL`.
  - `Consent(ConsentPurpose purpose, boolean granted, String channel, Instant recordedAt, String recordedBy)`. `ConsentPurpose` vaut `DATA_PROCESSING`, `MARKETING` ou `AUTOMATED_DOCUMENT_PROCESSING` ; le canal vaut `ASSISTED`, `PAPER` ou `ONLINE`.
  - `KycLevel` = `NONE`, `BASIC`, `IDENTIFIED`, `VERIFIED`.
  - `PhoneNumbers.normalize(String raw, String defaultCountry) → Optional<String>` (E.164).
  - `PartyRepository` :
    - `insert(Party)` ; `update(Party, long expectedVersion) → boolean` ; `find(UUID)` ;
    - `appendConsent(UUID, Consent)` ;
    - `search(String text, PartyKind kind, int limit) → List<PartyMatch>` ;
    - `duplicates(Party candidate) → List<PartyMatch>` ;
    - `identifierOwner(String type, String country, String value) → Optional<UUID>`.
  - `PartyMatch(UUID id, String displayName, PartyKind kind, String primaryPhone, LocalDate birthDate, double score, Set<MatchReason> reasons)`, avec `MatchReason` = `PHONE`, `IDENTIFIER`, `NAME`, `PHONETIC`, `BIRTH_DATE`.
- SQL :
  - `party.fold(text)` est immuable : `lower(public.unaccent('public.unaccent', …))`, espaces réduits.
  - `party.phonetic_keys(text)` rend le tableau des `dmetaphone` des mots de deux lettres au moins.
  - `search_name` et `phonetic` sont écrits par le dépôt à chaque écriture.
  - Les index sont `gin (search_name gin_trgm_ops)`, `gin (phonetic)`, `(tenant_id, value)` sur les contacts et `unique (tenant_id, type, country, value)` sur les identifiants.
- Recherche :
  - texte qui ressemble à un téléphone : contacts dont la valeur égale le numéro normalisé (score 1) ;
  - sinon, identifiant exact (score 1) ;
  - sinon, noms tels que `similarity(search_name, fold(q)) >= 0.3` ou `phonetic && phonetic_keys(q)` ; score = le plus grand de la similarité et de 0,8 × (clés communes / clés de la requête) ;
  - tri par score décroissant puis par nom ; 20 résultats au plus.
- Doublons : même téléphone, même identifiant, ou même date de naissance et nom proche (similarité ≥ 0,6 ou toutes les clés phonétiques communes). Pour une organisation : raison sociale de similarité ≥ 0,6.

- [ ] **Step 1:** tests :
  - `PhoneNumbersTest` :
    - `un_numero_guineen_sans_indicatif_recoit_plus_224` (`622 12 34 56` → `+224622123456`) ;
    - `un_numero_international_garde_son_indicatif` (`00221 77 123 45 67` → `+221771234567`) ;
    - `un_texte_qui_n_est_pas_un_numero_est_refuse`.
  - `PartyRepositoryTest` (Testcontainers) :
    - `ecrire_puis_relire_rend_le_client_complet` ;
    - `chercher_un_nom_mal_orthographie_retrouve_le_client` (« Mamadou Dialo » → « Mamadou DIALLO » ; « Mamadu Bah » → « Mamadou Bah », raison `PHONETIC`) ;
    - `chercher_un_telephone_ou_un_identifiant_passe_avant_les_noms` ;
    - `les_doublons_viennent_du_telephone_ou_du_nom_et_de_la_naissance` ;
    - `un_identifiant_deja_porte_a_un_proprietaire` ;
    - `modifier_avec_une_version_perimee_ne_change_rien` ;
    - `un_consentement_s_ajoute_sans_effacer_le_precedent` ;
    - `un_autre_locataire_ne_voit_pas_le_client`.
- [ ] **Step 2:** échec attendu (classes absentes).
- [ ] **Step 3:** migration :
  - extensions créées par le propriétaire (`create extension if not exists … with schema public`) ;
  - fonctions ; tables ; RLS et droits du rôle applicatif, comme `task` (aucun `delete`, sauf sur les tables filles réécrites à la modification : `identifier`, `contact`).
  - Puis dépôt et normalisation.
- [ ] **Step 4:** succès attendu ; `ModularityTest` vert.
- [ ] **Step 5:** commit `feat(party): clients, recherche approximative et phonétique`.

### Task 2: Service des clients : création, doublons, modification, consentements

**Files:**
- Create : dans `party/` : `PartyService.java`, `PartyRequests.java` (corps de création et de modification, validation avec pointeurs)
- Modify : `shared-kernel/.../ErrorCode.java` (`PARTY_DUPLICATE_SUSPECTED(409, false, "Doublon possible", "Possible duplicate")`)
- Test : `backend/core-platform/src/test/java/com/skyrocket/core/party/PartyServiceTest.java`

**Interfaces:**
- Consumes : `PartyRepository`, `PhoneNumbers` (Task 1), `AuditTrail`.
- Produces :
  - `PartyRequests.PartyInput(PartyKind kind, PersonInput person, OrganizationInput organization, AddressInput address, List<IdentifierInput> identifiers, List<ContactInput> contacts, String preferredLanguage)`.
  - `CreatePartyRequest(PartyInput party, List<ConsentInput> consents, List<UUID> acknowledgedDuplicates)`, avec `ConsentInput(ConsentPurpose purpose, boolean granted, String channel)`.
  - `PartyService` :
    - `search(Actor, String text, PartyKind kind)` ;
    - `duplicates(Actor, PartyInput)` ;
    - `create(Actor, CreatePartyRequest)` ;
    - `find(Actor, UUID)` ;
    - `update(Actor, UUID, PartyInput, LongConsumer precondition)` ;
    - `addConsent(Actor, UUID, ConsentInput, LongConsumer precondition)`.
  - Rôles : `UNDERWRITER`, `BROKER`, `TENANT_ADMIN` pour tout ; sinon 403 `ACCESS_DENIED`.
- Validation (400 `VALIDATION_FAILED`, tous les défauts d'un coup) :
  - personne : prénom et nom de 1 à 100 caractères ; naissance passée et après 1900 ;
  - organisation : raison sociale de 1 à 200 caractères ;
  - nature cohérente avec les blocs fournis ;
  - un téléphone au moins ; chaque téléphone normalisable ; e-mail de forme `x@y.z` ;
  - un seul contact principal par nature ;
  - identifiant de type connu, pays ISO à deux lettres, valeur de 3 à 40 caractères ;
  - division de l'adresse de forme `GN-…`, existence non vérifiée en 2A ;
  - langue `fr` ou `en`, `fr` par défaut ;
  - `DATA_PROCESSING` doit être recueilli, accordé ou refusé, à la création.
- Création :
  1. validation ;
  2. identifiants déjà portés → 409 `RESOURCE_ALREADY_EXISTS`, qui nomme le type et la valeur ;
  3. candidats non reconnus → 409 `PARTY_DUPLICATE_SUSPECTED`, dont le message cite chaque candidat (nom, téléphone, raisons) ;
  4. écriture et consentements ;
  5. `party.created`, avec `acknowledgedDuplicates` s'il y en a.
- Modification : sous `If-Match`, mêmes validations, identifiants re-vérifiés hors du client lui-même. Pas de contrôle de doublon (le client existe déjà). `party.updated` avec les champs changés.
- Consentement : ajout daté de l'instant serveur, version du client incrémentée (l'ETag change), `party.consent_recorded`.

- [ ] **Step 1:** tests :
  - `creer_une_personne_la_journalise_et_calcule_le_kyc` (`BASIC`, puis `IDENTIFIED` avec une CNI valide) ;
  - `un_doublon_non_reconnu_rend_409_sans_rien_creer` ;
  - `un_doublon_reconnu_est_cree_et_le_journal_garde_le_candidat` ;
  - `un_identifiant_deja_porte_rend_409_meme_reconnu` ;
  - `une_saisie_fautive_rend_toutes_les_erreurs_avec_leurs_pointeurs` ;
  - `modifier_sous_if_match_change_la_fiche_et_l_etag` ;
  - `retirer_un_consentement_ajoute_une_ligne` ;
  - `un_role_sans_souscription_est_refuse`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** service.
- [ ] **Step 4:** succès attendu.
- [ ] **Step 5:** commit `feat(party): création avec alerte de doublon, modification et consentements`.

### Task 3: Contrat `party`, API et client front

**Files:**
- Create : `contracts/openapi/party.yaml` ; `party/PartyController.java`, `party/PartyViews.java`
- Modify :
  - `ContractConformanceTest` (nouveau contrat) ; découverte (`api-catalog`, `llms.txt`, `openapi/all.json`) comme les contrats précédents ;
  - `frontend/packages/api-client` : génération `party.ts`, types, méthodes `searchParties`, `checkPartyDuplicates`, `createParty`, `getParty`, `updateParty`, `addPartyConsent`, données de test.
- Test : `backend/core-platform/src/test/java/com/skyrocket/core/party/PartyApiTest.java` ; `client.test.ts`

**Interfaces:**
- Opérations :
  - `searchParties` : `POST /api/v1/parties/search` `{text, kind?}` → `{items: PartySummary[]}`, `x-agent-risk: read` ;
  - `checkPartyDuplicates` : `POST /api/v1/parties/duplicate-checks` `PartyInput` → `{items: PartySummary[]}`, `read` ;
  - `createParty` : `POST /api/v1/parties` → 201, `Location`, `ETag`, `low` ;
  - `getParty` : `GET /api/v1/parties/{id}` → `Party`, `ETag`, `read` ;
  - `updateParty` : `PUT /api/v1/parties/{id}` sous `If-Match` → `Party`, `low` ;
  - `addPartyConsent` : `POST /api/v1/parties/{id}/consents` sous `If-Match` → `Party`, `low`.
- `PartySummary` = `{id, kind, displayName, primaryPhone?, birthDate?, kycLevel, score, matchedOn[]}`.
- `Party` = `{id, kind, displayName, person?, organization?, address?, identifiers[], contacts[], consents: {current[], history[]}, kycLevel, preferredLanguage, createdAt, createdBy, updatedAt?, updatedBy?, _links}`.

- [ ] **Step 1:** tests :
  - `PartyApiTest` :
    - `creer_puis_lire_un_client_rend_201_location_et_etag` ;
    - `chercher_rend_les_clients_classes_avec_leurs_raisons` ;
    - `verifier_les_doublons_avant_de_creer` ;
    - `creer_un_doublon_non_reconnu_rend_409` ;
    - `modifier_sans_if_match_rend_428_et_perime_412` ;
    - `un_concepteur_produit_est_refuse` (403) ;
    - `un_autre_locataire_rend_404` ;
    - `ajouter_un_consentement_rend_la_fiche` ;
  - `ContractConformanceTest` vert ;
  - client front : `cherche_cree_lit_et_modifie_un_client_sous_if_match`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** contrat, contrôleur et client.
- [ ] **Step 4:** succès attendu ; Spectral sans alerte ; `pnpm -s check-generated`.
- [ ] **Step 5:** commit `feat(party): contrat et API des clients ; client front`.

### Task 4: `mfe-subscription` : recherche et fiche client

**Files:**
- Create : `frontend/apps/mfe-subscription/` (copie de la structure de `mfe-tasks` : port 3004, `./App`, routes sous `/souscription`) :
  - `src/App.tsx`, `src/api.ts`, `src/i18n.ts` ;
  - `src/clients/SearchPage.tsx`, `src/clients/PartyPage.tsx`, `src/clients/labels.ts`.
- Modify :
  - shell : entrée « Souscription » pour `UNDERWRITER`, `BROKER`, `TENANT_ADMIN`, manifeste des microfrontends, route `/souscription` ;
  - `frontend/scripts/check-bundle-budget.mjs` (nouveau microfrontend) ; Nx, `pnpm-workspace` si besoin.
- Test : `src/clients/search.test.tsx`, `src/clients/party-page.test.tsx` ; test du shell sur l'entrée de menu

**Interfaces:**
- Consumes : client front de la Task 3.
- Écrans :
  - `/souscription/clients` : champ « Rechercher un client (nom, téléphone, pièce) » et bouton « Rechercher » ; résultats en tableau (nom, téléphone, naissance, KYC, « Correspond par : téléphone, nom approché… »). Chaque nom est un lien vers la fiche. « Aucun client trouvé. » ; bouton « Nouveau client ».
  - `/souscription/clients/{id}` : fiche (identité, contacts, identifiants, adresse, KYC avec son explication) ; consentements en cours et historique ; actions « Modifier » et « Accorder » ou « Retirer » par finalité.

- [ ] **Step 1:** tests :
  - `chercher_affiche_les_clients_et_pourquoi_ils_correspondent` ;
  - `aucun_resultat_propose_de_creer_le_client` ;
  - `la_fiche_montre_l_identite_les_contacts_et_le_kyc` ;
  - `retirer_un_consentement_l_envoie_sous_if_match_et_met_a_jour_l_historique` ;
  - shell : `le_menu_souscription_n_apparait_que_pour_les_roles_de_souscription`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** microfrontend et intégration au shell.
- [ ] **Step 4:** succès attendu ; `pnpm verify` ; budget.
- [ ] **Step 5:** commit `feat(souscription): microfrontend, recherche et fiche client`.

### Task 5: Création, alerte de doublon et modification

**Files:**
- Create : `src/clients/PartyForm.tsx` (création et modification), `src/clients/DuplicateAlert.tsx`, `src/clients/party-form-state.ts`
- Test : `src/clients/party-form.test.tsx`, `src/clients/party-form-state.test.ts`

**Interfaces:**
- Formulaire :
  - nature (personne ou organisation) ; prénom, nom, date de naissance, sexe ; ou raison sociale et forme juridique ;
  - téléphones : au moins un, indicatif +224 par défaut, case « WhatsApp » ; e-mail facultatif ;
  - pièces (type, pays, numéro, validité) ; adresse (division, adresse, coordonnées GPS facultatives) ; langue ;
  - consentements : traitement des données obligatoire, prospection, traitement automatisé des pièces.
- « Créer le client » appelle d'abord `checkPartyDuplicates`. Avec des candidats, l'alerte « Ce client existe peut-être déjà » les liste avec leurs raisons, un lien « Ouvrir la fiche » pour chacun et « Créer quand même », qui renvoie la création avec `acknowledgedDuplicates`.
- Les erreurs 400 s'affichent sous leur champ par pointeur ; la modification sous `If-Match` propose de recharger en cas de 412.

- [ ] **Step 1:** tests :
  - `creer_une_personne_envoie_la_saisie_et_ouvre_la_fiche` ;
  - `un_doublon_possible_affiche_l_alerte_puis_creer_quand_meme` ;
  - `les_erreurs_400_s_affichent_sous_leur_champ` ;
  - `modifier_envoie_if_match_et_propose_de_recharger_sur_412` ;
  - état : `un_numero_sans_indicatif_garde_la_saisie_et_le_pays_par_defaut`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** formulaire et alerte.
- [ ] **Step 4:** succès attendu ; `pnpm verify` ; budget.
- [ ] **Step 5:** commit `feat(souscription): création de client, alerte de doublon et modification`.

### Task 6: Parcours, ADR-0030 et documentation

**Files:**
- Create : `frontend/scripts/e2e-subscription.mjs` (script `pnpm e2e:subscription`), `docs/adr/0030-clients-recherche-doublons-kyc.md`
- Modify : `frontend/package.json`, `docs/adr/README.md`, `docs/PLAN-DIRECTEUR.md` (0.14), `docs/ETAT-AVANCEMENT.md`, `frontend/README.md`, `infra/docker-compose/README.md` si besoin

**Parcours `agent` puis `courtier` :**
1. `agent` ouvre Souscription → Clients depuis le shell.
2. Il crée Mamadou DIALLO (+224 622 12 34 56, né le 12/03/1985, CNI GN valide, traitement des données accordé) : la fiche montre KYC « Identifié ».
3. Il cherche « Mamadou Dialo » : le client sort, « Correspond par : nom approché ».
4. Il cherche « 622 12 34 56 » : le client sort par son téléphone.
5. `courtier` crée « Mamadou Diallo » au même téléphone : l'alerte de doublon cite le client existant ; « Ouvrir la fiche » mène à la fiche existante.
6. `courtier` retire le consentement à la prospection : l'historique montre l'accord puis le retrait.

- [ ] **Step 1:** script et ADR-0030. L'ADR couvre :
  - le module `party` et le modèle (une table, adresse unique au P0) ;
  - la recherche trigramme et phonétique (dmetaphone, limites pour les noms ouest-africains) ;
  - la reconnaissance explicite des doublons, la fusion étant reportée ;
  - les consentements en ajout seul ;
  - le KYC calculé ;
  - la visibilité de tout le locataire pour les rôles de souscription au P0, le périmètre par organisation étant reporté.
- [ ] **Step 2:** lancer la pile complète ; `pnpm e2e:organization`, `pnpm e2e:circuit`, `pnpm e2e:referentials` et `pnpm e2e:subscription` affichent ✔ partout.
- [ ] **Step 3:** documentation. Dans ETAT-AVANCEMENT, la phase 2 commence : « Clients et KYC » est livré (2A).
- [ ] **Step 4:** commit `test(e2e): parcours clients ; docs: ADR-0030`.

## Closing checks

- `cd backend && ./mvnw -B -q verify` : succès.
- `cd tools/spectral && npm run -s lint && npm test` : aucune alerte.
- `cd frontend/packages/api-client && pnpm -s check-generated` : « Types d'API à jour. »
- `cd frontend && pnpm verify && CHROMIUM_EXECUTABLE=/opt/pw-browsers/chromium pnpm budget` : succès.
- `cd tools/docs-site && npm run -s build` : succès.
