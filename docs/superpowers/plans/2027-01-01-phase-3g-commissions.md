# Phase 3, incrément G : commissions des intermédiaires — plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Calculer et suivre les commissions des agents généraux, courtiers et points de vente (§5.8) :
- barème par garantie et par canal dans la définition du produit, plafonné par le pack juridictionnel (contrôle n°9) ;
- règle d'acquisition (à l'émission ou à l'encaissement) dans la convention de distribution de l'intermédiaire, à double validation ;
- lignes de commission calculées à l'émission, à l'avenant et au renouvellement, acquises selon la règle, reprises en cas de résiliation ou d'annulation ;
- commissions visibles sur la page Contrat, et bordereau mensuel par intermédiaire.

**Architecture:**
- **Pack juridictionnel** (`referential`) : bloc facultatif `commissionCaps` (taux maximal par catégorie fiscale). Sans plafond, une catégorie n'est pas plafonnée.
- **Produit** (`product`) :
  - chaque garantie porte `commissions`, une liste de taux par canal (`AGENCY`, `POINT_OF_SALE`, `GENERAL_AGENT`, `BROKER`) ;
  - le contrôle `COMMISSIONS` (n°9) borne chaque taux à 0–100 et au plafond du pack ;
  - `ProductOffers.commissions` expose le barème d'une version déjà publiée.
- **Organisation** (`org`) :
  - une délégation `ORGANIZATION` d'un intermédiaire peut porter `commission.acquisition` (`ISSUANCE` ou `COLLECTION`), proposée et approuvée comme le reste de la délégation (double validation, recours « au nom de ») ;
  - le service public `Intermediaries` donne l'organisation d'un vendeur, son canal et sa règle en vigueur.
- **Commissions** (`billing`) :
  - `CommissionRules` (Java pur) calcule le taux effectif d'un prix et le montant d'une quittance ;
  - `billing.commission_assignment` rattache un contrat à l'intermédiaire qui l'a vendu ;
  - `billing.commission_line` garde une ligne par quittance ;
  - `Commissions` crée les lignes. `Invoices` l'appelle au paiement (acquisition) et à l'annulation d'une échéance (annulation ou reprise).
- **Contrat** (`policy`) : l'émission rattache le contrat et crée les lignes. L'avenant, le renouvellement, la résiliation et l'annulation créent les leurs.
- **API et écrans** :
  - section « Commissions » de la page Contrat ;
  - page « Commissions » de la souscription (bordereau mensuel) ;
  - barème dans l'éditeur de garantie de l'atelier ;
  - règle dans le formulaire de délégation de l'administration.

**Tech Stack:** Java 25, Spring Boot 4.2, Spring Modulith, PostgreSQL 18 (RLS), Flyway, React 19, Vitest et MSW. Maven, pas Gradle.

**Spec:** `docs/PLAN-DIRECTEUR.md`
- §5.8 : « Commissions : calculées à l'émission, acquises selon la règle de la convention (à l'émission ou à l'encaissement), reprises en cas d'annulation, bordereaux mensuels. » ;
- §3.3 : la convention de distribution lie chaque intermédiaire à une entité : produits, barèmes de commission, mandat d'encaissement, délais de reversement ;
- §3.6 n°4 : « Toute modification de délégation, de taux de taxe ou de barème de commission est soumise à double validation et notifiée. » ;
- §4, composant « Commissions » : barèmes par canal, type d'intermédiaire et garantie, plafonds réglementaires ;
- §4, fiche garantie, rubrique « Distribution » : taux de commission par canal, dans la limite des plafonds ;
- §4.5 n°9 : commissions inférieures ou égales aux plafonds de la juridiction ⚠️ ;
- R8 : plafonds de commissions éventuels ⚠️ ;
- module `billing` : événement `commission.computed` ;
- `mfe-policy` : écran des commissions (ici dans `mfe-subscription`, qui porte déjà les contrats) ;
- ADR-0005 (pack), ADR-0028 (organisation et délégations), ADR-0045 (quittancement), ADR-0046 (avenants), ADR-0047 (renouvellements), ADR-0049 (au nom de).

## Global Constraints

**Barème et plafonds**
- Taux en pour cent de la prime nette, texte décimal à deux décimales au plus, de 0 à 100 inclus. Un canal figure au plus une fois par garantie.
- Canaux : `AGENCY`, `POINT_OF_SALE`, `GENERAL_AGENT`, `BROKER`. Le canal d'une vente est la nature (`OrganizationKind`) de l'organisation du vendeur. Une organisation `HEAD_OFFICE` ou `DIRECTION` vend en direct : aucune commission.
- Plafond du pack : `commissionCaps: [{ "categories": [...], "maxPercent": "10" }]`. Une catégorie figure au plus dans un plafond, et doit être déclarée dans `taxCategories`.
- Contrôle n°9 : chaque taux est au plus égal au plafond de la catégorie fiscale de sa garantie, dans le pack en vigueur à la date de référence de la version. Sans pack, seules les bornes 0–100 sont jugées.
- Au calcul, un taux au-dessus du plafond du pack du prix est ramené au plafond (R8 : blocage automatique si le pack baisse après la publication).

**Taux effectif et montants**
- Taux effectif d'une vente = Σ (prime de la garantie × taux plafonné de la garantie pour le canal) / Σ primes des garanties, arrondi à 4 décimales HALF_UP. Une garantie absente du barème compte pour 0 %. Une somme des primes nulle donne 0.
- Montant d'une ligne = prime nette de la quittance × taux effectif / 100, à la précision de la devise (GNF : 0 décimale), HALF_UP. Une quittance de remboursement donne une ligne négative.
- Aucune ligne n'est créée pour un taux effectif nul.

