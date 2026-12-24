# Phase 2B — Devis et révisions : plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Un souscripteur ou un courtier établit pour un client un devis sur une version de produit publiée, le tarife à la date d'effet, compare les formules, l'émet (numéro, révision, validité, prix figé) et le révise.

**Architecture:** Le module `product` expose un port `ProductOffers` à sa racine (offre d'une version publiée et tarification de vente), sans révéler ses paquets internes. Un nouveau module Spring Modulith `quote` (schéma `quote`, RLS) tient une ligne par révision, la numérotation par locataire et par année, l'instantané figé du prix et les transitions du §5.2 utiles au P0 (`DRAFT`, `PRICED`, `ISSUED`, `SUPERSEDED`, `CANCELLED`, `EXPIRED` calculé à la lecture). Les écrans vivent dans `mfe-subscription`.

**Tech Stack:** Java 25, Spring Boot 4.2, Spring Modulith, JdbcClient, Flyway, PostgreSQL 18 (RLS), Testcontainers ; React 19, TanStack Query 5, MSW, vitest ; Playwright (parcours).

**Spec:** `docs/PLAN-DIRECTEUR.md` §5.1 (étapes 5 « Tarifer » et 7 « Émettre le devis »), §5.2 (cycle de vie du devis et règles de gestion), §4.3 (tarification), §4.5 (quittance) ; ADR-0027 (durée, fractionnement), ADR-0030 (clients).

## Global Constraints

- Build Maven (`./mvnw`), jamais Gradle. Une migration Flyway par module, listée dans `application.yml` **et** `application-dev.yml` (`FlywayLocationsTest` le vérifie).
- Toute écriture sous `/api/v1/` exige `Idempotency-Key` sur POST ; une modification d'un devis existant exige `If-Match` (428 sans, 412 périmé).
- Rôles autorisés sur les devis et l'offre : `UNDERWRITER`, `BROKER`, `TENANT_ADMIN` ; tout autre rôle : 403 `ACCESS_DENIED`.
- Montants en chaînes décimales avec leur devise, comme `SimulationResult`. Messages d'erreur en français et en anglais.
- Composants OpenAPI partagés identiques octet pour octet entre contrats ; les schémas propres au devis sont préfixés `Quote` ou `Offer`.
- Le journal (`AuditTrail`) garde chaque transition, sans téléphone ni numéro de pièce du client.
- Microfrontend `mfe-subscription` : budget ≤ 250 Ko gzip à l'ouverture.

## Review Focus

1. Un devis `ISSUED` ne se modifie plus : `PUT`, tarification et émission rendent 409 `INVALID_STATE_TRANSITION` ; seule la révision crée une nouvelle ligne, et le prix figé de la révision émise reste identique octet pour octet.
2. Deux créations simultanées reçoivent deux numéros distincts ; une révision garde le numéro et incrémente la révision ; un autre locataire a sa propre suite.
3. Un devis émis dont la date de validité est passée se lit `EXPIRED` dès le lendemain, ne s'émet plus, mais se révise.
4. Une version suspendue ou retirée après la tarification : l'émission rend 409 `PRODUCT_NOT_SELLABLE`, la re-tarification aussi.
5. Le prix a changé entre la tarification et l'émission (pack modifié) : l'émission rend 409 `QUOTE_PRICE_CHANGED`, enregistre le nouveau prix et laisse le devis `PRICED`.

---

### Task 1: Offre de vente d'une version publiée

**Files:**
- Create : `backend/core-platform/src/main/java/com/skyrocket/core/product/ProductOffers.java`, `Offer.java`, `SaleRequest.java`, `SalePrice.java` (racine du module `product`)
- Modify : `product/studio/ProductStudioService.java` (méthode publique de tarification de vente réutilisant le cache et le pack daté), `product/CatalogController.java` (`GET /api/v1/products/{code}/versions/{version}/offer`), `contracts/openapi/catalog.yaml`, `shared-kernel/.../ErrorCode.java` (`PRODUCT_NOT_SELLABLE(409, false, "Produit non commercialisable", "Product not for sale")`)
- Test : `product/ProductOffersTest.java`, `product/ProductOfferApiTest.java`, `ErrorCodeTest`

**Interfaces:**
- Produces :
  - `ProductOffers.offer(String code, String version): Offer` ;
  - `ProductOffers.price(String code, String version, SaleRequest request): SalePrice`.
  - `Offer(productCode, LocalizedText productName, versionNumber, jurisdiction, currency, List<OfferPlan> plans, List<OfferVariable> variables, String termVariable, String instalmentVariable)`, avec `OfferPlan(code, LocalizedText name, List<OfferCoverage> coverages)`, `OfferCoverage(code, LocalizedText name, boolean included, boolean mandatoryByLaw)` et `OfferVariable(code, LocalizedText label, String type, List<String> values, BigDecimal minimum, BigDecimal maximum)`.
  - `SaleRequest(String plan, List<String> options, Map<String, JsonNode> inputs, LocalDate effectiveDate)`.
  - `SalePrice(currency, plan, List<SaleCoverage> coverages, BigDecimal netPremium, PackRef pack, SaleInvoice invoice, int termMonths, List<SaleInstalment> schedule)` : mêmes champs que `PricingResult`, sans la trace.
- Seule une version `PUBLISHED` se vend : `SUSPENDED` ou `WITHDRAWN` → 409 `PRODUCT_NOT_SELLABLE` ; inconnue → 404. La tarification applique le pack en vigueur à `effectiveDate` ; une saisie fausse → 400 avec pointeurs `/plan`, `/options/i`, `/inputs/x` ; un modèle non exécutable → 422 `PRICING_FAILED`.

- [ ] **Step 1:** tests :
  - `l_offre_d_une_version_publiee_liste_formules_garanties_et_variables` (formules dans l'ordre de la définition, garanties incluses ou optionnelles, variables avec type, valeurs et bornes, variables de durée et de fractionnement) ;
  - `tarifer_une_version_publiee_rend_la_quittance_du_pack_a_la_date_d_effet` ;
  - `une_version_suspendue_ou_inconnue_ne_se_vend_pas` ;
  - `une_saisie_fausse_rend_400_avec_ses_pointeurs` ;
  - API : `lire_l_offre_rend_200_pour_un_souscripteur_et_403_pour_un_concepteur` ;
  - `PRODUCT_NOT_SELLABLE` : statut 409, non rejouable, slug `product-not-sellable`.
- [ ] **Step 2:** échec attendu (classes absentes).
- [ ] **Step 3:** port, enregistrements, méthode de vente du studio, contrôleur et contrat (`getProductOffer`, schémas `Offer*`).
- [ ] **Step 4:** succès attendu ; Spectral ; `ContractConformanceTest`, `OpenApiDocumentsTest`, `ModularityTest`.
- [ ] **Step 5:** commit `feat(product): offre de vente et tarification d'une version publiée`.

### Task 2: Schéma des devis, numérotation et dépôt

**Files:**
- Create : `quote/package-info.java` (`@ApplicationModule(displayName = "Devis")`), `quote/QuoteStatus.java`, `quote/Quote.java`, `quote/QuoteRepository.java`, `resources/db/migration/quote/V2026_12_24_1100__devis.sql`
- Modify : `application.yml`, `application-dev.yml` (`classpath:db/migration/quote`)
- Test : `quote/QuoteRepositoryTest.java`, `quote/QuoteFixtures.java`

**Interfaces:**
- Produces :
  - `QuoteStatus` : `DRAFT`, `PRICED`, `ISSUED`, `SUPERSEDED`, `CANCELLED`, `EXPIRED` (ce dernier jamais stocké).
  - `Quote(id, number, revision, partyId, productCode, versionNumber, plan, options, inputs, effectiveDate, status, price (JsonNode, null avant tarification), total (TTC, null), currency, validUntil, issuedAt, issuedBy, supersededBy, createdAt, createdBy, updatedAt, updatedBy, version)` ; `Quote.effectiveStatus(LocalDate today)` rend `EXPIRED` pour un `ISSUED` dont `validUntil` est passée.
  - `QuoteRepository` : `nextNumber(int year): String` (« DEV-2026-000001 », suite par locataire et par année, `insert … on conflict do update … returning`) ; `insert` ; `update(Quote, long expectedVersion)` (`OptimisticLockingFailureException` si périmé) ; `find(UUID)` ; `list(QuoteFilter filter, int limit, String after)` avec `QuoteFilter(UUID partyId, Set<QuoteStatus> statuses, String createdBy)`.
- Tables `quote.quote` (unique `(tenant_id, number, revision)`, statut contraint aux cinq valeurs stockées) et `quote.counter (tenant_id, year, last)`, RLS forcée, droits de l'utilisateur applicatif select/insert/update.

- [ ] **Step 1:** tests :
  - `les_numeros_se_suivent_par_locataire_et_par_annee` ;
  - `ecrire_puis_relire_rend_le_devis_complet` ;
  - `modifier_avec_une_version_perimee_ne_change_rien` ;
  - `lister_filtre_par_client_statut_et_auteur` ;
  - `un_devis_emis_se_lit_expire_apres_sa_validite` ;
  - `un_autre_locataire_ne_voit_pas_le_devis`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** migration, enregistrements et dépôt.
- [ ] **Step 4:** succès attendu ; `FlywayLocationsTest`, `ModularityTest`.
- [ ] **Step 5:** commit `feat(quote): schéma des devis, numérotation et dépôt`.

### Task 3: Service des devis

**Files:**
- Create : `quote/QuoteService.java`, `quote/QuoteRequests.java`, `quote/QuoteProperties.java` (`skyrocket.quotes.validity-days`, 30 par défaut)
- Modify : `ErrorCode.java` (`QUOTE_PRICE_CHANGED(409, false, "Prix modifié depuis la tarification", "Price changed since pricing")`), `application.yml`
- Test : `quote/QuoteServiceTest.java`

**Interfaces:**
- Consumes : `ProductOffers` (tâche 1), `PartyService.find(Actor, UUID)` (2A), `AuditTrail`.
- Produces, `QuoteService`, rôles `UNDERWRITER`, `BROKER`, `TENANT_ADMIN` :
  - `create(Actor, QuoteInput)` → `DRAFT`, révision 1, numéro neuf ; `QuoteInput(partyId, productCode, versionNumber, plan, options, inputs, effectiveDate)` ; client inconnu → 400 `/partyId` ; formule ou option absente de l'offre → 400 `/plan`, `/options/i` ; date d'effet antérieure à aujourd'hui → 400 `/effectiveDate`.
  - `update(Actor, UUID, QuoteInput, LongConsumer precondition)` → `DRAFT` ou `PRICED` seulement, repasse `DRAFT` et efface le prix ; le client et le produit ne changent pas (400 `NOT_ALLOWED`).
  - `price(Actor, UUID, precondition)` → `PRICED` avec l'instantané `SalePrice` et la TTC.
  - `compare(Actor, UUID): List<PlanComparison>` → tarifie chaque formule de l'offre avec la saisie du devis, sans rien enregistrer ; `PlanComparison(plan, SalePrice price, LocalizedMessage error)`.
  - `issue(Actor, UUID, precondition)` → re-tarife ; TTC différente → enregistre le nouveau prix, reste `PRICED`, 409 `QUOTE_PRICE_CHANGED` ; sinon `ISSUED`, `validUntil` = aujourd'hui + `validity-days`, `issuedAt`, `issuedBy`.
  - `revise(Actor, UUID, precondition)` → depuis `ISSUED` ou `EXPIRED` : nouvelle ligne `DRAFT`, même numéro, révision + 1, même saisie ; l'ancienne passe `SUPERSEDED` avec `supersededBy`.
  - `cancel(Actor, UUID, precondition)` → depuis `DRAFT`, `PRICED` ou `ISSUED`.
  - `find`, `list(Actor, QuoteFilter, limit, after)`, `history(Actor, UUID)` (entrées d'audit du devis).
  - Toute autre transition → 409 `INVALID_STATE_TRANSITION` nommant l'état ; version périmée → 412.
  - Journal : `quote.created`, `quote.updated`, `quote.priced`, `quote.issued`, `quote.revised`, `quote.cancelled`, libellé « DEV-2026-000001 R1 ».

- [ ] **Step 1:** tests :
  - `creer_un_devis_lui_donne_un_numero_et_le_journalise` ;
  - `tarifer_fige_le_prix_et_modifier_le_risque_le_remet_en_brouillon` ;
  - `emettre_fige_la_validite_et_interdit_toute_modification` ;
  - `reviser_cree_la_revision_suivante_et_remplace_l_ancienne` ;
  - `un_prix_change_avant_l_emission_rend_409_avec_le_nouveau_prix` ;
  - `un_devis_expire_ne_s_emet_plus_mais_se_revise` ;
  - `une_version_retiree_ne_se_tarifie_ni_ne_s_emet` ;
  - `comparer_les_formules_tarife_chacune_sans_rien_enregistrer` ;
  - `abandonner_un_devis_le_termine` ;
  - `un_role_sans_souscription_est_refuse`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** service, validations et transitions.
- [ ] **Step 4:** succès attendu ; `ModularityTest`.
- [ ] **Step 5:** commit `feat(quote): cycle de vie du devis, émission et révisions`.

### Task 4: Contrat, API et client front des devis

**Files:**
- Create : `contracts/openapi/quote.yaml`, `quote/QuoteController.java`, `quote/QuoteViews.java`
- Modify : `frontend/packages/api-client/src/{generated/quote.ts,types.ts,index.ts,client.ts,testing.ts,client.test.ts}`, `generated/catalog.ts`
- Test : `quote/QuoteApiTest.java`, `client.test.ts`

**Interfaces:**
- Opérations : `listQuotes` (GET `/api/v1/quotes?party=&status=&mine=&cursor=&limit=`), `createQuote` (POST, 201, `Location`, `ETag`), `getQuote` (GET `/{id}`, `ETag`), `updateQuote` (PUT, `If-Match`), `priceQuote` (POST `/{id}/pricing`, `If-Match`), `compareQuotePlans` (POST `/{id}/plan-comparisons`), `issueQuote` (POST `/{id}/issue`, `If-Match`), `reviseQuote` (POST `/{id}/revisions`, `If-Match`, 201 avec la nouvelle révision), `cancelQuote` (POST `/{id}/cancellation`, `If-Match`), `getQuoteHistory` (GET `/{id}/history`).
- Vue `Quote` : identifiant, `number`, `revision`, `reference` (« DEV-2026-000001 R1 »), statut effectif, client (`id`, `displayName`, `kycLevel`), produit (`code`, `name`, `version`), saisie, `price` (forme de `SimulationResult`, montants `QuoteAmount`), `validUntil`, `issuedAt`, `issuedBy`, `_links` : `self`, `party`, `history`, `supersededBy`, et une entrée par action permise dans l'état (`update`, `price`, `compare`, `issue`, `revise`, `cancel`).
- Client front : `listQuotes`, `createQuote`, `getQuote`, `updateQuote`, `priceQuote`, `compareQuotePlans`, `issueQuote`, `reviseQuote`, `cancelQuote`, `getQuoteHistory`, `getProductOffer` ; `QuoteWithEtag { quote, etag }` ; fixture `quote()` de `testing.ts`.

- [ ] **Step 1:** tests API :
  - `creer_puis_lire_un_devis_rend_201_location_et_etag` ;
  - `les_liens_d_action_suivent_l_etat` ;
  - `tarifer_puis_emettre_sous_if_match` ;
  - `modifier_un_devis_emis_rend_409` ;
  - `reviser_rend_201_et_la_nouvelle_revision` ;
  - `lister_les_devis_d_un_client` ;
  - `un_concepteur_produit_est_refuse` ;
  - `un_autre_locataire_rend_404` ;
  - client front : `cree_tarife_emet_et_revise_un_devis_sous_if_match`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** contrat, contrôleur, vues, types générés et client.
- [ ] **Step 4:** succès attendu ; Spectral ; `check-generated`.
- [ ] **Step 5:** commit `feat(quote): contrat et API des devis ; client front`.

### Task 5: Éditeur de devis

**Files:**
- Create : `frontend/apps/mfe-subscription/src/quotes/{QuotePage.tsx,QuoteForm.tsx,PricePanel.tsx,PlanComparison.tsx,quote-form-state.ts,labels.ts}`
- Modify : `src/App.tsx` (routes `devis/nouveau` avec `?client=`, `devis/:id`), `src/clients/PartyPage.tsx` (lien « Nouveau devis »), `src/i18n.ts`
- Test : `src/quotes/quote-editor.test.tsx`, `src/quotes/quote-form-state.test.ts`

**Interfaces:**
- Formulaire : produit (catalogue publié), formule, garanties optionnelles, une saisie par variable de l'offre (nombre avec bornes, liste de valeurs ou texte, case pour un booléen), date d'effet (aujourd'hui par défaut).
- Actions selon les liens du devis : « Enregistrer », « Tarifer », « Comparer les formules », « Émettre le devis », « Réviser », « Abandonner ».
- Le panneau du prix montre la prime par garantie, la prime nette, le coût de police, les taxes, l'arrondi, la TTC et l'échéancier. Un devis émis s'affiche en lecture seule avec sa référence et « Valable jusqu'au ».
- Un 409 `QUOTE_PRICE_CHANGED` montre le nouveau prix avec « Le prix a changé depuis la tarification : vérifiez-le puis émettez à nouveau. ». Un 412 propose de recharger.

- [ ] **Step 1:** tests :
  - `creer_un_devis_depuis_la_fiche_client_puis_le_tarifer` ;
  - `les_variables_de_l_offre_generent_le_formulaire` ;
  - `comparer_les_formules_affiche_chaque_formule_et_son_prix` ;
  - `emettre_affiche_la_reference_et_la_validite_et_fige_la_saisie` ;
  - `reviser_ouvre_la_revision_suivante` ;
  - `un_prix_change_a_l_emission_affiche_le_nouveau_prix` ;
  - état : `la_saisie_convertit_les_variables_selon_leur_type`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** écrans.
- [ ] **Step 4:** succès attendu ; `pnpm verify` ; budget.
- [ ] **Step 5:** commit `feat(souscription): éditeur de devis, tarification, comparaison et émission`.

### Task 6: Liste et historique des devis

**Files:**
- Create : `src/quotes/QuoteListPage.tsx`, `src/quotes/QuoteHistory.tsx`
- Modify : `src/App.tsx` (route `devis`), `src/clients/PartyPage.tsx` (section « Devis » du client), navigation interne « Clients · Devis »
- Test : `src/quotes/quote-list.test.tsx`

**Interfaces:**
- `/souscription/devis` : tableau (référence, client, produit, statut, TTC, validité), filtres par statut et « Mes devis », lien vers chaque devis.
- La fiche client liste ses devis. La page d'un devis montre son historique (action, auteur, date) et ses révisions précédentes.

- [ ] **Step 1:** tests :
  - `la_liste_filtre_par_statut_et_ouvre_le_devis` ;
  - `la_fiche_client_liste_ses_devis` ;
  - `l_historique_du_devis_liste_chaque_etape`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** écrans.
- [ ] **Step 4:** succès attendu ; `pnpm verify` ; budget.
- [ ] **Step 5:** commit `feat(souscription): liste des devis et historique`.

### Task 7: Parcours, ADR-0031 et documentation

**Files:**
- Create : `docs/adr/0031-devis-revisions-prix-fige.md`
- Modify : `frontend/scripts/e2e-subscription.mjs`, `docs/adr/README.md`, `docs/PLAN-DIRECTEUR.md` (0.15), `docs/ETAT-AVANCEMENT.md`, `frontend/README.md`

**Parcours ajouté à `e2e:subscription` :**
1. `agent` ouvre la fiche de Mamadou DIALLO et crée un devis sur un produit publié de démonstration.
2. Il tarife : la TTC s'affiche avec l'échéancier ; la comparaison montre chaque formule.
3. Il émet : la référence « DEV-<année>-… R1 » et la date de validité s'affichent ; la saisie est figée.
4. Il révise : la révision R2 s'ouvre en brouillon ; R1 est remplacée.
5. Il change une variable, tarife et émet R2 ; la liste des devis montre R1 « Remplacé » et R2 « Émis ».

- [ ] **Step 1:** parcours et ADR-0031. L'ADR couvre :
  - une ligne par révision et la numérotation par locataire et par année ;
  - l'instantané figé et la re-tarification à l'émission ;
  - l'expiration calculée à la lecture et la validité paramétrable ;
  - le port `ProductOffers` ;
  - les reports : PDF, lien de consultation, QR code et envoi (documents et notifications), acceptation (code à usage unique), règles de souscription et remise bornée.
- [ ] **Step 2:** pile complète : les quatre parcours affichent ✔ partout.
- [ ] **Step 3:** documentation : la phase 2 compte deux livrables (2A, 2B).
- [ ] **Step 4:** commit `test(e2e): parcours des devis ; docs: ADR-0031`.

## Closing checks

- `cd backend && ./mvnw -B -q verify` : succès.
- `cd tools/spectral && npm run -s lint && npm test` : aucune alerte.
- `cd frontend/packages/api-client && pnpm -s check-generated` : « Types d'API à jour. »
- `cd frontend && pnpm verify && CHROMIUM_EXECUTABLE=/opt/pw-browsers/chromium pnpm budget` : succès.
- `cd tools/docs-site && npm run -s build` : succès.
