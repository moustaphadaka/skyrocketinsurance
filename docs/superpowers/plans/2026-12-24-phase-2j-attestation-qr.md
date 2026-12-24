# Phase 2J — Attestation à QR code et vérification publique : plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** À l'émission du contrat, délivrer une attestation d'assurance numérotée avec un QR code menant à une page publique de vérification minimale, et permettre à l'administrateur de la révoquer.

**Architecture:** Nouveau module `attestation` (§8.2 : numérotation, QR codes), appelé par `policy` dans la transaction d'émission ; le module `document` gagne un bloc QR (ZXing). La vérification publique `GET /verify/attestations/{id}?s=` exige une signature HMAC de l'identifiant, retrouve le locataire par une table de correspondance hors RLS (comme `billing.payment_lookup`) et ne montre que le strict nécessaire (§5.9).

**Tech Stack:** Java 25, Spring Boot 4.2, Spring Modulith, JdbcClient, PostgreSQL 18 (RLS), PDFBox 3.0.8, ZXing 3.6.0, React 19, TanStack Query 5, MSW, vitest, Playwright.

**Spec:** `docs/PLAN-DIRECTEUR.md` — §5.9 (attestation numérique), §5.5 tableau des documents (« Attestation d'assurance : format réglementaire, numéro, QR code de vérification »), §8.2 (module `attestation`), §9 (`GET /api/v1/policies/{id}/attestation`, `GET /verify/attestations/{id}`), matrice des droits (« Émettre le contrat et l'attestation »), ADR-0038.

## Global Constraints

- Maven, pas Gradle ; Java 25 (`source /tmp/claude-0/s/846379751994/scratchpad/env.sh` avant `./mvnw`).
- Messages et libellés bilingues fr/en (`LocalizedMessage`, i18n du frontend).
- Numéros métier lisibles : `ATT-année-numéro` (compteur par locataire et par année, six chiffres).
- La page publique affiche uniquement : état (valide, pas encore valide, expirée, annulée), numéro, plaque, période, assureur. Jamais le nom ni le téléphone du client.
- Une signature absente ou fausse répond comme un identifiant inconnu (404), sans révéler l'existence de l'attestation.
- Toute opération du contrat : `operationId` = nom de la méthode Java ; composants partagés identiques entre contrats, autres composants préfixés `Attestation…`.
- Révocation : administrateur du locataire seulement, motif obligatoire, sous `If-Match` et `Idempotency-Key` ; journal `attestation.issued` et `attestation.revoked`.
- Aucune PR sans demande explicite ; commits réguliers sur `claude/suite-plan-directeur`.

## Review Focus

1. Une plaque ou un nom d'assureur contenant du HTML (`<script>`, guillemets) s'affiche échappé sur la page publique.
2. Une signature d'une autre attestation, tronquée ou modifiée d'un caractère donne 404, comme un identifiant inconnu.
3. Une attestation d'un autre locataire se vérifie (la page publique ne dépend pas d'un jeton) mais ses données ne fuient jamais dans les lectures authentifiées d'un autre locataire.
4. Le dernier jour couvert reste « valide » jusqu'à minuit UTC ; le lendemain, « expirée » ; avant la prise d'effet, « pas encore valide ».
5. Révoquer deux fois, ou avec une version périmée, est refusé (409, 412) ; la page publique montre « annulée » aussitôt.

---

### Task 1 : Bloc QR code dans les documents PDF

**Files :**
- Modify : `backend/pom.xml` (propriété `zxing.version` 3.6.0, `com.google.zxing:core` et `com.google.zxing:javase` en gestion de dépendances) ; `backend/core-platform/pom.xml` (`core` en compile, `javase` en test).
- Modify : `document/DocumentBlock.java` (bloc `QrCode(String payload, String caption)`), `document/PdfRenderer.java`.
- Test : `document/DocumentsTest.java`.