**Intermédiaire**
- Le contrat est rattaché à l'organisation de l'auteur du devis (`quote.createdBy`), d'après `org.user_account`, à l'émission. Le devis d'un courtier, transmis à un agent, reste au courtier. Ce rattachement ne change plus : avenants et renouvellements restent à l'intermédiaire d'origine.
- Règle d'acquisition : celle de la délégation `ORGANIZATION` de l'intermédiaire en vigueur à la date de l'acte. Sans délégation, ou sans règle, la commission est acquise à l'encaissement (`COLLECTION`).

**Cycle d'une ligne**
- `PENDING` → `ACQUIRED` (paiement de la quittance, règle `COLLECTION`) ; `PENDING` → `CANCELLED` (échéance annulée non payée).
- Règle `ISSUANCE` : la ligne naît `ACQUIRED`. Si son échéance est ensuite annulée non payée, une ligne de reprise négative, `ACQUIRED`, la compense (`reverses` = ligne reprise).
- Règle `COLLECTION` : une quittance déjà payée à la création de la ligne (première échéance) donne une ligne `ACQUIRED`.
- Une quittance de remboursement donne une ligne de reprise négative, `ACQUIRED` à son émission, quelle que soit la règle.
- `acquiredOn` est la date d'acquisition (UTC). C'est elle qui place une ligne dans le bordereau d'un mois.
- Chaque création de lignes publie `CommissionComputed` (une par ligne) et écrit `commission.computed` au journal du contrat.

**Accès**
- Commissions d'un contrat : `TENANT_ADMIN` voit toutes les lignes ; `UNDERWRITER` et `BROKER` voient seulement celles de leur organisation.
- Bordereau : `TENANT_ADMIN` choisit l'organisation ; `UNDERWRITER` et `BROKER` voient le leur, et une autre organisation donne 403 `ACCESS_DENIED`. Un utilisateur sans organisation reçoit 403.

**Textes**
- Écrans en français et en anglais (`@skyrocket/i18n`). Libellés :
  - statuts : « En attente d'encaissement », « Acquise », « Annulée » ;
  - règles : « À l'émission », « À l'encaissement » ;
  - canaux : « Agence », « Point de vente », « Agent général », « Courtier ».

**Projet**
- Migrations Flyway versionnées `V2027_01_01_HHMM__*.sql`, RLS par `tenant_id` comme les autres tables `billing`.
- Données de dev en `db/dev-seed`. Valeurs fictives, marquées ⚠️ à valider par la Direction juridique.
- Aucun appel à Maven pendant un parcours E2E ; toujours `-pl core-platform -am` après `source /tmp/claude-0/s/846379751994/scratchpad/env.sh`.

## Review Focus

1. Vente par un administrateur du siège (aucun intermédiaire) : émission normale, aucune ligne, aucun rattachement, la page Contrat n'affiche pas la section. Test dans la tâche 6.
2. Garanties à prime nulle, ou prix sans garantie connue du barème : taux 0, aucune division par zéro, aucune ligne. Test dans la tâche 4.
3. Pack sans `commissionCaps` (packs de test existants) : le contrôle n°9 ne juge que les bornes, le calcul n'applique aucun plafond. Tests dans les tâches 2 et 4.
4. Résiliation sous la règle `ISSUANCE` avec des échéances non payées : reprises négatives, et la commission nette égale le taux × la prime conservée. Le bordereau du mois montre les lignes négatives et un total diminué d'autant. Tests dans les tâches 7 et 8.
5. Bordereau demandé par un agent pour une autre organisation, ou par un utilisateur sans organisation : 403, sans fuite de lignes. Période mal formée : 400 sur `/period`. Tests dans la tâche 8.

---

### Task 1: Plafonds de commission du pack juridictionnel

**Files:**
- Modify :
  - `backend/core-platform/src/main/java/com/skyrocket/core/referential/JurisdictionPack.java` ;
  - `.../referential/internal/JurisdictionPackReader.java` ;
  - `.../referential/JurisdictionPackController.java` ;
  - `backend/core-platform/src/main/resources/jurisdiction-packs-dev/GN/2026.1.json` ;
  - `src/test/resources/jurisdiction-packs-test/GN/2999.1.json` ;
  - `contracts/openapi/platform.yaml` ;
  - `frontend/packages/api-client/src/generated/platform.ts` (généré) ;
  - `frontend/apps/mfe-product-studio/src/studio/JurisdictionPackPanel.tsx`, `src/i18n.ts`.
- Test :
  - `JurisdictionPackReaderTest`, `JurisdictionPackApiTest` ;
  - `frontend/apps/mfe-product-studio/src/studio/pricing-view.test.tsx` (panneau du pack).

**Interfaces:**
- Produces :
  - `record JurisdictionPack.CommissionCap(List<String> categories, BigDecimal maxPercent)` ;
  - dernier composant `List<CommissionCap> commissionCaps` (jamais nul, liste vide sans bloc) ;
  - `Optional<BigDecimal> JurisdictionPack.commissionCap(String taxCategory)` ;
  - JSON de l'API : `commissionCaps: [{ categories: string[], maxPercent: string }]`.

