# Phase 2I — Émission du contrat, conditions particulières et quittance : plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Fermer la boucle de la vente au guichet. Sur un devis prêt à émettre et payé, l'agent émet le contrat en une seule transaction :
- numéro de police `POL-…`, période de garantie qui commence au plus tôt au paiement confirmé ;
- quittance `QUI-…` lettrée sur le paiement ;
- conditions particulières et quittance produites en PDF, dans la langue du client, et leurs empreintes ajoutées au dossier de preuve du devis.

Le devis passe « Converti en contrat ». La souscription gagne une page « Contrat » (documents à télécharger) et une liste des contrats.

**Architecture :**
- Module `policy` (schéma `policy`) : le contrat. Il naît d'un devis par `bindQuote`, dépend de `quote`, `billing`, `party`, `org`, `document` et `evidence`, et aucun d'eux ne dépend de lui.
- Module `document` (schéma `document`) : il rend un contenu structuré en PDF (Apache PDFBox) et stocke les octets avec leur empreinte SHA-256.
- La quittance appartient à `billing` (§8.2) : table `billing.invoice`.
- Le devis gagne l'état `BOUND` et la référence du contrat, posés par `QuoteService.bind` dans la transaction d'émission.
- Contrats d'API :
  - nouveau `policy.yaml` : `bindQuote`, `listPolicies`, `getPolicy`, `getPolicyDocument` ;
  - `quote.yaml` reçoit l'état `BOUND` et le lien `policy`.

**Tech Stack :**
- Backend : Java 25, Spring Boot 4.2, Spring Modulith, Jackson 3, JdbcClient, Flyway, PostgreSQL 18, Apache PDFBox 3.
- Frontend : React 19, TanStack Query 5, MSW, vitest, pnpm/nx.
- E2E : Playwright.

**Spec :** `docs/PLAN-DIRECTEUR.md` :
- §5.1, étape 11 (« Émettre le contrat : numéro de police, conditions particulières, signatures, attestation, quittance ») ;
- §5.4 : prise d'effet au plus tôt à l'horodatage du paiement confirmé ; la règle guinéenne est à confirmer ⚠️ ;
- §5.5 : documents, langues fr/en, marque du locataire, dossier de preuve ;
- §5.6 : contrat `IN_FORCE` à l'émission payée ;
- §5.8 : quittance, prime nette, accessoires, taxes, arrondi, lettrage ;
- §8.2 : modules `policy`, `billing` et `document`, événements `policy.issued` et `quote.converted` ;
- §8.3 : contrat et quittance dans la même transaction ;
- §9 : `POST /api/v1/quotes/{id}/bind`, `GET /api/v1/policies/{id}` ;
- ADR-0036 et ADR-0037.

## Global Constraints

- **Build et migrations :**
  - Build Maven (`./mvnw`), jamais Gradle.
  - Migrations :
    - `document/V2026_12_24_2200__documents.sql` ;
    - `billing/V2026_12_24_2210__quittances.sql` ;
    - `quote/V2026_12_24_2220__conversion.sql` ;
    - `policy/V2026_12_24_2230__contrats.sql`.
  - Les nouveaux dossiers vont dans les `locations` Flyway de `application.yml` et de `application-dev.yml`.
  - Apache PDFBox `3.0.x` : version en propriété du `pom.xml` parent, gérée dans `dependencyManagement`.