**Interfaces :**
- Produces : `DocumentBlock.QrCode(String payload, String caption)` ; le rendu dessine le code en carrés vectoriels (pas d'image), 40 mm de côté, légende dessous.

- [ ] **Step 1 :** test `le_qr_code_se_relit_et_renvoie_l_adresse` : un document avec `QrCode("https://verif.test/verify/attestations/0193…?s=abc", "Vérifier")` ; la page rendue à 150 dpi (`PDFRenderer`) se décode avec ZXing (`QRCodeReader`, `BufferedImageLuminanceSource`) en exactement la même adresse, et le texte extrait contient la légende.
- [ ] **Step 2 :** échec attendu (compilation : `QrCode` absent).
- [ ] **Step 3 :** implémentation : `QRCodeWriter` avec correction d'erreur M et marge de 4 modules, un rectangle rempli par module noir.
- [ ] **Step 4 :** `-Dtest='DocumentsTest,ModularityTest'` : succès.
- [ ] **Step 5 :** commit `feat(document): bloc QR code vectoriel dans les PDF`.

### Task 2 : Module attestation — numérotation, état, signature, révocation

**Files :**
- Create : `attestation/{package-info,Attestation,AttestationStatus,AttestationRequest,AttestationProperties,AttestationRepository,Attestations,VerificationSignature,PublicAttestation,AttestationDocuments}.java` ; migration `db/migration/attestation/V2026_12_24_2300__attestations.sql` ; dossier Flyway `attestation` dans `application.yml` et `application-dev.yml` ; propriété `skyrocket.attestation.verification-key` (clé de développement dans `application-dev.yml` et la configuration de test).
- Test : `attestation/AttestationsTest.java`.

**Interfaces :**
- Consumes : `Documents.generate(...)` et `DocumentBlock.QrCode` (T1), `ApiProperties.baseUrl()`, `AuditLog`, `TenantContext.callAs`.
- Produces :
  - `record AttestationRequest(UUID policyId, String policyNumber, String holder, String plate, String product, Instant startsAt, LocalDate endsOn, String insurer, String language)` ;
  - `record Attestation(UUID id, String number, UUID policyId, String policyNumber, String holder, String plate, String product, Instant startsAt, LocalDate endsOn, String insurer, Instant issuedAt, String issuedBy, Instant revokedAt, String revokedBy, String revocationReason, long version)` avec `status(Instant now)` ;
  - `enum AttestationStatus { VALID, NOT_YET_VALID, EXPIRED, REVOKED }` ;
  - `Attestations.issue(Actor, AttestationRequest)` → `Issued(Attestation attestation, StoredDocument document)`, `@Transactional(MANDATORY)` ; document de sujet `POLICY`, type `ATTESTATION` ;
  - `Attestations.forPolicy(Actor, UUID policyId)` → `Optional<Attestation>` (rôles de lecture des contrats) ;
  - `Attestations.revoke(Actor, UUID id, LongConsumer precondition, String reason)` → `Attestation` ;
  - `Attestations.verificationUrl(Attestation)` → `String` (`{api.base-url}/verify/attestations/{id}?s={signature}`) ;
  - `Attestations.verify(UUID id, String signature)` → `Optional<PublicAttestation>` (hors locataire) ;
  - `record PublicAttestation(String number, AttestationStatus status, String plate, Instant startsAt, LocalDate endsOn, String insurer, Instant revokedAt)`.

- [ ] **Step 1 :** tests :
  - `l_attestation_est_numerotee_et_porte_son_document` (`ATT-2027-000001`, puis `…000002` ; document `ATTESTATION` lié au contrat ; journal `attestation.issued`) ;
  - `l_etat_suit_la_periode` (avant la prise d'effet `NOT_YET_VALID` ; le dernier jour à 23:59 UTC `VALID` ; le lendemain `EXPIRED`) ;
  - `la_verification_exige_la_bonne_signature` (bonne signature : données publiques sans le nom du client ; signature d'une autre attestation, tronquée ou modifiée : vide ; identifiant inconnu : vide) ;
  - `la_verification_retrouve_le_locataire_sans_jeton` (appel sans `TenantContext`) ;
  - `seul_l_administrateur_revoque_avec_un_motif` (agent : 403 ; motif vide : 400 ; deux fois : 409 `INVALID_STATE_TRANSITION` ; après révocation `REVOKED` et journal `attestation.revoked`) ;
  - `le_pdf_contient_le_qr_code_de_verification` (le QR décodé est `verificationUrl`).
- [ ] **Step 2 :** échec attendu.
- [ ] **Step 3 :** implémentation. Table `attestation.attestation` (RLS par locataire, contrainte de cohérence de la révocation), `attestation.attestation_counter`, `attestation.attestation_lookup (id, tenant_id)` sans RLS. Signature : HMAC-SHA256 de l'identifiant, 16 premiers octets en base64url, comparaison à temps constant. PDF bilingue : numéro, contrat, assuré, véhicule (« Non renseignée » sans plaque), produit, période, assureur, date de délivrance, QR code et adresse en clair.
- [ ] **Step 4 :** `-Dtest='AttestationsTest,DocumentsTest,ModularityTest'` : succès.
- [ ] **Step 5 :** commit `feat(attestation): attestation numérotée, signée et révocable`.

### Task 3 : Attestation délivrée à l'émission du contrat

**Files :**
- Modify : `policy/PolicyService.java` (appel de `Attestations.issue` dans `issue()`, plaque lue dans la réponse `immatriculation` du devis, document joint au dossier de preuve) ; `db/dev-seed/V2026_12_24_2310__immatriculation_dev.sql` (question facultative « Immatriculation » à l'étape Véhicule d'Auto Particulier 0.1).
- Test : `policy/PolicyServiceTest.java`, `policy/PolicyDocumentsTest.java`.

**Interfaces :**
- Consumes : `Attestations.issue`, `Attestations.forPolicy` (T2).
- Produces : `PolicyService.attestation(Actor, UUID policyId)` → `Optional<Attestation>` (la révocation passe par `Attestations.revoke`).

- [ ] **Step 1 :** tests :
  - `l_emission_delivre_l_attestation_avec_la_plaque` (réponse `immatriculation` « RC-4521-AB » → attestation à cette plaque, période du contrat, assureur = marque) ;
  - `sans_immatriculation_l_attestation_est_delivree_sans_plaque` ;
  - `le_dossier_de_preuve_garde_trois_empreintes` (conditions particulières, quittance, attestation).
- [ ] **Step 2 :** échec attendu.
- [ ] **Step 3 :** implémentation.
- [ ] **Step 4 :** `-Dtest='Policy*Test,AttestationsTest,Evidence*Test,ModularityTest'` : succès.
- [ ] **Step 5 :** commit `feat(policy): attestation délivrée à l'émission du contrat`.

### Task 4 : API, page publique de vérification et client front

**Files :**
- Create : `contracts/openapi/attestation.yaml` ; `attestation/AttestationController.java`, `attestation/AttestationViews.java`, `attestation/VerificationController.java`, `attestation/VerificationPage.java`.
- Modify : `common/security/SecurityConfig.java` (`/verify/attestations/*` public en GET) ; `frontend/packages/api-client/src/{types,client,index}.ts`, `client.test.ts`.
- Test : `attestation/AttestationApiTest.java`, `attestation/VerificationApiTest.java`.

**Interfaces :**
- Produces (API) :
  - `GET /api/v1/policies/{id}/attestation` — `getPolicyAttestation`, `ETag`, 404 sans attestation ;
  - `POST /api/v1/attestations/{id}/revocation` — `revokeAttestation`, corps `{reason}`, `If-Match`, `Idempotency-Key`, risque `high` ;
  - `GET /verify/attestations/{id}?s=` — `verifyAttestation`, sans authentification : `application/json` (vue publique) ou `text/html` (page minimale, langue par `Accept-Language`), en-têtes `Cache-Control: no-store`, `X-Robots-Tag: noindex`, `Referrer-Policy: no-referrer`, `Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'` ; 404 sinon.
- Produces (client front) : `getPolicyAttestation(policyId)` → `AttestationWithEtag` ; `revokeAttestation(id, etag, reason)` → `AttestationWithEtag`.

- [ ] **Step 1 :** tests :
  - `l_attestation_du_contrat_se_lit_avec_son_adresse_de_verification` (agent et courtier ; lien `revoke` pour l'administrateur seulement) ;
  - `l_administrateur_revoque_sous_if_match` (428 sans, 412 périmé, 200 et état `REVOKED`) ;
  - `la_verification_publique_repond_sans_jeton_en_json_et_en_html` (JSON minimal sans le nom du client ; HTML en français et en anglais) ;
  - `une_signature_fausse_donne_404` ;
  - `la_page_echappe_le_html_de_la_plaque` ;
  - client : `lit_et_revoque_l_attestation`.
- [ ] **Step 2 :** échec attendu.
- [ ] **Step 3 :** implémentation ; `pnpm -s generate` crée `generated/attestation.ts`.
- [ ] **Step 4 :** `-Dtest='Attestation*Test,VerificationApiTest,ContractConformanceTest,OpenApiDocumentsTest'`, Spectral, `check-generated`, `typecheck`, vitest du client : succès.
- [ ] **Step 5 :** commit `feat(api): attestation du contrat, révocation et vérification publique`.

### Task 5 : Souscription — section Attestation de la page Contrat

**Files :**
- Create : `mfe-subscription/src/policies/AttestationPanel.tsx`.
- Modify : `policies/PolicyPage.tsx` (section, libellé du document `ATTESTATION`), `policies/policy-fixtures.ts`, `i18n.ts`.
- Test : `policies/attestation.test.tsx`.

- [ ] **Step 1 :** tests :
  - `la_page_contrat_montre_l_attestation_valide_et_son_lien_de_verification` ;
  - `l_administrateur_revoque_l_attestation_avec_un_motif` ;
  - `l_agent_ne_voit_pas_la_revocation` ;
  - `une_attestation_annulee_affiche_le_motif`.
- [ ] **Step 2 :** échec attendu.
- [ ] **Step 3 :** implémentation.
- [ ] **Step 4 :** vitest du projet, `tsc --noEmit`, `pnpm verify`, budget : succès.
- [ ] **Step 5 :** commit `feat(subscription): attestation, vérification et révocation sur la page Contrat`.

### Task 6 : Parcours, ADR-0039 et documentation

**Files :**
- Modify : `frontend/scripts/e2e-subscription.mjs` (immatriculation saisie ; attestation sur la page du contrat ; page publique ouverte sans connexion : « Attestation valide », plaque, assureur, sans le nom du client ; révocation par `adm` ; la page publique affiche « Attestation annulée ») ; `docs/adr/README.md` ; `docs/PLAN-DIRECTEUR.md` (0.23) ; `docs/ETAT-AVANCEMENT.md`.
- Create : `docs/adr/0039-attestation-qr-code.md`.

- [ ] **Step 1 :** étapes E2E écrites ; `node --check`.
- [ ] **Step 2 :** pile complète, quatre parcours : succès.
- [ ] **Step 3 :** ADR et documents ; `cd tools/docs-site && npm run -s build` : succès.
- [ ] **Step 4 :** commit `test(e2e): attestation et vérification publique ; docs: ADR-0039`.

## Closing checks

- `cd backend && ./mvnw -B -q verify` : succès.
- `cd tools/spectral && npm run -s lint && npm test` : aucun constat.
- `cd frontend/packages/api-client && pnpm -s check-generated` : « Types d'API à jour. »
- `cd frontend && pnpm verify`, puis `CHROMIUM_EXECUTABLE=/opt/pw-browsers/chromium pnpm budget` : succès.
- `cd tools/docs-site && npm run -s build` : succès.