- [ ] **Step 1: Write the failing tests**
  - `JurisdictionPackReaderTest` :
    - `lit_les_plafonds_de_commission` (`[{"categories":["AUTO_RC"],"maxPercent":"10"}]` → `commissionCap("AUTO_RC")` = 10, `commissionCap("MRH")` vide) ;
    - `pack_sans_plafond_accepte` (liste vide) ;
    - `plafond_d_une_categorie_inconnue_refuse` ;
    - `categorie_dans_deux_plafonds_refusee` ;
    - `plafond_hors_de_0_a_100_refuse` (`"120"`, `"-1"`) ;
    - `plafond_non_decimal_refuse` (`10` nombre JSON).
  - `JurisdictionPackApiTest` : `le_pack_expose_ses_plafonds_de_commission` (pack de test 2999.1 : `AUTO_RC` 10, `AUTO_DOMMAGES` 20).
  - Panneau du pack : `affiche_les_plafonds_de_commission` (« Plafonds de commission », « AUTO_RC : 10 % »).
- [ ] **Step 2: Run** `cd backend && ./mvnw -B -q test -pl core-platform -am -Dtest='JurisdictionPack*Test' -Dsurefire.failIfNoSpecifiedTests=false` et `cd frontend/apps/mfe-product-studio && pnpm -s vitest run src/studio/pricing-view.test.tsx`. Expected : FAIL.
- [ ] **Step 3: Implement** :
  - les erreurs de lecture suivent `nonPayment` (pointeur `/commissionCaps/i/...`) ;
  - pack dev GN 2026.1 : `AUTO_RC` 10, `AUTO_DOMMAGES` 20, `MRH` 25, la remarque du pack citant les plafonds fictifs ;
  - pack de test 2999.1 : `AUTO_RC` 10, `AUTO_DOMMAGES` 20 ;
  - 2000.1 reste sans plafond ;
  - puis `pnpm --filter @skyrocket/api-client generate` et `cd tools/spectral && npm run -s lint`.
- [ ] **Step 4: Run** les mêmes commandes et `pnpm -s --filter @skyrocket/api-client check-generated`. Expected : PASS.
- [ ] **Step 5: Commit** `feat(referential): plafonds de commission du pack juridictionnel (3G-T1)`.

### Task 2: Barème de commission des garanties et contrôle n°9

**Files:**
- Create :
  - `backend/core-platform/src/main/java/com/skyrocket/core/product/studio/definition/CommissionChannel.java` ;
  - `.../product/studio/definition/CommissionRate.java` ;
  - `.../product/studio/checks/CommissionChecks.java` ;
  - `.../product/CommissionSchedule.java` ;
  - `backend/core-platform/src/main/resources/db/dev-seed/V2027_01_01_1010__commissions_dev.sql`.
- Modify :
  - `.../definition/Coverage.java`, `DefinitionReader.java` (et son écriture, si la définition est resérialisée) ;
  - `.../checks/ProductChecks.java` ;
  - `ProductOffers.java` et son implémentation ;
  - `contracts/openapi/product-studio.yaml` (schéma `Coverage`) ;
  - `frontend/packages/api-client/src/generated/product-studio.ts` ;
  - fixtures de test des définitions (`Fixtures`).
- Test :
  - `DefinitionReaderTest` ;
  - `CommissionChecksTest` ;
  - `ProductChecksTest` (ordre et nombre des contrôles) ;
  - `ProductOffersTest` (ou le test existant de `ProductOffers`) ;
  - `DevSeedTest`.

**Interfaces:**
- Consumes : `JurisdictionPack.commissionCap(String)` (tâche 1).
- Produces :
  - `enum CommissionChannel { AGENCY, POINT_OF_SALE, GENERAL_AGENT, BROKER }` ;
  - `record CommissionRate(CommissionChannel channel, BigDecimal percent)` ;
  - `Coverage` gagne un dernier composant `List<CommissionRate> commissions`. Un constructeur sans ce composant est conservé pour les appels existants ; il vaut liste vide.
  - Définition JSON : `coverages[i].commissions: [{ "channel": "BROKER", "percent": "12" }]`, facultatif.
  - `static List<Finding> CommissionChecks.check(ProductDefinition definition, JurisdictionPack pack, LocalDate date)` ;
  - `ProductChecks.run` rend onze contrôles, `COMMISSIONS` entre `QUESTIONNAIRE` et `PRICING` ;
  - `record CommissionSchedule(List<CoverageCommission> coverages)`, avec `record CoverageCommission(String coverage, String taxCategory, Map<String, BigDecimal> rates)` (clé : nom du canal) et `BigDecimal rate(String coverage, String channel)` (0 si absent) ;
  - `CommissionSchedule ProductOffers.commissions(String code, String version)` : version publiée un jour (comme `reoffer`), 404 ou 409 `PRODUCT_NOT_SELLABLE` sinon.

- [ ] **Step 1: Write the failing tests**
  - `DefinitionReaderTest` :
    - `lit_le_bareme_de_commission_d_une_garantie` ;
    - `une_garantie_sans_bareme_a_une_liste_vide` ;
    - `canal_inconnu_refuse` (pointeur `/coverages/0/commissions/0/channel`) ;
    - `taux_non_decimal_refuse`.
  - `CommissionChecksTest` (pack de test 2999.1 : `AUTO_RC` 10) :
    - `sans_bareme_le_controle_passe` ;
    - `un_taux_au_plafond_passe` (RC `BROKER` 10) ;
    - `un_taux_au_dessus_du_plafond_du_pack_echoue` :
      - garantie RC, `BROKER` à 12 ;
      - pointeur `/coverages/0/commissions/1/percent` ;
      - message « Le taux de commission de 12 % (BROKER) de la garantie RC dépasse le plafond de 10 % du pack GN 2999.1 pour la catégorie AUTO_RC. » ;
    - `sans_plafond_pour_la_categorie_le_taux_passe` (`MRH` 30) ;
    - `un_canal_en_double_echoue` ;
    - `un_taux_hors_de_0_a_100_echoue` (`"120"`, `"-1"`) ;
    - `sans_pack_le_controle_ne_juge_que_les_bornes` (pack nul : 12 passe, 120 échoue).
  - `ProductChecksTest` : `les_onze_controles_dans_l_ordre` (`COMMISSIONS` après `QUESTIONNAIRE`).
  - `ProductOffers` : `le_bareme_d_une_version_publiee` (rates par garantie et canal, `taxCategory`) et `le_bareme_d_un_brouillon_est_refuse` (409).
  - `DevSeedTest` :
    - `les_produits_de_dev_portent_un_bareme` : RC d'AUTO-PART-GN 0.1, `GENERAL_AGENT` 8 et `BROKER` 10 ;
    - tous les contrôles des versions publiées restent au vert.