- **Numérotation :** contrat `POL-<année>-<n sur 6 chiffres>`, quittance `QUI-<année>-<n sur 6 chiffres>`, par locataire et par année, sans doublon (compteur verrouillé, comme `REC-`).
- **Préconditions de l'émission :**
  - le devis est `READY_TO_BIND` ;
  - une demande de paiement `CONFIRMED` existe pour son échéance 1 ; sinon 409 `PAYMENT_REQUIRED` (nouveau code d'erreur, 409, non réessayable) ;
  - `If-Match` porte l'ETag du devis ;
  - rôles `UNDERWRITER` ou `TENANT_ADMIN` ; le courtier reçoit 403 ;
  - un devis déjà converti donne 409 `INVALID_STATE_TRANSITION` ; un seul contrat par devis (index unique).
- **Période :**
  - `startsAt` = le plus tardif de la date d'effet du devis à 00:00 UTC et de l'horodatage du paiement confirmé ;
  - `endsOn` (dernier jour couvert, inclus) = date de `startsAt` + `termMonths` − 1 jour ;
  - les pays du P0 sont tous à UTC+0.
- **État du contrat :**
  - stocké : `IN_FORCE` seul à ce lot ;
  - lu : `EXPIRED` quand `endsOn` est passé (non stocké, comme le devis).
- **Le contrat fige le prix du devis**, sans retarification : formule, options, garanties, quittance du pack et échéancier.
- **Quittance :**
  - une quittance par contrat à ce lot, celle de l'échéance 1, montants tirés de l'échéancier figé (ou du total sans échéancier) ;
  - état `PAID`, lettrée sur la demande de paiement : référence `PAI-…`, moyen, transaction, date du paiement ;
  - les échéances suivantes restent dans l'échéancier du contrat.
- **Documents :**
  - `POLICY_SCHEDULE` (conditions particulières) et `INVOICE` (quittance), en PDF, dans la langue préférée du client (`fr` ou `en`) ;
  - police standard Helvetica (WinAnsi) : un caractère hors de cette table devient `?`, l'espace fine insécable devient une espace insécable ;
  - montants écrits « 1 234 567 GNF » ;
  - l'en-tête porte le nom de marque du locataire (`Brand.displayName`).
  - Stockés dans `document.document` (octets, SHA-256, taille, type `application/pdf`, nom `POL-…-conditions-particulieres.pdf` et `QUI-…-quittance.pdf`).
  - Le dossier de preuve du devis reçoit l'étape `POLICY_ISSUED` (documents : type, titre, empreinte), avec le contrat, la quittance et le paiement.
- **Journal :** `policy.issued` (type d'objet `POLICY`) et `quote.bound`.
- **Lecture des contrats :** rôles `UNDERWRITER`, `BROKER` et `TENANT_ADMIN`, comme les devis (le périmètre par organisation est reporté).
- **API :**
  - `bindQuote` : POST `/api/v1/quotes/{id}/bind`, `Idempotency-Key`, `If-Match`, 201 avec `Location`, `high` ;
  - `listPolicies` : GET `/api/v1/policies`, `cursor`, `limit`, `partyId`, `quoteId` ;
  - `getPolicy` : GET `/api/v1/policies/{id}`, ETag ;
  - `getPolicyDocument` : GET `/api/v1/policies/{id}/documents/{documentId}`, `application/pdf`, `Content-Disposition`.
- **Devis :** état `BOUND`, champ `policy` `{ id, number }`, action `bind`. L'action `bind` ne dépend que de l'état et du rôle ; l'écran exige en plus un paiement confirmé.
- **Libellés :** en français et en anglais.
- **Suite :** prochain ADR 0038 ; plan directeur 0.22.

## Review Focus

1. Deux émissions simultanées du même devis ne créent qu'un contrat, une quittance et un jeu de documents. Les numéros `POL-` et `QUI-` ne se répètent jamais.
2. Un paiement confirmé après la date d'effet décale le début de la garantie à l'heure du paiement, jamais avant.
3. Un devis sans paiement confirmé (en attente, rejeté, échoué) ne s'émet pas : 409 `PAYMENT_REQUIRED`.
4. Un nom de client qui contient des caractères hors de la police (« Ŋ », emoji) ne fait pas échouer l'émission.
5. Un document n'est lisible que dans son locataire et par les rôles de lecture : un identifiant d'un autre contrat ou d'un autre locataire donne 404.

---

### Task 1 : Module `document` — rendu PDF et stockage

**Files :**
- Create :
  - `db/migration/document/V2026_12_24_2200__documents.sql` ;
  - `document/{package-info,DocumentContent,DocumentBlock,StoredDocument,Documents,DocumentRepository,PdfRenderer}.java` ;
  - test `document/DocumentsTest.java`.
- Modify : `backend/pom.xml` (propriété `pdfbox.version`, `dependencyManagement`), `core-platform/pom.xml` (`pdfbox`), `application.yml` et `application-dev.yml` (`locations`).

**Interfaces :**
- Produces :
  - `DocumentContent(String language, String brand, String title, String reference, List<DocumentBlock> blocks)` ;
  - `DocumentBlock` scellé :
    - `Heading(String text)` ;
    - `Paragraph(String text)` ;
    - `Facts(List<Fact(label, value)>)` ;
    - `Table(List<String> columns, List<List<String>> rows)` ;
  - `Documents.generate(String subjectType, UUID subjectId, String kind, String fileName, DocumentContent content, Instant at, String createdBy)` → `StoredDocument(id, subjectType, subjectId, kind, fileName, mediaType, size, sha256, createdAt, createdBy)` ;
  - `Documents.content(UUID id)` → `Optional<byte[]>` ;
  - `Documents.list(String subjectType, UUID subjectId)` → `List<StoredDocument>`.

- [ ] **Step 1 :** tests `DocumentsTest` :
  - `le_pdf_contient_le_titre_les_faits_et_le_tableau` (relu avec `PDFTextStripper`) ;
  - `l_empreinte_est_celle_des_octets_stockes` ;
  - `un_caractere_hors_police_ne_fait_pas_echouer_le_rendu` (« Ŋ », « 😀 », espace fine) ;
  - `un_document_d_un_autre_locataire_est_introuvable` ;
  - `un_long_tableau_continue_sur_une_nouvelle_page`.
- [ ] **Step 2 :** échec attendu.
- [ ] **Step 3 :** implémentation (A4, marges 40 pt, retour à la ligne des cellules, en-tête marque, référence et numéro de page). Le module ne dépend que du noyau.
- [ ] **Step 4 :** `./mvnw -B -q -pl core-platform test -Dtest='DocumentsTest,ModularityTest'` : succès.
- [ ] **Step 5 :** commit `feat(document): rendu PDF et stockage des documents générés`.

### Task 2 : Contrat émis depuis le devis payé, quittance

**Files :**
- Create :
  - `db/migration/billing/V2026_12_24_2210__quittances.sql` ;
  - `db/migration/quote/V2026_12_24_2220__conversion.sql` ;
  - `db/migration/policy/V2026_12_24_2230__contrats.sql` ;
  - `billing/{Invoice,InvoiceStatus,InvoiceRepository,Invoices}.java` ;
  - `policy/{package-info,Policy,PolicyStatus,PolicyRepository,PolicyService,PolicyFilter}.java` ;
  - test `policy/PolicyServiceTest.java`.
- Modify :
  - `QuoteStatus` (`BOUND`), `Quote` (`policyId`, `policyNumber`), `QuoteRepository`, `QuoteService` (`bind`, actions, libellés) ;
  - `PaymentService` (`confirmedPayment(UUID quoteId)` → `Optional<PaymentRequest>`) ;
  - `ErrorCode` (`PAYMENT_REQUIRED`) ;
  - `application*.yml` (`locations`).

**Interfaces :**
- Consumes : `QuoteService.find`, `PaymentService.confirmedPayment`, `PartyService.find`.
- Produces :
  - `PolicyService.bind(Actor, UUID quoteId, LongConsumer quotePrecondition)` → `Policy` ;
  - `PolicyService.find(Actor, UUID)` ;
  - `PolicyService.list(Actor, PolicyFilter(partyId, quoteId), int limit, String after)` ;
  - `PolicyService.history(Actor, UUID)` ;
  - `Policy(id, number, quoteId, quoteReference, partyId, partyName, productCode, versionNumber, plan, options, price (SalePrice), startsAt, endsOn, status, issuedAt, issuedBy, paymentRequestId, version)` et `effectiveStatus(LocalDate)` ;
  - `Invoices.issuePaid(String subjectType, UUID subjectId, String subjectLabel, SaleInstalment-like amounts, PaymentRequest payment, Instant at, String by)` → `Invoice(id, number, …, status PAID, paymentReference, paidAt)` ;
  - `Invoices.forSubject(String, UUID)` ;
  - `QuoteService.bind(Actor, UUID quoteId, UUID policyId, String policyNumber, LongConsumer precondition)` → `Quote` `BOUND`.

- [ ] **Step 1 :** tests `PolicyServiceTest` :
  - `l_agent_emet_le_contrat_d_un_devis_paye` (numéro, période, prix figé, devis `BOUND` avec la référence du contrat, quittance `PAID` lettrée) ;
  - `sans_paiement_confirme_409_payment_required` ;
  - `un_paiement_apres_la_date_d_effet_decale_le_debut` ;
  - `le_courtier_ne_peut_pas_emettre` ;
  - `un_devis_converti_ne_s_emet_pas_deux_fois` ;
  - `deux_emissions_simultanees_ne_creent_qu_un_contrat` ;
  - `les_numeros_de_contrat_et_de_quittance_se_suivent_par_annee`.
- [ ] **Step 2 :** échec attendu.
- [ ] **Step 3 :** implémentation. Verrou de ligne du devis pendant l'émission ; `policy.issued` et `quote.bound` au journal.
- [ ] **Step 4 :** `./mvnw -B -q -pl core-platform test -Dtest='PolicyServiceTest,Quote*Test,Payment*Test,OfflinePaymentTest,ModularityTest'` : succès.
- [ ] **Step 5 :** commit `feat(policy): émission du contrat depuis le devis payé et quittance lettrée`.

### Task 3 : Conditions particulières et quittance en PDF, dossier de preuve

**Files :**
- Create : `policy/PolicyDocuments.java` (contenu des deux documents en fr et en), test `policy/PolicyDocumentsTest.java`.
- Modify : `PolicyService` (génération dans la transaction d'émission, étape de preuve `POLICY_ISSUED`), `Policy` (`documents`).

**Interfaces :**
- Consumes : `Documents.generate`, `EvidenceFiles.record`, `OrganizationService.brand()`.
- Produces :
  - `PolicyService.documents(Actor, UUID policyId)` → `List<StoredDocument>` ;
  - `PolicyService.document(Actor, UUID policyId, UUID documentId)` → `PolicyDocument(StoredDocument, byte[])`.

- [ ] **Step 1 :** tests `PolicyDocumentsTest` :
  - `les_conditions_particulieres_reprennent_le_contrat` (numéro, client, produit, formule, période, garanties, prime TTC, déclaration) ;
  - `la_quittance_detaille_la_prime_et_le_paiement` (prime nette, accessoires, taxes, arrondi, total, référence `PAI-`) ;
  - `un_client_anglophone_recoit_ses_documents_en_anglais` ;
  - `le_dossier_de_preuve_du_devis_garde_les_empreintes` (étape `POLICY_ISSUED`, empreintes égales à celles des documents stockés, intégrité vérifiée).
- [ ] **Step 2 :** échec attendu.
- [ ] **Step 3 :** implémentation.
- [ ] **Step 4 :** `./mvnw -B -q -pl core-platform test -Dtest='Policy*Test,DocumentsTest,Evidence*Test,ModularityTest'` : succès.
- [ ] **Step 5 :** commit `feat(policy): conditions particulières et quittance en PDF, empreintes au dossier de preuve`.

### Task 4 : Contrat d'API, contrôleur et client front

**Files :**
- Create :
  - `contracts/openapi/policy.yaml` ;
  - `policy/{PolicyController,PolicyViews}.java` ;
  - test `policy/PolicyApiTest.java`.
- Modify :
  - `contracts/openapi/quote.yaml` (`BOUND`, `policy`, `bind` dans les actions, exemples) ;
  - `QuoteViews` ;
  - inscriptions d'un nouveau contrat partout où les neuf autres sont listés : conformité, documents OpenAPI, générateur du client, site de documentation, Spectral ;
  - api-client : `client.ts`, `types.ts`, `index.ts`, `generated/policy.ts`, `client.test.ts`.

**Interfaces :**
- Produces (client front) :
  - `bindQuote(quoteId, etag)` → `PolicyWithEtag` ;
  - `listPolicies(query: { partyId?, quoteId? }, page)` → `Page<PolicySummary>` ;
  - `getPolicy(id)` → `PolicyWithEtag` ;
  - `policyDocument(policyId, documentId)` → `Blob`.
  - Types `Policy`, `PolicySummary`, `PolicyDocument`, `Invoice`, `PolicyStatus` ; `QuoteStatus` reçoit `BOUND` ; `Quote.policy?: { id, number }`.

- [ ] **Step 1 :** tests `PolicyApiTest` :
  - `emettre_le_devis_paye_renvoie_201_et_le_contrat` (`Location`, ETag, quittance, documents) ;
  - `sans_if_match_428_et_sans_paiement_409` ;
  - `le_courtier_lit_le_contrat_mais_ne_l_emet_pas` ;
  - `le_document_se_telecharge_en_pdf` (`Content-Type`, `Content-Disposition`, octets `%PDF`) ;
  - `la_liste_filtre_par_client_et_pagine`.
  - Client : `emet_un_contrat_et_telecharge_ses_documents`.
- [ ] **Step 2 :** échec attendu.
- [ ] **Step 3 :** implémentation ; génération des types (`pnpm -s generate`).
- [ ] **Step 4 :** vérifications :
  - `./mvnw -B -q -pl core-platform test -Dtest='PolicyApiTest,QuoteApiTest,ContractConformanceTest,OpenApiDocumentsTest'` ;
  - Spectral ;
  - `pnpm -s check-generated && pnpm -s typecheck && npx vitest run` dans `api-client`.
  - Tout passe.
- [ ] **Step 5 :** commit `feat(api): contrat policy, émission et documents du contrat`.

### Task 5 : Souscription — émission, page Contrat et liste

**Files :**
- Create :
  - `mfe-subscription/src/policies/{PolicyPage,PolicyListPage,PolicyTable,policy-fixtures}.tsx|ts` ;
  - test `policies/policy.test.tsx`.
- Modify :
  - `quotes/QuotePage.tsx` : panneau « Émission » sur un devis prêt à émettre et payé ; bandeau « Converti en contrat » avec le lien ;
  - `quotes/PaymentPanel.tsx` : expose le paiement confirmé ;
  - `quotes/labels.ts` (`BOUND`), `clients/PartyPage.tsx` (section « Contrats »), `App.tsx` (routes `contrats`, `contrats/:id`, lien « Contrats ») ;
  - `i18n.ts` (fr, en) ;
  - les tests des devis touchés.

**Interfaces :**
- Consumes : client front de la tâche 4.

- [ ] **Step 1 :** tests :
  - `l_agent_emet_le_contrat_du_devis_paye_et_arrive_sur_le_contrat` ;
  - `sans_paiement_confirme_le_bouton_n_apparait_pas` ;
  - `la_page_contrat_affiche_periode_quittance_et_documents` ;
  - `le_document_se_telecharge` ;
  - `la_fiche_client_liste_ses_contrats` ;
  - `la_liste_des_contrats_pagine`.
- [ ] **Step 2 :** échec attendu.
- [ ] **Step 3 :** implémentation.
- [ ] **Step 4 :** vitest du projet, `tsc --noEmit`, `pnpm verify`, budget : succès.
- [ ] **Step 5 :** commit `feat(subscription): émission du contrat, page Contrat et liste des contrats`.

### Task 6 : Parcours, ADR-0038 et documentation

**Files :**
- Modify : `frontend/scripts/e2e-subscription.mjs` (émission du devis payé en espèces, page contrat, téléchargement du PDF, lecture par le courtier) ; `docs/adr/README.md` ; `docs/PLAN-DIRECTEUR.md` (0.22) ; `docs/ETAT-AVANCEMENT.md`.
- Create : `docs/adr/0038-emission-contrat.md`.

- [ ] **Step 1 :** étapes E2E écrites ; `node --check`.
- [ ] **Step 2 :** pile complète, quatre parcours : succès.
- [ ] **Step 3 :** ADR et documents ; `cd tools/docs-site && npm run -s build` : succès.
- [ ] **Step 4 :** commit `test(e2e): émission du contrat ; docs: ADR-0038`.

## Closing checks

- `cd backend && ./mvnw -B -q verify` : succès.
- `cd tools/spectral && npm run -s lint && npm test` : aucun constat.
- `cd frontend/packages/api-client && pnpm -s check-generated` : « Types d'API à jour. »
- `cd frontend && pnpm verify`, puis `CHROMIUM_EXECUTABLE=/opt/pw-browsers/chromium pnpm budget` : succès.
- `cd tools/docs-site && npm run -s build` : succès.
