# Phase 2N — Espace client : connexion par code, contrats, attestations et documents — Plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Ouvrir au client un espace en ligne aux couleurs de son assureur, en français ou en anglais : il se connecte par un code à usage unique reçu par WhatsApp ou SMS sur son téléphone, peut faire confiance à son appareil, et consulte ses contrats, leur attestation (état et lien de vérification), leurs documents (conditions particulières, quittance, attestation), leurs quittances et leurs paiements.

**Architecture:** Un nouveau module `portal` porte la connexion des clients et l'API `/api/v1/portal/**`, servie par une chaîne de sécurité distincte : jetons courts signés par la plateforme (HMAC-SHA256, clé par variable d'environnement), jamais acceptés ailleurs, et jetons Keycloak jamais acceptés sur le portail. Le locataire vient du code de l'adresse (`/api/v1/portal/{tenant}/…` avant connexion, revendication `tenant_id` après) ; un annuaire sans RLS (`org.tenant_directory`) relie le code au locataire. Le client est identifié par son téléphone vérifié : la session couvre les fiches du locataire dont c'est le téléphone principal. Le module lit les contrats par des lectures publiques de `policy` et `billing` bornées à un ensemble de fiches (`CustomerScope`), sans rôle du back-office : aucun rôle nouveau n'ouvre l'API des agents, et un contrat hors de ces fiches est introuvable. Côté front, `mfe-customer-portal` est une application publique légère, chargée sans le shell du back-office.

**Tech Stack:** Java 25, Spring Boot 4.2 (Spring Security 7, `NimbusJwtEncoder`/`NimbusJwtDecoder` à clé secrète), JdbcClient, PostgreSQL 18 (RLS), React 19 + TanStack Query, Rsbuild, msw, Playwright.