- [ ] **Step 2: Run** `-Dtest='DefinitionReaderTest,CommissionChecksTest,ProductChecksTest,*Offer*Test,DevSeedTest'`. Expected : FAIL.
- [ ] **Step 3: Implement** :
  - le contrôle prend le pack en vigueur à la date de référence, comme `TAXES_AND_FEES` ;
  - données de dev (les trois produits 0.1, toutes les garanties, par catégorie fiscale), valeurs fictives ⚠️ :

    | Catégorie | `GENERAL_AGENT` | `BROKER` |
    |---|---|---|
    | `AUTO_RC` | 8 | 10 |
    | `AUTO_DOMMAGES` | 15 | 18 |
    | `MRH` | 18 | 20 |
  - puis `pnpm --filter @skyrocket/api-client generate` et Spectral.
- [ ] **Step 4: Run** les mêmes tests puis `ContractConformanceTest` et `check-generated`. Expected : PASS.
- [ ] **Step 5: Commit** `feat(product): barème de commission des garanties et contrôle n°9 (3G-T2)`.

### Task 3: Atelier : barème dans l'éditeur et la lecture des garanties

**Files:**
- Modify :
  - `frontend/apps/mfe-product-studio/src/studio/CoverageEditor.tsx`, `DefinitionView.tsx` ;
  - `definition-state.ts`, `labels.ts`, `src/i18n.ts`.
- Test : `definition-editor.test.tsx`, `definition-state.test.ts`, `labels.test.ts`, `version-page.test.tsx`.

**Interfaces:**
- Consumes : schéma `Coverage.commissions` (tâche 2), contrôle `COMMISSIONS`.
- Produces : aucune pour les tâches suivantes.

- [ ] **Step 1: Write the failing tests**
  - `definition-state` :
    - `ajoute_un_taux_par_canal` ;
    - `retire_un_taux` ;
    - `un_canal_deja_pris_n_est_plus_propose`.
  - Éditeur :
    - `saisit_le_taux_courtier_de_la_garantie_rc` : le groupe « Distribution » de la garantie, « Ajouter un taux », canal « Courtier », taux 12 ; la définition envoyée porte `commissions: [{channel: 'BROKER', percent: '12'}]`.
  - Lecture : `affiche_le_bareme_de_chaque_garantie` (« Courtier : 12 % »).
  - Libellés : `le_controle_commissions_a_son_libelle` (« Commissions (n°9) »).
- [ ] **Step 2: Run** `cd frontend/apps/mfe-product-studio && pnpm -s vitest run src/studio`. Expected : FAIL.
- [ ] **Step 3: Implement** :
  - dans l'éditeur, une ligne par taux (canal en liste, taux en champ décimal) ;
  - les constats du contrôle s'affichent sous le champ du pointeur, comme pour les autres contrôles.
- [ ] **Step 4: Run** la même commande puis `cd frontend && pnpm verify`. Expected : PASS.
- [ ] **Step 5: Commit** `feat(atelier): barème de commission dans l'éditeur des garanties (3G-T3)`.

### Task 4: Règles de commission (Java pur)

**Files:**
- Create :
  - `backend/core-platform/src/main/java/com/skyrocket/core/billing/CommissionRules.java` ;
  - `.../billing/CommissionStatus.java`.
- Test : `CommissionRulesTest`.

**Interfaces:**
- Consumes : `SalePrice.SaleCoverage`, `CommissionSchedule` (tâche 2).
- Produces :
  - `enum CommissionStatus { PENDING, ACQUIRED, CANCELLED }` ;
  - `static BigDecimal CommissionRules.effectiveRate(List<SaleCoverage> coverages, CommissionSchedule schedule, String channel, Function<String, Optional<BigDecimal>> capOfCategory)` : échelle 4 ;
  - `static BigDecimal CommissionRules.amount(BigDecimal base, BigDecimal rate, int scale)`.

- [ ] **Step 1: Write the failing tests** (garanties RC 60 000 et DOMMAGES 40 000 GNF ; barème RC `GENERAL_AGENT` 10 / `BROKER` 12, DOMMAGES 15 / 18 ; plafond `AUTO_RC` 10) :
  - `taux_pondere_par_les_primes` (`GENERAL_AGENT` → 12.0000) ;
  - `le_plafond_du_pack_ramene_le_taux` (`BROKER` → 13.2000) ;
  - `sans_plafond_le_taux_n_est_pas_ramene` (`BROKER`, aucun plafond → 14.4000) ;
  - `un_canal_sans_taux_donne_zero` (`POINT_OF_SALE` → 0) ;
  - `une_garantie_absente_du_bareme_compte_pour_zero` (ajout de VOL 100 000 sans taux → `GENERAL_AGENT` 6.0000) ;
  - `primes_nulles_donnent_zero` ;
  - `arrondi_a_quatre_decimales` (primes 1 et 2, taux 10 et 15 → 13.3333) ;
  - `montant_a_la_precision_de_la_devise` :
    - `amount(25 750, 12.0000, 0)` = 3 090 ;
    - `amount(25 755, 13.2000, 0)` = 3 400 ;
  - `un_remboursement_donne_un_montant_negatif` (`amount(-10 000, 12, 0)` = -1 200).
