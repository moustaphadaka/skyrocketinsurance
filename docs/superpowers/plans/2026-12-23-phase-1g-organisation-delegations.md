# Phase 1G — Organisation, utilisateurs et délégations : plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Donner à l'administration du locataire son organisation, autrement dit ses entités légales, son arbre d'organisations, sa marque et ses utilisateurs avec leurs rôles. Chaque utilisateur, organisation et convention reçoit des délégations chiffrées et datées, soumises à double validation et bornées par la convention de délégation de l'assureur porteur. Un service « puis-je ? » renvoie la décision et sa raison.

**Architecture:**
- **Données.** Nouveau module `org` (paquet `com.skyrocket.core.org`). Le schéma `org` gagne les tables `legal_entity`, `organization`, `brand`, `user_account`, `delegation_agreement` et `delegation`, toutes isolées par locataire (RLS).
- **Identités.** Keycloak reste la source des identités et des rôles (ADR-0008). Le port `IdentityDirectory` les lit et les modifie : en production par l'API d'administration de Keycloak (client de service `skyrocket-admin-api`), en test par un annuaire en mémoire. La plateforme garde ce que Keycloak ignore : le rattachement d'un utilisateur à une organisation, et les délégations.
- **Délégations.** Une délégation est une proposition (`PENDING`) qu'un second administrateur approuve ou rejette. Les délégations approuvées sont immuables. La délégation en vigueur à une date D est la dernière approuvée dont la date d'effet est antérieure ou égale à D.
- **Décision.** La vérification applique le plus restrictif de la délégation de l'utilisateur (à défaut, celle de son organisation la plus proche) et de la convention qui délègue le produit à son entité légale.

**Tech Stack:**
- Back : Java 25, Spring Boot 4.2 (`RestClient`), JdbcClient, Flyway, PostgreSQL 18 (RLS), Spring Modulith.
- Identités : Keycloak 26.8.
- Front : React 19, TanStack Query 5, Module Federation 2, Rsbuild, MSW, Vitest, Playwright.

**Spec:** `docs/PLAN-DIRECTEUR.md` :
- §3.1 à §3.6 : profils, modèle organisationnel, matrice des droits, délégations chiffrées, séparation des tâches ;
- §9.7 : identité et délégation ;
- §9.11 : `GET /api/v1/delegation-agreements/{id}` et `GET /api/v1/permissions/check` ;
- §10.3 : schéma `org` ;
- §15.2 : phase 1 ;
- décision n°16 : marques.

## Global Constraints

- Maven, pas Gradle ; Java 25 ; Jackson 3 (`tools.jackson.*`).
- Contract-first : nouveau contrat `contracts/openapi/organization.yaml`, conforme aux règles Spectral. La méthode Java porte le nom de l'`operationId`. Un composant qui porte le nom d'un composant d'un autre contrat lui est identique à l'octet près ; sinon il reçoit un nom propre.
- Erreurs en RFC 9457, messages en français et en anglais, pointeurs JSON (`/body/...`, `/query/...`).
- Écriture réservée au rôle `TENANT_ADMIN` du locataire. Un locataire ne voit jamais les organisations, les utilisateurs ni les délégations d'un autre.
- Toute création, modification, proposition, approbation ou rejet est journalisée (`AuditTrail`).
- Toute modification de délégation est soumise à double validation (§3.6 n°4) : celui qui propose ne peut pas approuver (`SEPARATION_OF_DUTIES`).
- Montants en unités de la devise de l'entité légale, en chaîne décimale. Un plafond absent signifie « sans limite ».
- Les valeurs des délégations et de la convention de développement sont fictives, comme au §3.5.
- Écrans et messages en français et en anglais ; rôles ARIA et noms accessibles comme dans l'atelier.
- Budgets : 150 Ko gzip pour le shell, 250 Ko pour chaque microfrontend.

## Review Focus

1. Un administrateur lit ou modifie un utilisateur d'un autre locataire, de même nom dans Keycloak : 404, sans fuite.
2. Un administrateur approuve sa propre proposition de délégation : 403 `SEPARATION_OF_DUTIES`.
3. La délégation d'un utilisateur est plus large que la convention : la vérification retient la plus restrictive et nomme la source (`AGREEMENT`).
4. Un administrateur se retire son propre rôle `TENANT_ADMIN` ou se désactive : refusé (409), pour qu'un locataire ne reste jamais sans administrateur.
5. Une organisation est déplacée sous l'un de ses descendants, ce qui crée un cycle : refusé, avec le pointeur `/body/parent`.

---

### Task 1: Schéma `org`, dépôt et données de développement

**Files:**
- Create:
  - `backend/core-platform/src/main/resources/db/migration/org/V2026_12_23_0900__organisation.sql`
  - `backend/core-platform/src/main/resources/db/dev-seed/V2026_12_23_1000__organisation_dev.sql`
  - `backend/core-platform/src/main/java/com/skyrocket/core/org/package-info.java`, `LegalEntity.java`, `Organization.java`, `OrganizationKind.java`, `Brand.java`, `OrgRepository.java`