**Spec:** `docs/PLAN-DIRECTEUR.md` §5.12 (espace client), §8.5 (`mfe-customer-portal` : application publique légère, aux couleurs du locataire), §8.8 (connexion par code à usage unique et appareil de confiance, protection anti-automatisation, limitation de débit), §2.3 et décision n°13 (espace client au lot 1), décision n°16 (double marque) ; ADR-0008 (Keycloak : « connexion par code à usage unique pour l'espace client » à compléter), ADR-0034 (codes), ADR-0041 (canal préféré, modèles sensibles).

## Global Constraints

- Maven uniquement ; `source /tmp/claude-0/s/846379751994/scratchpad/env.sh` avant `./mvnw`.
- Clés par variables d'environnement uniquement : `SKYROCKET_PORTAL_CODE_KEY` (HMAC des codes) et `SKYROCKET_PORTAL_TOKEN_KEY` (signature des jetons), base64 de 32 octets au moins ; sans elles, 503 `PORTAL_UNAVAILABLE` sur la connexion ; le profil dev porte des clés de développement.
- Code : 6 chiffres, conservé en empreinte HMAC-SHA256 seulement, valable 10 minutes, 5 essais ; modèle `PORTAL_SIGN_IN_CODE` sensible (expurgé dès l'envoi), routé comme les notifications (ADR-0041).
- Anti-énumération : un numéro inconnu reçoit la même réponse (202, même forme) qu'un numéro connu, sans message ; un code faux, un défi inconnu ou un numéro inconnu donnent la même erreur 400 `INVALID_SIGN_IN_CODE`.
- Limites : un envoi par numéro toutes les 60 s et 5 par heure ; 20 demandes par heure par adresse IP (empreinte) ; 429 `TOO_MANY_REQUESTS` avec `Retry-After`.
- Jeton client : 30 minutes, `iss`/`aud` `skyrocket-portal`, `sub` = téléphone E.164, `tenant_id` ; appareil de confiance : jeton aléatoire de 32 octets rendu une fois, gardé en SHA-256, valable 90 jours, révocable.
- Contrat d'un autre client, document d'un autre contrat, locataire de l'adresse différent de celui du jeton : 404 comme pour un identifiant inconnu.
- Réponses du portail : `Cache-Control: no-store`.
- Écrans et messages en français et en anglais ; operationId = nom de la méthode Java ; tests front msw ; pas de `prettier --write`.

## Review Focus

1. Numéro inconnu et numéro connu : même statut, même forme de réponse, aucun message pour l'inconnu — test dans la tâche 2.
2. Jeton Keycloak sur `/api/v1/portal/**` et jeton du portail sur l'API du back-office : 401 dans les deux cas — test dans la tâche 3.
3. Client A qui demande le contrat ou un document du client B du même locataire : 404 — test dans la tâche 4.
4. Appareil de confiance révoqué ou expiré : 401 `DEVICE_NOT_TRUSTED`, l'écran revient à la connexion par code — tests dans les tâches 3 et 6.
5. Défi épuisé (5 essais) : le bon code est refusé ensuite ; un nouveau code remplace l'ancien — test dans la tâche 2.

---

### Task 1: Annuaire des locataires et marque publique

**Files:**
- Create: migration `org/V2026_12_29_0900__annuaire_des_locataires.sql` (`org.tenant_directory(code text primary key, tenant_id uuid unique not null references org.tenant)`, sans RLS, `select` pour l'application ; rempli depuis `org.tenant` et par un déclencheur à l'insertion d'un locataire), `org/TenantDirectory.java` (public : `Optional<PublicBrand> brand(String code)` ; `PublicBrand(UUID tenantId, String code, String name, String primaryColor)`, marque du locataire ou nom et couleur par défaut), migration `portal/V2026_12_29_0910__espace_client.sql` (schéma `portal`, vide à ce stade), `portal/package-info.java` (module), `portal/PortalController.java` (`GET /api/v1/portal/{tenant}/brand` → `getPortalBrand`), `contracts/openapi/portal.yaml`
- Modify: `SecurityConfig` (route publique), `FlywayLocations` (emplacement `portal`), `ModularityTest` si besoin
- Test: `PortalBrandApiTest`, `ContractConformanceTest`

**Interfaces:**
- Produces: `TenantDirectory.brand(String code)` ; `TenantDirectory.tenantId(String code)` → `Optional<UUID>`.

- [ ] Tests RED : `la_marque_du_locataire_se_lit_sans_jeton` (nom, couleur, `Cache-Control: no-store`) ; `un_locataire_inconnu_donne_404` ; `sans_marque_enregistree_le_nom_du_locataire_et_la_couleur_par_defaut`.
- [ ] Implémenter ; vert (`PortalBrandApiTest`, `ContractConformanceTest`, `FlywayLocationsTest`, `ModularityTest`) ; Spectral ; commit `feat(portal): annuaire des locataires et marque publique`.

### Task 2: Connexion par code (service)

**Files:**
- Modify: migration `portal/V2026_12_29_0910__espace_client.sql` (`portal.sign_in_challenge` : id, tenant_id, phone, known, code_hash, channel, status `PENDING|VERIFIED|LOCKED|REPLACED`, attempts, ip_hash, created_at, expires_at, verified_at ; RLS par locataire ; index (tenant_id, phone, created_at) et (tenant_id, ip_hash, created_at)), `messaging/templates.json` (`PORTAL_SIGN_IN_CODE` v1, sensible, fr/en, modèle WhatsApp `portal_sign_in_code`, texte « … code 123456 … »), `party` (public : `PartyContacts.byPrimaryPhone(String e164)` → `List<PartyContact>` : id, displayName, preferredLanguage, preferredChannel, whatsapp), `notification` (règle de canal réutilisable, publique : `ClientChannels.route(PartyContact)` ou équivalent)
- Create: `portal/SignInService.java` (`Challenge start(UUID tenant, String phone, String ipHash)` ; `VerifiedPhone verify(UUID tenant, UUID challengeId, String code)`), `portal/PortalProperties.java` (`code-key`, `token-key`, durées), `portal/internal/ChallengeRepository.java`
- Modify: `ErrorCode` (`INVALID_SIGN_IN_CODE` 400, `SIGN_IN_CODE_EXPIRED` 409, `PORTAL_UNAVAILABLE` 503, `DEVICE_NOT_TRUSTED` 401), `application.yml` / `application-dev.yml`
- Test: `SignInServiceTest`

**Interfaces:**
- Produces: `Challenge(UUID id, Instant expiresAt, Instant resendAt)` ; `VerifiedPhone(UUID tenantId, String phone, List<UUID> partyIds)`.

- [ ] Tests RED : `un_numero_connu_recoit_un_code_par_son_canal_prefere` ; `un_numero_inconnu_recoit_la_meme_reponse_sans_message` ; `le_bon_code_verifie_le_numero` ; `un_code_faux_compte_un_essai_et_cinq_epuisent_le_defi` ; `un_code_perime_donne_409` ; `un_nouveau_code_remplace_l_ancien` ; `soixante_secondes_entre_deux_envois_et_cinq_par_heure` (429, `retryAfterSeconds`) ; `vingt_demandes_par_heure_par_adresse` ; `le_code_n_est_jamais_lisible_en_base` ; `sans_cle_la_connexion_est_indisponible` (503).
- [ ] Implémenter ; vert ; commit `feat(portal): connexion par code à usage unique`.

### Task 3: Jeton du client, chaîne de sécurité du portail, appareil de confiance

**Files:**
- Modify: migration `portal/V2026_12_29_0910__espace_client.sql` (`portal.trusted_device` : id, tenant_id, phone, token_hash unique, user_agent, created_at, last_used_at, expires_at, revoked_at ; RLS), `SecurityConfig` (chaîne `@Order(1)` sur `/api/v1/portal/**`, sans état, décodeur à clé secrète, routes publiques `brand`, `sign-in`, `sign-in/{id}/verify`, `sessions/device` ; la chaîne du back-office refuse les jetons du portail), `TenantResolutionFilter` (si besoin pour la revendication du portail)
- Create: `portal/PortalTokens.java` (`String issue(UUID tenant, String phone)`, `Instant expiresAt`), `portal/TrustedDevices.java` (`String trust(UUID tenant, String phone, String userAgent)`, `Optional<String> phoneOf(String token)`, `void revoke(String token)`), endpoints dans `PortalController` : `POST /api/v1/portal/{tenant}/sign-in` → 202 `startPortalSignIn` ; `POST /api/v1/portal/{tenant}/sign-in/{challengeId}/verify` → 200 `verifyPortalSignIn` (`accessToken`, `expiresAt`, `deviceToken` si `trustDevice`) ; `POST /api/v1/portal/{tenant}/sessions/device` → 200 `openPortalDeviceSession` ; `POST /api/v1/portal/sign-out` → 204 `signOutOfPortal` (révoque l'appareil donné)
- Test: `PortalSessionApiTest`, `PortalSecurityTest`

**Interfaces:**
- Consumes: `SignInService` (tâche 2), `TenantDirectory.tenantId` (tâche 1).
- Produces: `PortalSession(UUID tenantId, String phone)` résolue depuis le jeton (`PortalSession.current()`), pour la tâche 4.

- [ ] Tests RED : `le_bon_code_ouvre_une_session_de_trente_minutes` ; `faire_confiance_a_l_appareil_rend_un_jeton_d_appareil_une_fois` ; `l_appareil_de_confiance_rouvre_une_session_sans_code` ; `un_appareil_revoque_ou_expire_donne_401` ; `se_deconnecter_revoque_l_appareil` ; `un_jeton_keycloak_est_refuse_sur_le_portail` ; `un_jeton_du_portail_est_refuse_sur_le_back_office` ; `un_jeton_expire_ou_mal_signe_donne_401` ; `les_reponses_ne_sont_pas_mises_en_cache`.
- [ ] Implémenter ; vert ; Spectral ; commit `feat(portal): session du client et appareil de confiance`.

### Task 4: API de l'espace client : contrats, attestation, documents, quittances

**Files:**
- Create: `portal/PortalService.java` (`Me me()` ; `List<PortalPolicy> policies()` ; `PortalPolicyDetail policy(UUID id)` ; `PolicyDocument document(UUID policyId, UUID documentId)`), `portal/PortalViews.java`
- Modify: `PortalController` (`GET /api/v1/portal/me` `getPortalMe` ; `GET /api/v1/portal/policies` `listPortalPolicies` ; `GET /api/v1/portal/policies/{id}` `getPortalPolicy` ; `GET /api/v1/portal/policies/{id}/documents/{documentId}` `downloadPortalPolicyDocument`), `policy` (public : `CustomerScope(Set<UUID> partyIds)` ; `PolicyService.listForCustomer(CustomerScope)` ; `Optional<Policy> findForCustomer(CustomerScope, UUID id)` ; `invoicesForCustomer`, `documentsForCustomer`, `documentForCustomer`, `attestationForCustomer` — même filtre `party_id = any(:partyIds)` en SQL, aucun rôle), `billing.PaymentService.listForCustomer(CustomerScope, UUID quoteId)` (paiements confirmés du devis du contrat), `contracts/openapi/portal.yaml`
- Test: `PortalApiTest`, `ContractConformanceTest`

**Interfaces:**
- Produces: vues `PortalPolicy(id, number, product, status, holder, plate, startsAt, endsOn, totalPremium, currency, attestation{number,status})` ; détail avec `documents[{id, kind, title, mediaType, size, href}]`, `invoices[{number, status, total, currency, paidAt}]`, `payments[{reference, method, amount, currency, confirmedAt}]`, `attestation{number, status, verificationUrl}` ; `me` : `phone` masqué et `parties[{id, displayName}]`.

- [ ] Tests RED : `le_client_liste_ses_contrats_et_seulement_les_siens` ; `un_role_du_back_office_n_est_pas_requis_ni_accorde` (le jeton du portail ne porte aucun rôle ; un utilisateur Keycloak sans rôle de lecteur reste refusé sur `/api/v1/policies`) ; `deux_fiches_au_meme_numero_voient_leurs_contrats` ; `le_detail_porte_attestation_documents_quittances_et_paiements` ; `le_document_se_telecharge_en_pdf` ; `le_contrat_d_un_autre_client_donne_404` ; `un_document_d_un_autre_contrat_donne_404` ; `le_locataire_de_l_adresse_doit_etre_celui_du_jeton`.
- [ ] Implémenter ; vert ; Spectral ; commit `feat(portal): contrats, attestation, documents et quittances du client`.

### Task 5: Client API front de l'espace client

**Files:**
- Create: `frontend/packages/api-client/src/generated/portal.ts` (généré), `frontend/packages/api-client/src/portal.ts` (`createPortalClient({ baseUrl, tenant, getAccessToken })` : `getBrand`, `startSignIn(phone)`, `verifySignIn(challengeId, code, trustDevice)`, `openDeviceSession(deviceToken)`, `signOut(deviceToken?)`, `getMe`, `listPolicies`, `getPolicy`, `downloadDocument(href)`), exports
- Test: `portal.test.ts`

- [ ] Tests RED : chemins, corps et en-têtes de chaque appel ; problème 400/429 relayé avec `retryAfterSeconds` ; téléchargement en `Blob`.
- [ ] Implémenter ; `pnpm -s generate && pnpm -s check-generated` ; commit `feat(api-client): client de l'espace client`.

### Task 6: Application mfe-customer-portal : marque, langue et connexion

**Files:**
- Create: `frontend/apps/mfe-customer-portal` (package `@skyrocket/mfe-customer-portal`, Rsbuild sans Module Federation, port 3006, `PUBLIC_API_BASE_URL`) : `App.tsx` (routes `/:tenant/connexion`, `/:tenant/contrats`, `/:tenant/contrats/:id`), `brand.tsx` (marque lue à l'ouverture, couleur en variable CSS, titre du document), `session.ts` (jeton en `sessionStorage`, jeton d'appareil en `localStorage` seulement si le client fait confiance à l'appareil), `SignInPage.tsx` (téléphone → code ; « Faire confiance à cet appareil » ; renvoi après le délai ; erreurs sous le champ), `i18n.ts` (fr/en, sélecteur de langue)
- Modify: `application.yml` (origine `http://localhost:3006` dans `cors-allowed-origins`), `frontend/scripts/browser-support.mjs` (`dists.customerPortal`), budget (`customerPortal` : 150 Ko au démarrage)
- Test: `sign-in.test.tsx`, `brand.test.tsx`

- [ ] Tests RED : `la_page_prend_le_nom_et_la_couleur_du_locataire` ; `un_locataire_inconnu_le_dit` ; `le_telephone_puis_le_code_ouvrent_les_contrats` ; `un_code_faux_s_affiche_sous_le_champ` ; `trop_de_demandes_indique_le_delai` ; `l_appareil_de_confiance_rouvre_la_session_sans_code` ; `un_appareil_refuse_revient_a_la_connexion_par_code` ; `la_langue_se_change`.
- [ ] Implémenter ; `pnpm verify` ; budget ; commit `feat(customer-portal): connexion par code et appareil de confiance`.

### Task 7: Contrats, attestation, documents et quittances à l'écran

**Files:**
- Create: `ContractsPage.tsx` (liste : numéro, produit, immatriculation, période, état, attestation), `ContractPage.tsx` (détail ; attestation : numéro, état, lien « Vérifier l'attestation » ; documents à télécharger ; quittances ; paiements : référence, moyen, montant, date), déconnexion et « Oublier cet appareil »
- Test: `contracts.test.tsx`

- [ ] Tests RED : `la_liste_montre_les_contrats_du_client` ; `sans_contrat_la_page_le_dit` ; `le_detail_montre_l_attestation_et_son_lien` ; `un_document_se_telecharge` ; `les_quittances_et_les_paiements_sont_listes` ; `la_session_expiree_revient_a_la_connexion` ; `se_deconnecter_oublie_l_appareil_si_demande`.
- [ ] Implémenter ; `pnpm verify` ; budget ; commit `feat(customer-portal): contrats, attestation, documents et quittances`.

### Task 8: Parcours, ADR-0042, documentation

**Files:**
- Modify: `frontend/scripts/e2e-subscription.mjs` (à la fin : le client ouvre l'espace client de SKYROCKET, saisit son téléphone, lit le code dans la boîte de développement, fait confiance à l'appareil, voit son contrat et son attestation « Valide », télécharge ses conditions particulières ; une nouvelle page rouvre la session sans code ; la déconnexion oublie l'appareil), `.github/workflows` (build et parcours avec le portail), `docs/adr/0042-espace-client.md`, `docs/adr/README.md`, `docs/adr/0008-keycloak.md` (renvoi), `docs/PLAN-DIRECTEUR.md` (0.27), `docs/ETAT-AVANCEMENT.md`, `infra/docker-compose/README.md` (variables)
- [ ] Parcours complet vert ; `npm run -s build` du site ; commit `test(e2e): espace client ; docs: ADR-0042`.

## Closing checks

- `cd backend && ./mvnw -B -q verify` → exit 0.
- `cd tools/spectral && npm run -s lint && npm test` → aucune alerte.
- `cd frontend/packages/api-client && pnpm -s check-generated` → « Types d'API à jour. »
- `cd frontend && pnpm verify` ; `CHROMIUM_EXECUTABLE=/opt/pw-browsers/chromium pnpm budget` → tout ✔.
- `cd tools/docs-site && npm run -s build` → site généré.

Reportés (avec la règle retenue : « pièces » de l'espace client au lot 1 = documents du contrat à télécharger ; le dépôt suit la souscription en ligne) : paiement en ligne d'une échéance et carte bancaire (lot 1, avec les échéances suivantes) ; dépôt de pièces et réclamations depuis l'espace client ; déclaration et suivi des sinistres (phase 3) ; souscription en ligne (lot 2) ; acceptation d'un devis depuis l'espace client ; protection anti-automatisation par défi (CAPTCHA) au-delà des limites de débit ; liste et révocation des appareils de confiance par le client ; adresse propre à chaque locataire (domaine) ; logo dans la marque.