- [ ] **Step 2: Run** `-Dtest='CommissionRulesTest'`. Expected : échec de compilation.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** la même commande. Expected : PASS.
- [ ] **Step 5: Commit** `feat(billing): règles de calcul des commissions (3G-T4)`.

### Task 5: Règle d'acquisition de la convention de distribution

**Files:**
- Create :
  - `backend/core-platform/src/main/resources/db/migration/org/V2027_01_01_1000__regle_commission.sql` ;
  - `.../org/CommissionAcquisition.java`, `CommissionTerms.java` ;
  - `.../org/Intermediaries.java`, `Intermediary.java`.
- Modify :
  - `Delegation.java`, `DelegationRepository.java`, `DelegationService.java`, `DelegationController.java` ;
  - `contracts/openapi/organization.yaml` (`Delegation`, `SubmitDelegationRequest`) ;
  - client généré ;
  - `db/dev-seed/V2027_01_01_1010__commissions_dev.sql` (tâche 2) ;
  - `frontend/apps/mfe-admin/src/delegations/PowersForm.tsx`, `PowersTable.tsx`, i18n.
- Test :
  - `DelegationCommissionTest` (nouveau), `IntermediariesTest` (nouveau) ;
  - `DelegationApiTest`, `ContractConformanceTest` ;
  - `frontend/apps/mfe-admin/src/delegations/delegations.test.tsx`.

**Interfaces:**
- Produces :
  - `public enum CommissionAcquisition { ISSUANCE, COLLECTION }` ;
  - `public record CommissionTerms(CommissionAcquisition acquisition)` ;
  - `Delegation` gagne un dernier composant `CommissionTerms commission` (nul sans règle) ;
  - colonne `org.delegation.commission jsonb null` ;
  - `SubmitDelegationRequest` gagne `commission: { acquisition }`, facultatif.
  - `public record Intermediary(String organization, String name, OrganizationKind kind)` ;
  - `@Service public class Intermediaries` :
    - `Optional<Intermediary> seller(String username)` : organisation de rattachement, vide si sa nature est `HEAD_OFFICE` ou `DIRECTION`, ou si l'utilisateur n'est rattaché à rien ;
    - `Optional<Intermediary> organization(String code)` ;
    - `Optional<String> organizationOf(String username)` : toute nature ;
    - `CommissionAcquisition acquisition(String organization, LocalDate on)` : règle de la délégation `ORGANIZATION` approuvée en vigueur, `COLLECTION` à défaut.
  - Toutes ces méthodes s'appliquent au locataire courant (`TenantContext`).