- Test:
  - `backend/core-platform/src/test/java/com/skyrocket/core/org/OrgRepositoryTest.java`
  - `DevSeedTest.java` : nouvel essai.

**Interfaces:**
- Produces:
  - `record LegalEntity(UUID id, String code, String name, String country, String currency, EntityRole role)`, avec `enum EntityRole {DISTRIBUTOR, CARRIER, INSURER}`.
  - `record Organization(UUID id, String code, String name, OrganizationKind kind, String legalEntity, String parent, OrganizationStatus status, long version)`, avec :
    - `enum OrganizationKind {HEAD_OFFICE, DIRECTION, AGENCY, POINT_OF_SALE, GENERAL_AGENT, BROKER}` ;
    - `enum OrganizationStatus {ACTIVE, CLOSED}`.
  - `record Brand(String displayName, String primaryColor, long version)`.
  - `OrgRepository` :
    - lecture : `List<LegalEntity> legalEntities()`, `Optional<LegalEntity> legalEntity(String code)`, `List<Organization> organizations()`, `Optional<Organization> organization(String code)` ;
    - écriture : `Organization insert(Organization)`, `Organization update(Organization, long expectedVersion)` (lève `OptimisticLockingFailureException`) ;
    - marque : `Optional<Brand> brand()`, `Brand saveBrand(Brand, long expectedVersion)` ;
    - rattachements : `Map<String, String> attachments()` (nom d'utilisateur vers code d'organisation), `Optional<String> attachment(String username)`, `void attach(String username, String organization)`.
- Les tables `delegation_agreement` et `delegation` sont créées ici. Leur dépôt vient en tâche 4.

- [ ] **Step 1:** tests :
  - `une_organisation_creee_se_relit_avec_son_parent_et_son_entite` ;
  - `une_mise_a_jour_sur_une_version_perimee_echoue` ;
  - `un_code_d_organisation_est_unique_dans_le_locataire` (`DuplicateKeyException`) ;
  - `un_locataire_ne_voit_pas_l_organisation_d_un_autre` ;
  - `la_marque_absente_puis_enregistree_incremente_sa_version` ;
  - `rattacher_un_utilisateur_remplace_son_rattachement`.
  - `DevSeedTest`, `le_profil_dev_amorce_l_organisation_de_skyrocket_guinee` :
    - 2 entités légales (`SKYROCKET-GN` distributeur, `PORTEUR-GN` porteur) ;
    - 8 organisations ;
    - `agent` rattaché à `AG-KALOUM`.
- [ ] **Step 2:** lancer les tests ; échec attendu (tables absentes).
- [ ] **Step 3:** migration :
  - Contraintes :
    - codes `^[A-Z0-9][A-Z0-9-]{1,31}$`, uniques par locataire ;
    - `organization.parent_id` référence `organization` du même locataire ;
    - `user_account` a la clé `(tenant_id, username)`, avec un nom d'utilisateur `^[a-z0-9][a-z0-9._-]{1,62}$` ;
    - `delegation` porte : holder_type (`USER`, `ORGANIZATION`, `AGREEMENT`), holder, valid_from, powers jsonb, statut (`PENDING`, `APPROVED`, `REJECTED`), proposed_by et proposed_at, decided_by et decided_at, reason ;
    - `delegation_agreement` porte : code, reference, carrier_id, distributor_id, signed_on, commission_percent, remittance_days, bordereau_frequency (`MONTHLY`, `QUARTERLY`).
  - RLS sur toutes les tables, selon `app.tenant_id`.
  - Droits : `select, insert, update` pour le rôle applicatif ; aucun `delete`.
- [ ] **Step 4:** dépôt et données de développement :
  - Entités : `SKYROCKET-GN` (DISTRIBUTOR, GN, GNF) et `PORTEUR-GN` (CARRIER, GN, GNF).
  - Organisations de `SKYROCKET-GN` : `SIEGE` (HEAD_OFFICE), puis sous `SIEGE` :
    - `DT`, `DJ` et `DS` (DIRECTION) ;
    - `AG-KALOUM` (GENERAL_AGENT) ;
    - `CO-ATLAS` (BROKER) ;
    - `PV-MADINA` (POINT_OF_SALE), placé sous `AG-KALOUM`.
  - Organisation de `PORTEUR-GN` : `PORTEUR-SIEGE` (HEAD_OFFICE).
  - Rattachements :
    - `dt` → DT, `dj` → DJ, `sinistres` → DS ;
    - `adm`, `adm2` et `plateforme` → SIEGE ;
    - `agent` → AG-KALOUM, `courtier` → CO-ATLAS, `porteur` → PORTEUR-SIEGE.
  - Convention `CONV-PORTEUR-GN` : porteur PORTEUR-GN, distributeur SKYROCKET-GN, signée le 2026-12-01, commission 15, reversement à 30 jours, bordereau `MONTHLY`.
  - Délégations approuvées, en vigueur au 2026-12-01 (date de signature), par `adm` et `adm2` :
    - convention : produits `AUTO-PART-GN`, `DEUX-TROIS-ROUES-GN`, `MRH-GN` ; `maxSumInsured` 500000000 ; `maxDiscountPercent` 15 ; `referralLevel` 2 ; émission oui ; résiliation oui ; `maxClaimPayment` 50000000.
    - AG-KALOUM : les trois produits ; 300000000 ; 10 ; 1 ; émission oui ; résiliation non ; règlement 0.
    - CO-ATLAS : `AUTO-PART-GN` et `DEUX-TROIS-ROUES-GN` ; pas de plafond ; 0 ; 0 ; émission non ; résiliation non ; règlement 0.
    - `sinistres` : les trois produits ; 0 ; 0 ; 0 ; émission non ; résiliation non ; règlement 10000000.