- [ ] **Step 1: Write the failing tests**
  - `DelegationCommissionTest` (locataire `OrgFixtures` avec l'agent général AG-1 et la direction DIR-1) :
    - `une_organisation_intermediaire_porte_sa_regle_d_acquisition` : proposée `ISSUANCE`, la délégation est `PENDING` avec sa règle, et le journal `delegation.proposed` porte `commission`. Approuvée par un autre administrateur, `acquisition("AG-1", aujourd'hui)` vaut `ISSUANCE`.
    - `sans_regle_l_acquisition_est_a_l_encaissement` ;
    - `une_regle_en_attente_ne_s_applique_pas` ;
    - `une_regle_pour_un_utilisateur_est_refusee` (400, `/commission`) ;
    - `une_regle_pour_une_direction_est_refusee` (400, `/commission`) ;
    - `la_regle_suit_la_delegation_en_vigueur` : la délégation du jour reste `COLLECTION` ; celle qui prend effet dans dix jours est `ISSUANCE`, appliquée à sa date.
  - `IntermediariesTest` :
    - `le_vendeur_d_un_agent_general` : `seller("awa")` = AG-1, `GENERAL_AGENT` ;
    - `un_vendeur_du_siege_vend_en_direct` (vide) ;
    - `un_utilisateur_sans_rattachement` (vide).
  - `DelegationApiTest` : `la_regle_d_acquisition_fait_l_aller_retour`.
  - `delegations.test.tsx` :
    - `propose_une_regle_pour_une_organisation` : le champ « Acquisition des commissions » n'apparaît que pour le titulaire de type organisation, et la requête porte `commission: { acquisition: 'ISSUANCE' }` ;
    - `affiche_la_regle_dans_le_tableau` (« À l'émission »).
- [ ] **Step 2: Run** `-Dtest='DelegationCommissionTest,IntermediariesTest,DelegationApiTest,ContractConformanceTest'` et `cd frontend/apps/mfe-admin && pnpm -s vitest run src/delegations`. Expected : FAIL.
- [ ] **Step 3: Implement** :
  - le type du titulaire et la nature de l'organisation (`GENERAL_AGENT`, `BROKER`, `AGENCY`, `POINT_OF_SALE`) sont vérifiés à la proposition ;
  - données de dev : AG-KALOUM `ISSUANCE`, CO-ATLAS `COLLECTION` (mise à jour des délégations approuvées) ;
  - puis génération du client et Spectral.
- [ ] **Step 4: Run** les mêmes commandes, `check-generated` et `cd frontend && pnpm verify`. Expected : PASS.
- [ ] **Step 5: Commit** `feat(org): règle d'acquisition des commissions dans la convention de distribution (3G-T5)`.

### Task 6: Lignes de commission à l'émission du contrat

**Files:**
- Create :
  - `backend/core-platform/src/main/resources/db/migration/billing/V2027_01_01_1020__commissions.sql` ;
  - `.../billing/CommissionLine.java`, `CommissionRepository.java`, `Commissions.java` ;
  - `.../billing/CommissionComputed.java`, `CommissionTermsOfSale.java`.
- Modify : `.../policy/PolicyService.java` (émission).
- Test :
  - `PolicyCommissionTest` (nouveau, `policy`) ;
  - `CommissionFixtures` (nouveau, `billing`, test).

**Interfaces:**
- Consumes :
  - `CommissionRules` (tâche 4) ;
  - `Intermediaries`, `CommissionAcquisition` (tâche 5) ;
  - `ProductOffers.commissions` (tâche 2) ;
  - `JurisdictionPacks.find(jurisdiction, version)`.
- Produces :
  - Tables :
    - `billing.commission_assignment (tenant_id, id, subject_type, subject_id, intermediary, assigned_at, assigned_by)`, unique `(tenant_id, subject_type, subject_id)` ;
    - `billing.commission_line (tenant_id, id, subject_type, subject_id, subject_label, invoice_id → billing.invoice, invoice_number, intermediary, channel, product_code, base numeric(18,2), rate numeric(7,4), amount numeric(18,2), currency, acquisition, status, acquired_on date, reverses uuid null, created_at, created_by, version)` ;
    - contraintes : `status` ∈ `PENDING|ACQUIRED|CANCELLED` ; `acquired_on` non nul si et seulement si `ACQUIRED`.
  - `record CommissionLine(UUID id, String subjectType, UUID subjectId, String subjectLabel, UUID invoiceId, String invoiceNumber, String intermediary, String channel, String productCode, BigDecimal base, BigDecimal rate, BigDecimal amount, String currency, CommissionAcquisition acquisition, CommissionStatus status, LocalDate acquiredOn, UUID reverses)` ;
  - `record CommissionTermsOfSale(String productCode, String productVersion, SalePrice price, LocalDate on)` ;
  - `record CommissionComputed(UUID lineId, UUID subjectId, String subjectLabel, String intermediary, BigDecimal amount, String currency, CommissionStatus status)` ;
  - `@Service public class Commissions` (transactions `MANDATORY`) :
    - `Optional<String> assign(Actor actor, String subjectType, UUID subjectId, String subjectLabel, String seller)` : rattache le contrat à l'organisation du vendeur (`Intermediaries.seller`), vide sinon ;
    - `List<CommissionLine> record(Actor actor, UUID subjectId, CommissionTermsOfSale terms, List<Invoice> invoices, Instant at)` : lignes des quittances selon les Global Constraints. `terms` nul : taux, canal et règle de la dernière ligne du sujet ;
    - `List<CommissionLine> forSubject(UUID subjectId)` (lecture) ;
    - paquet, pour `Invoices` : `void paid(Invoice invoice, Instant at)` et `void cancelled(Invoice invoice, Actor actor, Instant at)` (tâche 7).

- [ ] **Step 1: Write the failing tests**
  - `CommissionFixtures` : dans le locataire des `BillingFixtures`, l'entité légale, l'organisation du code, de la nature et du nom donnés, le rattachement de l'utilisateur et sa délégation `ORGANIZATION` approuvée, avec la règle donnée ou sans règle. Le produit de `BillingFixtures.withInstalments` porte le barème de la tâche 4 (RC 10/12, DOMMAGES 15/18, par `Fixtures`).
  - `PolicyCommissionTest` (contrat trimestriel émis par « agent », première échéance payée en espèces) :
    - `a_l_emission_chaque_echeance_a_sa_ligne_acquise_sous_la_regle_emission` :
      - agent rattaché à AG-1, `GENERAL_AGENT`, `ISSUANCE` ;
      - quatre lignes, toutes `ACQUIRED` le jour de l'émission ;
      - `rate` égal au taux effectif des primes du prix ;
      - montant de chaque ligne = `amount(netPremium de l'échéance, rate, 0)`.
    - `sous_la_regle_encaissement_seule_l_echeance_payee_est_acquise` : 1 `ACQUIRED`, 3 `PENDING`.
    - `sans_regle_l_acquisition_est_a_l_encaissement`.
    - `une_vente_du_siege_n_a_pas_de_commission` : agent rattaché au siège, aucune ligne, aucun rattachement.
    - `un_canal_sans_taux_n_a_pas_de_commission` (point de vente).
    - `chaque_ligne_publie_commission_computed_et_le_journal_trace_le_calcul` :
      - quatre événements ;
      - une entrée `commission.computed` au journal du contrat, avec l'intermédiaire, le taux et le nombre de lignes.
- [ ] **Step 2: Run** `-Dtest='PolicyCommissionTest'`. Expected : FAIL.
- [ ] **Step 3: Implement** :
  - dans `PolicyService.issue` : rattachement (vendeur = `quote.createdBy()`), puis `record` sur toutes les quittances de l'échéancier, dans la transaction de l'émission ;
  - politique RLS et grants comme `billing.invoice_reminder`.
- [ ] **Step 4: Run** la même commande puis `-Dtest='Policy*Test,*Invoice*Test,ApplicationModulesTest'`. Expected : PASS.
- [ ] **Step 5: Commit** `feat(billing,policy): lignes de commission à l'émission du contrat (3G-T6)`.

### Task 7: Acquisition à l'encaissement, reprises, avenants et renouvellements

**Files:**
- Modify :
  - `.../billing/Invoices.java` (`markPaid`, `settle`, `cancelTerm`) ;
  - `.../billing/Commissions.java` ;
  - `.../policy/PolicyLifecycle.java` (avenant, résiliation, annulation) ;
  - `.../policy/PolicyRenewals.java` (proposition du terme).
- Test : `PolicyCommissionTest` (suite).

**Interfaces:**
- Consumes : `Commissions.record/paid/cancelled` (tâche 6).
- Produces : aucune nouvelle signature publique.

- [ ] **Step 1: Write the failing tests** (`PolicyCommissionTest`, contrat trimestriel) :
  - `le_paiement_d_une_echeance_acquiert_sa_ligne` : règle `COLLECTION`, échéance 2 payée par virement validé. La ligne 2 devient `ACQUIRED` à la date du paiement ; les lignes 3 et 4 restent `PENDING`.
  - `la_resiliation_annule_les_lignes_en_attente_et_reprend_le_remboursement` (`COLLECTION`) :
    - les lignes des échéances annulées passent `CANCELLED` ;
    - la quittance de remboursement a une ligne négative `ACQUIRED` ;
    - la somme des lignes acquises = `amount(prime nette payée − prime nette remboursée, rate, 0)`, à 1 GNF près par ligne.
  - `sous_la_regle_emission_la_resiliation_reprend_les_echeances_annulees` :
    - une ligne de reprise négative par échéance annulée, `reverses` = ligne reprise ;
    - plus la reprise du remboursement ;
    - la commission nette = `rate` × prime conservée, à 1 GNF près par ligne.
  - `l_annulation_reprend_toute_la_commission` : commission nette nulle après l'annulation remboursée.
  - `un_avenant_a_prime_complementaire_a_sa_ligne` : une ligne positive sur la quittance d'avenant, au taux du prix de l'avenant. `un_avenant_a_ristourne_a_sa_reprise` : ligne négative.
  - `le_terme_renouvele_a_ses_lignes_a_l_intermediaire_d_origine` :
    - les lignes des échéances du terme 2 sont rattachées à AG-1, même si l'agent a changé d'organisation entre-temps ;
    - elles sont `CANCELLED` si la proposition est retirée.
  - `un_double_paiement_n_acquiert_qu_une_fois` : second appel de `paid` sans effet ni événement.
- [ ] **Step 2: Run** `-Dtest='PolicyCommissionTest'`. Expected : FAIL sur les nouveaux cas.
- [ ] **Step 3: Implement** :
  - `Invoices` appelle `commissions.paid` après le lettrage et `commissions.cancelled` pour chaque échéance annulée ;
  - la politique appelle `record` :
    - `terms` nul pour le remboursement d'une résiliation ou d'une annulation ;
    - `terms` du prix de l'avenant ou du terme renouvelé sinon ;
  - les transitions sont des `update … where status = 'PENDING'`.
- [ ] **Step 4: Run** la même commande puis `-Dtest='Policy*Test,*Invoice*Test,Renewal*Test,ApplicationModulesTest'`. Expected : PASS.
- [ ] **Step 5: Commit** `feat(billing,policy): acquisition, reprises, avenants et renouvellements des commissions (3G-T7)`.

### Task 8: API des commissions et client front

**Files:**
- Create :
  - `.../billing/CommissionStatements.java`, `CommissionController.java`, `CommissionViews.java` ;
  - `.../policy/PolicyCommissionViews.java` (ou extension de `PolicyViews`).
- Modify :
  - `PolicyController.java`, `PolicyService.java` (`commissions(actor, policyId)`) ;
  - `contracts/openapi/policy.yaml`, `contracts/openapi/billing.yaml` ;
  - client généré ;
  - `frontend/packages/api-client/src/client.ts`, `index.ts`.
- Test :
  - `PolicyCommissionApiTest`, `CommissionStatementApiTest` (nouveaux) ;
  - `ContractConformanceTest` ;
  - `frontend/packages/api-client/src/client.test.ts`.

**Interfaces:**
- Consumes : `Commissions.forSubject`, `Intermediaries` (tâches 5 et 6).
- Produces :
  - `GET /api/v1/policies/{id}/commissions` → `PolicyCommissions { items: CommissionLineView[], _links: { self } }` ;
  - `GET /api/v1/commission-statements?period=YYYY-MM&organization=CODE` → `CommissionStatement { organization: { code, name, kind }, period, lines: CommissionLineView[], totals: Amount[], _links: { self } }` :
    - lignes `ACQUIRED` dont `acquiredOn` tombe dans le mois, triées par date puis numéro de quittance ;
    - période par défaut : le mois courant UTC ;
  - `CommissionLineView { id, policy: { id, number }, invoice: { id, number }, intermediary: { code, name }, channel, base: Amount, rate: string, amount: Amount, status, acquisition, acquiredOn?, reverses? }` ;
  - Client : `api.policyCommissions(id): Promise<PolicyCommissions>`, `api.commissionStatement({ period?, organization? }): Promise<CommissionStatement>`, types exportés.

- [ ] **Step 1: Write the failing tests**
  - `PolicyCommissionApiTest` :
    - `l_administrateur_voit_toutes_les_lignes` ;
    - `l_agent_de_l_intermediaire_voit_ses_lignes` ;
    - `un_agent_d_une_autre_organisation_ne_voit_rien` (200, `items` vide) ;
    - `contrat_inconnu_404`.
  - `CommissionStatementApiTest` :
    - `l_agent_voit_le_bordereau_de_son_organisation` (total du mois, lignes de reprise négatives comprises) ;
    - `l_administrateur_choisit_l_organisation` ;
    - `l_administrateur_sans_organisation_400` (`/organization`) ;
    - `un_agent_ne_voit_pas_une_autre_organisation_403` ;
    - `un_utilisateur_sans_organisation_403` ;
    - `periode_mal_formee_400` (`/period`, `2027-13`) ;
    - `une_ligne_en_attente_n_est_pas_au_bordereau`.
  - `client.test.ts` : `policyCommissions` et `commissionStatement` (paramètres de requête et réponse).
- [ ] **Step 2: Run** `-Dtest='PolicyCommissionApiTest,CommissionStatementApiTest,ContractConformanceTest'` et `pnpm --filter @skyrocket/api-client test`. Expected : FAIL.
- [ ] **Step 3: Implement** :
  - montants au format `Amount` existant ;
  - `rate` en texte à 4 décimales ;
  - génération du client, Spectral.
- [ ] **Step 4: Run** les mêmes commandes et `check-generated`. Expected : PASS.
- [ ] **Step 5: Commit** `feat(api): commissions d'un contrat et bordereau mensuel (3G-T8)`.

### Task 9: Écrans : commissions du contrat et bordereau mensuel

**Files:**
- Create :
  - `frontend/apps/mfe-subscription/src/policies/CommissionsSection.tsx` ;
  - `.../policies/CommissionsPage.tsx`, `commissions.test.tsx`.
- Modify :
  - `PolicyPage.tsx`, `policy-fixtures.ts` ;
  - `App.tsx` (route `commissions`), `sections.tsx` ;
  - `src/i18n.ts`, `subscription.css` (impression du bordereau).
- Test : `commissions.test.tsx`, `policy.test.tsx`.

**Interfaces:**
- Consumes : `api.policyCommissions`, `api.commissionStatement` (tâche 8).
- Produces : aucune.

- [ ] **Step 1: Write the failing tests**
  - Section « Commissions » de la page Contrat :
    - `affiche_les_lignes_du_contrat` : quittance, base, taux « 12 % », montant, statut « Acquise » ou « En attente d'encaissement » ;
    - `masquee_sans_ligne`.
  - Page « Commissions » :
    - `bordereau_du_mois_courant` : titre « Bordereau de commissions — janvier 2027 », lignes et total ;
    - `changer_de_mois_recharge_le_bordereau` ;
    - `l_administrateur_choisit_l_organisation` (liste des organisations intermédiaires) ;
    - `une_reprise_s_affiche_en_negatif` ;
    - `bordereau_vide` (« Aucune commission acquise ce mois-ci. ») ;
    - `imprimer_le_bordereau` (bouton « Imprimer », `window.print`).
  - Navigation : `l_onglet_commissions_figure_dans_la_souscription`.
- [ ] **Step 2: Run** `cd frontend/apps/mfe-subscription && pnpm -s vitest run src/policies`. Expected : FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** la même commande puis `cd frontend && pnpm verify` et `CHROMIUM_EXECUTABLE=/opt/pw-browsers/chromium pnpm -s budget`. Expected : PASS.
- [ ] **Step 5: Commit** `feat(souscription): commissions du contrat et bordereau mensuel (3G-T9)`.

### Task 10: Parcours, ADR-0050 et documentation

**Files:**
- Create : `docs/adr/0050-commissions.md`.
- Modify :
  - `frontend/scripts/e2e-subscription.mjs` ;
  - `docs/adr/README.md`, `docs/ETAT-AVANCEMENT.md`, `docs/PLAN-DIRECTEUR.md` (historique des versions) ;
  - glossaire et guides existants qui citent les commissions.
- Test : parcours `pnpm e2e:subscription` sur la pile locale.

**Interfaces:**
- Consumes : tout ce qui précède.

- [ ] **Step 1: Write the failing test** : dans `e2e-subscription.mjs`, après l'émission du contrat par « agent » (AG-KALOUM, règle `ISSUANCE`) :
  - la page Contrat montre la section « Commissions » et au moins une ligne « Acquise » ;
  - la page « Commissions » montre le bordereau du mois avec le numéro du contrat et un total non nul.
- [ ] **Step 2: Run** le parcours sur la pile locale (script `e2e-van.sh` adapté, sans Maven pendant le parcours). Expected : FAIL avant la mise à jour des données de dev chargées, PASS ensuite. Aucun autre parcours ne régresse.
- [ ] **Step 3: Write** :
  - ADR-0050 : barème par garantie et canal dans le produit, plafonds du pack, règle d'acquisition dans la délégation `ORGANIZATION`, une ligne par quittance, rattachement à l'émission, reprises, bordereau par date d'acquisition ; hors périmètre : taux négociés par intermédiaire, mandat d'encaissement, reversements, export Odoo ;
  - état d'avancement : ligne 3G, livrable « quittancement, encaissements et commissions » mis à jour, pourcentages ;
  - historique du plan directeur.
- [ ] **Step 4: Run** :
  - `cd backend && ./mvnw -B -q verify -pl core-platform -am` ;
  - `cd frontend && pnpm verify` ;
  - le budget ;
  - `check-generated` ;
  - Spectral.

  Expected : tout vert.
- [ ] **Step 5: Commit** `docs: ADR-0050 commissions, parcours et état d'avancement (3G-T10)`.