- [ ] **Step 5:** lancer les tests ; succès attendu.
- [ ] **Step 6:** commit `feat(org): entités légales, organisations, marque et rattachements`.

### Task 2: API de l'organisation et de la marque

**Files:**
- Create:
  - `contracts/openapi/organization.yaml`
  - `backend/core-platform/src/main/java/com/skyrocket/core/org/OrganizationController.java`, `OrganizationService.java`, `OrgViews.java`
- Test : `backend/core-platform/src/test/java/com/skyrocket/core/org/OrganizationApiTest.java`, plus les tests de conformité existants (`ContractConformanceTest`, `OpenApiDocumentsTest`, `DiscoveryControllerTest`).

**Interfaces:**
- Produces, avec leurs `operationId` :
  - `GET /api/v1/legal-entities` (`listLegalEntities`) ;
  - `GET /api/v1/organizations` (`listOrganizations`) : liste à plat dans l'ordre de l'arbre (profondeur d'abord, codes triés), avec `depth` ;
  - `POST /api/v1/organizations` (`createOrganization`) : corps `{code, name, kind, legalEntity, parent?}`, réponse 201 avec `Location` ;
  - `GET /api/v1/organizations/{code}` (`getOrganization`, ETag = version) ;
  - `PUT /api/v1/organizations/{code}` (`updateOrganization`) : `If-Match` obligatoire, corps `{name, parent?, status}` ;
  - `GET /api/v1/brand` (`getBrand`) ;
  - `PUT /api/v1/brand` (`updateBrand`) : `If-Match` obligatoire, corps `{displayName, primaryColor}`.
- Accès :
  - la lecture est ouverte à tout utilisateur authentifié du locataire ;
  - l'écriture est réservée à `TENANT_ADMIN`.
- Marque :
  - absente, elle vaut `{displayName: <nom du locataire>, primaryColor: "#0B3D91", version: 0}` ;
  - `primaryColor` suit `^#[0-9A-F]{6}$`.
- Journal : `ORGANIZATION_CREATED`, `ORGANIZATION_UPDATED`, `BRAND_UPDATED`.

- [ ] **Step 1:** tests :
  - `la_liste_des_organisations_suit_l_arbre` ;
  - `creer_une_organisation_rend_201_et_l_ecrit_au_journal` ;
  - `un_code_deja_pris_rend_409` ;
  - `un_parent_d_une_autre_entite_legale_est_refuse` (400 `/body/parent`) ;
  - `deplacer_une_organisation_sous_un_descendant_est_refuse` (400 `/body/parent`) ;
  - `fermer_une_organisation_qui_a_des_enfants_ouverts_est_refuse` (409 `RESOURCE_IN_USE`) ;
  - `sans_if_match_428_et_version_perimee_412` ;
  - `un_concepteur_ne_peut_pas_creer_d_organisation` (403) ;
  - `la_marque_par_defaut_porte_le_nom_du_locataire` ;
  - `modifier_la_marque_avec_une_couleur_invalide_est_refuse`.
- [ ] **Step 2:** lancer les tests ; échec attendu.
- [ ] **Step 3:** contrat, service (politique, contrôles d'arbre, journal), contrôleur.
- [ ] **Step 4:** lancer les tests avec `ContractConformanceTest`, `OpenApiDocumentsTest`, `ModularityTest` et Spectral ; succès attendu.
- [ ] **Step 5:** commit `feat(org): API de l'organisation et de la marque`.

### Task 3: Annuaire des identités, API des utilisateurs et profil courant

**Files:**
- Create : dans `backend/core-platform/src/main/java/com/skyrocket/core/org/` :
  - `IdentityDirectory.java`, `DirectoryUser.java`, `NewDirectoryUser.java`, `UserController.java`, `UserService.java`, `MeController.java` ;
  - `internal/KeycloakIdentityDirectory.java`, `internal/IdentityProperties.java`.
- Modify :
  - `ErrorCode.java` : ajoute `IDENTITY_PROVIDER_UNAVAILABLE(503, true, …)` ;
  - `application.yml` et `application-dev.yml` ;
  - `infra/docker-compose/keycloak/realm-skyrocket.json` : client confidentiel `skyrocket-admin-api` avec compte de service, rôles `realm-management` `view-users`, `query-users`, `manage-users` et `view-realm` ; utilisateur `adm2` (`TENANT_ADMIN`) ;
  - `contracts/openapi/organization.yaml`.
- Test :
  - `backend/core-platform/src/test/java/com/skyrocket/core/support/InMemoryIdentityDirectory.java`, déclaré `@Primary` dans `IntegrationTest` et dans `DevSeedTest` ;
  - `KeycloakIdentityDirectoryTest.java` (`MockRestServiceServer`) ;
  - `UserApiTest.java`.

**Interfaces:**
- Produces :
  - `IdentityDirectory` :
    - `List<DirectoryUser> users(UUID tenant)` ;
    - `Optional<DirectoryUser> user(UUID tenant, String username)` ;
    - `String create(UUID tenant, NewDirectoryUser user)`, qui rend le mot de passe temporaire ;
    - `void update(UUID tenant, String username, Set<String> roles, boolean enabled)`.
  - Types :
    - `record DirectoryUser(String username, String firstName, String lastName, String email, boolean enabled, Set<String> roles)` ;
    - `record NewDirectoryUser(String username, String firstName, String lastName, String email, Set<String> roles)`.
  - API :
    - `GET /api/v1/users` (`listUsers`, `TENANT_ADMIN`) : `{username, firstName, lastName, email, enabled, roles, organization?}` ;
    - `POST /api/v1/users` (`createUser`, `TENANT_ADMIN`) : corps `{username, firstName, lastName, email, organization, roles}`. Réponse 201 `{user, temporaryPassword}` avec `Cache-Control: no-store` ;
    - `PUT /api/v1/users/{username}/access` (`updateUserAccess`, `TENANT_ADMIN`) : corps `{organization, roles, enabled}` ;
    - `GET /api/v1/me` (`getMe`, tout utilisateur authentifié) : `{username, roles, organization?, legalEntity?}`.
- Rôles attribuables : `PRODUCT_DESIGNER`, `LEGAL_REVIEWER`, `TENANT_ADMIN`, `UNDERWRITER`, `BROKER`, `CLAIMS_HANDLER`, `RISK_CARRIER`. `PLATFORM_ADMIN` est refusé avec le pointeur `/body/roles/<i>`.
- Adaptateur Keycloak :
  - il dérive le point de jeton (`<issuer>/protocol/openid-connect/token`) et l'administration (`<base>/admin/realms/<realm>`) de `skyrocket.security.issuer-uri` ;
  - il obtient un jeton `client_credentials` gardé jusqu'à 30 s de son expiration ;
  - utilisateurs d'un locataire : `GET users?q=tenant_id:<uuid>&briefRepresentation=false`, puis `GET users/{id}/role-mappings/realm` pour chacun ;
  - utilisateur par nom : recherche exacte, puis contrôle de l'attribut `tenant_id` ;
  - création : `POST users` avec l'attribut `tenant_id`, `requiredActions: [UPDATE_PASSWORD]` et un mot de passe temporaire de 16 caractères tiré de `SecureRandom`, puis attribution des rôles par `GET roles/{name}` et `POST users/{id}/role-mappings/realm` ;
  - mise à jour : `PUT users/{id}` (enabled), puis `POST` ou `DELETE role-mappings/realm` sur la différence ;
  - erreurs : un 409 de Keycloak devient `RESOURCE_ALREADY_EXISTS` ; une erreur de connexion ou un 5xx devient `IDENTITY_PROVIDER_UNAVAILABLE`.

- [ ] **Step 1:** tests :
  - `KeycloakIdentityDirectoryTest` :
    - `liste_les_utilisateurs_du_locataire_avec_leurs_roles_metier` ;
    - `un_utilisateur_d_un_autre_locataire_est_introuvable` ;
    - `creer_un_utilisateur_pose_le_locataire_le_mot_de_passe_temporaire_et_les_roles` ;
    - `mettre_a_jour_n_envoie_que_la_difference_des_roles` ;
    - `un_conflit_keycloak_devient_resource_already_exists` ;
    - `keycloak_injoignable_devient_identity_provider_unavailable`.
  - `UserApiTest` :
    - `la_liste_joint_les_rattachements` ;
    - `creer_un_utilisateur_rattache_rend_le_mot_de_passe_temporaire_une_fois` ;
    - `platform_admin_n_est_pas_attribuable` ;
    - `un_utilisateur_d_un_autre_locataire_rend_404` ;
    - `un_administrateur_ne_peut_ni_se_retirer_tenant_admin_ni_se_desactiver` (409 `INVALID_STATE_TRANSITION`) ;
    - `une_organisation_inconnue_est_refusee` (400 `/body/organization`) ;
    - `me_rend_l_organisation_et_l_entite_legale` ;
    - `seul_tenant_admin_gere_les_utilisateurs`.
- [ ] **Step 2:** lancer les tests ; échec attendu.
- [ ] **Step 3:** implémentation, contrat, configuration :
  - l'adaptateur Keycloak est le seul bean de production ;
  - le secret de développement est fixé à `skyrocket-admin-api-dev` dans `application-dev.yml` et dans le domaine ;
  - le secret de production est lu dans `SKYROCKET_IDENTITY_CLIENT_SECRET`.
- [ ] **Step 4:** lancer les tests et Spectral ; succès attendu.
- [ ] **Step 5:** commit `feat(org): utilisateurs et rôles par l'annuaire Keycloak, profil courant`.

### Task 4: Délégations, convention et double validation

**Files:**
- Create : dans `backend/core-platform/src/main/java/com/skyrocket/core/org/` : `Powers.java`, `Delegation.java`, `DelegationRepository.java`, `DelegationService.java`, `DelegationController.java`, `DelegationAgreement.java`.
- Modify : `contracts/openapi/organization.yaml`.
- Test : `PowersTest.java`, `DelegationApiTest.java`.

**Interfaces:**
- Produces :
  - `record Powers(Set<String> products, BigDecimal maxSumInsured, BigDecimal maxDiscountPercent, int referralLevel, boolean canIssue, boolean canCancel, BigDecimal maxClaimPayment)`. Un plafond `null` vaut « sans limite ».
  - `Powers restrict(Powers other)` combine les deux délégations au plus restrictif :
    - produits : intersection ;
    - plafonds et niveau de renvoi : minimum, `null` valant l'infini ;
    - booléens : « et ».
  - `record Delegation(UUID id, HolderType holderType, String holder, LocalDate validFrom, Powers powers, DelegationStatus status, String proposedBy, Instant proposedAt, String decidedBy, Instant decidedAt, String reason)`.
  - `DelegationRepository` :
    - `Optional<Delegation> effective(HolderType, String holder, LocalDate date)` : la dernière approuvée dont `valid_from <= date`, la plus récemment décidée en cas d'égalité ;
    - `List<Delegation> history(HolderType, String holder)` ;
    - `Delegation insert(Delegation)` et `Optional<Delegation> find(UUID)` ;
    - `Delegation decide(UUID, DelegationStatus, String by, String reason)`, conditionné au statut `PENDING`.
  - `record DelegationAgreement(UUID id, String code, String reference, String carrier, String distributor, LocalDate signedOn, BigDecimal commissionPercent, int remittanceDays, String bordereauFrequency)`.
  - API :
    - `GET /api/v1/delegation-agreements` (`listDelegationAgreements`) ;
    - `GET /api/v1/delegation-agreements/{code}` (`getDelegationAgreement`) : convention, plafonds en vigueur, propositions en attente ;
    - `GET /api/v1/delegations?holderType=&holder=` (`listDelegations`) : historique, le plus récent d'abord ;
    - `POST /api/v1/delegations` (`proposeDelegation`) : corps `{holderType, holder, validFrom, powers}`, réponse 201 `PENDING` ;
    - `POST /api/v1/delegations/{id}/approve` (`approveDelegation`) ;
    - `POST /api/v1/delegations/{id}/reject` (`rejectDelegation`) : corps `{reason}`.
  - Tout est réservé à `TENANT_ADMIN`. Journal : `DELEGATION_PROPOSED`, `DELEGATION_APPROVED`, `DELEGATION_REJECTED`.
- Contrôles d'une proposition :
  - le titulaire existe : utilisateur rattaché, organisation ou convention ;
  - les codes de produit sont bien formés ;
  - `maxDiscountPercent` est dans [0 ; 100], `referralLevel` dans [0 ; 3], les plafonds sont ≥ 0 ;
  - `validFrom` n'est pas antérieur à aujourd'hui.

- [ ] **Step 1:** tests :
  - `PowersTest` :
    - `restreindre_prend_l_intersection_des_produits_et_le_minimum_des_plafonds` ;
    - `un_plafond_absent_ne_restreint_pas` ;
    - `les_pouvoirs_booleens_se_combinent_par_et`.
  - `DelegationApiTest` :
    - `proposer_puis_approuver_par_un_autre_administrateur_rend_la_delegation_en_vigueur` ;
    - `celui_qui_propose_ne_peut_pas_approuver` (403 `SEPARATION_OF_DUTIES`) ;
    - `une_proposition_en_attente_ne_compte_pas` ;
    - `une_delegation_future_ne_s_applique_qu_a_sa_date` ;
    - `decider_deux_fois_est_refuse` (409 `INVALID_STATE_TRANSITION`) ;
    - `un_titulaire_inconnu_est_refuse` (400 `/body/holder`) ;
    - `une_remise_maximale_hors_bornes_est_refusee` (400 `/body/powers/maxDiscountPercent`) ;
    - `la_convention_montre_ses_plafonds_en_vigueur_et_ses_propositions` ;
    - `un_autre_locataire_ne_voit_pas_les_delegations` ;
    - `chaque_decision_est_au_journal`.
- [ ] **Step 2:** lancer les tests ; échec attendu.
- [ ] **Step 3:** implémentation et contrat.
- [ ] **Step 4:** lancer les tests et Spectral ; succès attendu.
- [ ] **Step 5:** commit `feat(org): délégations datées à double validation et convention de délégation`.

### Task 5: Service « puis-je ? »

**Files:**
- Create : `backend/core-platform/src/main/java/com/skyrocket/core/org/PermissionAction.java`, `PermissionDecision.java`, `PermissionService.java`, `PermissionController.java`.
- Modify :
  - `MeController.java` : ajoute `delegation` (pouvoirs, source, date d'effet) ;
  - `contracts/openapi/organization.yaml`.
- Test : `PermissionServiceTest.java` (intégration), `PermissionApiTest.java`.

**Interfaces:**
- Produces :
  - `enum PermissionAction {QUOTE, ISSUE, GRANT_DISCOUNT, ARBITRATE_REFERRAL, CANCEL, SETTLE_CLAIM}`. Rôles requis (§3.4) :
    - QUOTE : `UNDERWRITER`, `BROKER`, `TENANT_ADMIN` ;
    - ISSUE : `UNDERWRITER`, `BROKER`, `TENANT_ADMIN`. Un `BROKER` n'émet que si sa délégation le permet ;
    - GRANT_DISCOUNT : `UNDERWRITER`, `BROKER`, `TENANT_ADMIN` ;
    - ARBITRATE_REFERRAL : `UNDERWRITER`, `TENANT_ADMIN` ;
    - CANCEL : `UNDERWRITER`, `TENANT_ADMIN` ;
    - SETTLE_CLAIM : `CLAIMS_HANDLER`, `TENANT_ADMIN`.
  - `record PermissionDecision(PermissionAction action, boolean allowed, DecisionSource source, BigDecimal limit, LocalizedMessage reason)`, avec `enum DecisionSource {ROLE, USER, ORGANIZATION, AGREEMENT, NONE}`.
  - `PermissionDecision PermissionService.check(UUID tenant, String username, Set<String> roles, PermissionAction action, String product, BigDecimal value, LocalDate date)`. La valeur dépend de l'action :
    - ISSUE : la valeur assurée ;
    - GRANT_DISCOUNT : le pourcentage ;
    - ARBITRATE_REFERRAL : le niveau ;
    - SETTLE_CLAIM : le montant ;
    - QUOTE et CANCEL : aucune.
  - `GET /api/v1/permissions/check?action=&product=&value=&date=&user=` (`checkPermission`). Seul `TENANT_ADMIN` peut passer `user` ; sinon la vérification porte sur l'appelant, avec les rôles du jeton. Pour un autre utilisateur, les rôles sont lus dans l'annuaire.
- Règles, dans l'ordre :
  1. Le rôle requis manque : refus, `ROLE`.
  2. Délégation propre, sauf pour `TENANT_ADMIN`, qui n'est borné que par la convention : la délégation en vigueur de l'utilisateur (`USER`), sinon celle de l'organisation la plus proche en remontant l'arbre (`ORGANIZATION`). Aucune : refus, `NONE`. Produit absent, pouvoir booléen refusé ou valeur au-dessus du plafond : refus avec cette source et `limit`.
  3. Convention : si l'entité légale de l'organisation de l'utilisateur est distributeur d'au moins une convention, il faut que l'une d'elles délègue le produit à cette date. Sinon : refus, `AGREEMENT`. Les plafonds de cette convention bornent ensuite la valeur. L'entité qui n'est distributeur d'aucune convention n'est pas bornée : c'est l'assureur.
  4. En cas d'accord, `source` et `limit` désignent la contrainte la plus serrée.
  - Messages : « Remise de 12 % au-delà de votre délégation (10 %, convention CONV-PORTEUR-GN) » et sa traduction anglaise.

- [ ] **Step 1:** tests :
  - `PermissionServiceTest` :
    - `sans_le_role_requis_la_reponse_est_non_et_nomme_le_role` ;
    - `l_agent_emet_jusqu_au_plafond_de_son_organisation` ;
    - `la_delegation_propre_l_emporte_sur_celle_de_l_organisation` ;
    - `une_delegation_plus_large_que_la_convention_est_bornee_par_la_convention` ;
    - `un_produit_non_delegue_par_la_convention_est_refuse` ;
    - `sans_aucune_delegation_la_reponse_est_non` ;
    - `l_administrateur_n_est_borne_que_par_la_convention` ;
    - `un_courtier_sans_pouvoir_d_emission_ne_peut_pas_emettre` ;
    - `une_entite_sans_convention_n_est_pas_bornee` ;
    - `la_date_choisit_la_delegation_en_vigueur`.
  - `PermissionApiTest` :
    - `l_appelant_verifie_pour_lui_meme` ;
    - `un_administrateur_verifie_pour_un_autre_utilisateur` ;
    - `un_non_administrateur_ne_peut_pas_verifier_pour_un_autre` (403) ;
    - `une_action_inconnue_rend_400` ;
    - `me_rend_la_delegation_en_vigueur_et_sa_source`.
- [ ] **Step 2:** lancer les tests ; échec attendu.
- [ ] **Step 3:** implémentation et contrat.
- [ ] **Step 4:** lancer les tests et Spectral ; succès attendu.
- [ ] **Step 5:** commit `feat(org): service puis-je ? borné par la délégation et la convention`.

### Task 6: Client API

**Files:**
- Modify : `frontend/packages/api-client/src/types.ts`, `client.ts`, `index.ts`, `testing.ts`, `client.test.ts` ; `src/generated/organization.ts` (généré).

**Interfaces:**
- Produces, avec les noms de l'`operationId` :
  - organisation et marque : `listLegalEntities()`, `listOrganizations()`, `createOrganization(body)`, `getOrganization(code)` (`{organization, etag}`), `updateOrganization(code, body, etag)`, `getBrand()`, `updateBrand(body, etag)` ;
  - utilisateurs : `listUsers()`, `createUser(body)` (`{user, temporaryPassword}`), `updateUserAccess(username, body)`, `getMe()` ;
  - délégations : `listDelegationAgreements()`, `getDelegationAgreement(code)`, `listDelegations(holderType, holder)`, `proposeDelegation(body)`, `approveDelegation(id)`, `rejectDelegation(id, reason)` ;
  - vérification : `checkPermission(query)`.
- Types exportés : `LegalEntity`, `Organization`, `OrganizationKind`, `Brand`, `DirectoryUser`, `CreatedUser`, `Me`, `DelegationPowers`, `Delegation`, `DelegationAgreement`, `PermissionDecision`.

- [ ] **Step 1:** tests de `client.test.ts`, un par groupe :
  - chemins, en-têtes `If-Match` et `Idempotency-Key` sur les `POST` ;
  - `{organization, etag}` lu dans l'en-tête `ETag` ;
  - requête de vérification sérialisée sans paramètres vides.
- [ ] **Step 2:** lancer les tests ; échec attendu.
- [ ] **Step 3:** `pnpm -s generate`, puis les types et les méthodes.
- [ ] **Step 4:** lancer `pnpm -s check-generated` et `pnpm --filter @skyrocket/api-client test` ; succès attendu.
- [ ] **Step 5:** commit `feat(api-client): organisation, utilisateurs, délégations et vérification`.

### Task 7: Administration : organisation, marque et utilisateurs

**Files:**
- Create : dans `frontend/apps/mfe-admin/src/` :
  - `organization/OrganizationPage.tsx`, `organization/OrganizationForm.tsx`, `organization/BrandForm.tsx` ;
  - `users/UsersPage.tsx`, `users/UserForm.tsx` ;
  - `organization/organization.test.tsx`, `users/users.test.tsx`.
- Modify :
  - `App.tsx`, `i18n.ts`, `admin.css` (mfe-admin) ;
  - shell : `apps/shell/src/navigation.ts` et ses tests. L'entrée de l'administration devient `/administration/organisation` pour `TENANT_ADMIN`, `/administration/referentiels` pour `PLATFORM_ADMIN`.

**Interfaces:**
- Consumes : les méthodes de la tâche 6.
- Écrans :
  - **Organisation** :
    - une section par entité légale (nom, rôle, pays, devise) ;
    - l'arbre de ses organisations, en liste indentée (`role="tree"` avec `treeitem` et `aria-level`) ;
    - le formulaire « Nouvelle organisation » : code, nom, type, parent ;
    - « Modifier », pour le nom, le parent et le statut.
  - **Marque** : nom affiché et couleur principale, avec aperçu.
  - **Utilisateurs** :
    - un tableau : identifiant, nom, courriel, organisation, rôles, statut ;
    - le formulaire « Nouvel utilisateur ». Après la création, un panneau montre une seule fois le mot de passe temporaire, avec le bouton « Copier » ;
    - « Modifier l'accès », pour l'organisation, les rôles (cases à cocher) et l'état actif ;
    - pour soi-même, la case `TENANT_ADMIN` et l'état actif sont désactivés, avec une explication.
  - Les erreurs de l'API sont rattachées aux champs par leur pointeur, comme dans l'atelier.

- [ ] **Step 1:** tests (MSW) :
  - `l_arbre_montre_les_organisations_par_entite_et_par_niveau` ;
  - `creer_une_organisation_l_ajoute_a_l_arbre` ;
  - `une_erreur_sur_le_parent_s_affiche_sous_le_champ` ;
  - `la_marque_se_modifie_avec_apercu` ;
  - `la_liste_des_utilisateurs_montre_organisation_et_roles` ;
  - `creer_un_utilisateur_montre_le_mot_de_passe_temporaire_une_seule_fois` ;
  - `modifier_l_acces_envoie_organisation_roles_et_etat` ;
  - `on_ne_peut_pas_se_retirer_l_administration` ;
  - côté shell : `l_administrateur_du_locataire_entre_par_l_organisation`.
- [ ] **Step 2:** lancer les tests ; échec attendu.
- [ ] **Step 3:** écrans, routes (`organisation`, `marque`, `utilisateurs`) et navigation (Organisation, Marque, Utilisateurs, Délégations, Référentiels selon les rôles).
- [ ] **Step 4:** `pnpm verify` ; succès attendu.
- [ ] **Step 5:** commit `feat(mfe-admin): organisation, marque et utilisateurs`.

### Task 8: Administration : délégations, convention et vérification

**Files:**
- Create : dans `frontend/apps/mfe-admin/src/delegations/` : `DelegationsPage.tsx`, `PowersForm.tsx`, `PowersTable.tsx`, `AgreementPage.tsx`, `PermissionChecker.tsx`, `delegations.test.tsx`.
- Modify : `App.tsx`, `i18n.ts`.

**Interfaces:**
- Écrans :
  - **Délégations** :
    - choix du titulaire : utilisateur, organisation ou convention ;
    - délégation en vigueur et historique : date d'effet, pouvoirs, statut, proposée par, décidée par ;
    - « Proposer une délégation ». `PowersForm` présente les produits du catalogue en cases à cocher (`listCatalogProducts`) ; un champ vide signifie « Sans limite » ;
    - une proposition en attente montre « Approuver » et « Rejeter » (le rejet demande un motif), sauf à son auteur, qui voit « En attente d'un second administrateur ».
  - **Convention** : référence, porteur, distributeur, signature, commission, reversement, bordereaux, plafonds en vigueur (`PowersTable`), propositions.
  - **Vérifier une délégation** : utilisateur, action, produit, valeur, date. Il affiche « Autorisé » ou « Refusé », avec la raison, la limite et la source.

- [ ] **Step 1:** tests (MSW) :
  - `la_delegation_en_vigueur_et_l_historique_s_affichent` ;
  - `proposer_une_delegation_envoie_les_pouvoirs_sans_limite_pour_les_champs_vides` ;
  - `l_auteur_d_une_proposition_ne_voit_pas_approuver` ;
  - `un_autre_administrateur_approuve` ;
  - `rejeter_demande_un_motif` ;
  - `la_convention_montre_ses_plafonds` ;
  - `la_verification_affiche_la_decision_et_sa_raison`.
- [ ] **Step 2:** lancer les tests ; échec attendu.
- [ ] **Step 3:** écrans et routes (`delegations`, `convention/:code`).
- [ ] **Step 4:** `pnpm verify` et `pnpm budget` ; succès attendu.
- [ ] **Step 5:** commit `feat(mfe-admin): délégations, convention et vérification`.

### Task 9: Parcours, ADR-0028 et documentation

**Files:**
- Create :
  - `frontend/scripts/e2e-organization.mjs`, plus le script `e2e:organization` dans `frontend/package.json` ;
  - `docs/adr/0028-organisation-identites-delegations.md`.
- Modify :
  - `docs/adr/README.md`, `docs/PLAN-DIRECTEUR.md` (0.11), `docs/ETAT-AVANCEMENT.md` ;
  - `frontend/README.md`, `infra/docker-compose/README.md` (compte de service, `adm2`) ;
  - `.github/workflows/*.yml`, si le parcours de bout en bout y est lancé.

**Parcours (`pnpm e2e:organization`), sur la pile complète et le vrai Keycloak :**
1. `adm` ouvre Administration, qui arrive sur Organisation ; l'arbre de SKYROCKET-GN montre 7 organisations.
2. `adm` crée l'agence `AG-MATOTO` sous `SIEGE`.
3. `adm` crée l'utilisateur `agent.matoto`, rattaché à AG-MATOTO, rôle `UNDERWRITER`. Le mot de passe temporaire s'affiche ; l'utilisateur apparaît dans la liste.
4. `adm` propose pour `agent.matoto` une délégation : AUTO-PART-GN, valeur assurée 400 000 000, remise 20 %, renvoi 1, émission oui. Il ne peut pas l'approuver.
5. `adm2` l'approuve.
6. `adm2` vérifie « Accorder une remise » de 18 % sur AUTO-PART-GN pour `agent.matoto` : refusé, la raison nomme la convention (15 %), source Convention.
7. `adm2` vérifie « Émettre » une valeur de 350 000 000 : autorisé, limite 400 000 000 (délégation de l'utilisateur).
8. Aucune erreur JavaScript non capturée.

- [ ] **Step 1:** écrire le script et l'ADR-0028 :
  - Keycloak comme source des identités et des rôles, et l'annuaire comme port ;
  - rattachements et délégations dans la plateforme ;
  - délégations datées, immuables, à double validation ;
  - combinaison au plus restrictif et vérification « puis-je ? » ;
  - mot de passe temporaire rendu une fois ;
  - ce qui est reporté : notifications (1H), délégations de sinistres détaillées (phase 3), comptes d'encaissement et bordereaux (phase 3).
- [ ] **Step 2:** lancer la pile complète, puis `pnpm e2e:organization`, `pnpm e2e:circuit` et `pnpm e2e:referentials` ; chaque étape doit être ✔.
- [ ] **Step 3:** documentation : plan directeur 0.11, état d'avancement (1G), README.
- [ ] **Step 4:** commit `test(e2e): parcours de l'organisation ; docs: ADR-0028`.

## Closing checks

- `cd backend && ./mvnw -B -q verify` : succès, aucun test en échec.
- `cd tools/spectral && npm run -s lint && npm test` : aucune alerte.
- `cd frontend/packages/api-client && pnpm -s check-generated` : « Types d'API à jour. »
- `cd frontend && pnpm verify && CHROMIUM_EXECUTABLE=/opt/pw-browsers/chromium pnpm budget` : succès, budgets tenus.
- `cd tools/docs-site && npm run -s build` : succès.
