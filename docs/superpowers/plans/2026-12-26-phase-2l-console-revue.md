# Phase 2L — Console de revue des pièces et audit par échantillonnage — Plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Donner aux agents habilités une console dédiée à la revue des pièces par exception : file priorisée par délai, image et champs lus côte à côte avec les zones surlignées, valeurs corrigeables et contrôles rejoués, décision motivée ; auditer par échantillonnage une part des validations automatiques ; garder les corrections pour le jeu d'évaluation.

**Architecture:** Le module `docai` (2K) gagne les zones des champs lus (schéma d'extraction 2026.2), l'image de revue (JPEG normalisé recalculé depuis l'original, jamais le fichier du client), la file de revue (`listDocumentReviews`), la vérification d'une correction sans effet (`checkQuoteDocument`), les corrections dans la décision (table `docai.correction`) et l'audit (`auditQuoteDocument`, tâche `DOCUMENT_AUDIT`, échantillon déterministe par politique). Un nouveau microfrontend `mfe-docai-review` sous `/revue-pieces` porte la file et la page de revue ; les tâches de revue et d'audit y mènent.

**Tech Stack:** Java 25, Spring Boot 4.2, JdbcClient, PostgreSQL 18 (RLS), PDFBox/ImageIO, anthropic-java 3.24.0, React 19 + TanStack Query, Module Federation 2 (rsbuild), msw, Playwright.

**Spec:** `docs/PLAN-DIRECTEUR.md` §7.6 (verrou, forçage tracé), §7.7 (revue humaine par exception), §7.8 (audit par échantillonnage, corrections), §7.9 (zones en pixels), décision n°20 (72 h, paramétrable par produit) ; ADR-0012 et ADR-0013.

## Global Constraints

- Maven uniquement ; `source /tmp/claude-0/s/846379751994/scratchpad/env.sh` avant `./mvnw`.
- « Le modèle lit, les règles décident » : une correction humaine rejoue les mêmes contrôles déterministes ; seule la décision motivée d'un agent change l'état.
- L'image servie est le JPEG normalisé envoyé au modèle (mêmes coordonnées que les zones), jamais l'octet déposé par le client ; `X-Content-Type-Options: nosniff`, `Cache-Control: no-store`.
- Lecture de l'image et décisions réservées à `UNDERWRITER` et `TENANT_ADMIN` ; chaque lecture d'image est journalisée (`document.viewed`), sans donnée personnelle.
- Délai de revue : `reviewDelay` de la politique (défaut 72 h) ; audit : `auditRate` de la politique (0 à 1, 2 à 5 % visés en production), délai de l'audit 7 jours.
- Motif obligatoire (1 à 500 caractères) pour toute décision et tout audit.
- operationId = nom de la méthode Java ; composants OpenAPI préfixés `Docai` ; verbes Spectral `check` et `audit` admis.
- Messages et écrans en français et en anglais ; tests front msw ; pas de `prettier --write`.

## Review Focus

1. Correction d'un champ hors du type de pièce (ou valeur de plus de 200 caractères) : 400 sur `/corrections/{champ}`, rien d'enregistré — test dans la tâche 4.
2. Audit qui infirme une validation automatique après l'émission du contrat : le contrat n'est pas touché, la pièce reste validée, l'infirmation est tracée — test dans la tâche 5.
3. Zone hors de l'image ou de taille nulle renvoyée par le modèle : ignorée, jamais une erreur — test dans la tâche 1.
4. Deux agents décident la même pièce depuis la console : le second reçoit 412 et la page le dit — tests dans les tâches 4 et 8.
5. Courtier ou autre locataire sur l'image, la file ou l'audit : 403 ou 404 — tests dans les tâches 2, 3 et 5.

---

### Task 1: Zones des champs lus

**Files:**
- Modify: `docai/checks/ExtractedField.java` (`record Box(int x, int y, int width, int height)` imbriqué, champ `box` nullable, constructeur à deux arguments gardé), `docai/claude/ExtractionSchemas.java` (VERSION `2026.2`, `box` : `anyOf` objet `{x, y, width, height}` entiers ou `null`), `docai/claude/ExtractionPrompt.java` (VERSION suivante : zones en pixels de l'image reçue), `docai/claude/ClaudeDocumentUnderstanding.java`, `docai/SpecimenDocumentUnderstanding.java` (`box: [x, y, w, h]`), `docai/DocaiViews.java` (`FieldView.box`), `api/openapi/docai.yaml` (`DocaiFieldBox`), `frontend/scripts/fixtures/specimens/generate.py` (zones calculées par `textbbox`, PNG régénérés)
- Test: `ClaudeDocumentUnderstandingTest`, `SpecimenDocumentUnderstandingTest`, `DocaiApiTest`

**Interfaces:**
- Produces: `ExtractedField(String value, double confidence, Box box)` ; `FieldView(String name, String value, double confidence, Box box)` ; JSON `box: {x, y, width, height}` absent quand nul.

- [ ] Tests RED : `lit_la_zone_de_chaque_champ` (zone 380, 150, 300, 30 rendue telle quelle) ; `une_zone_negative_ou_vide_est_ignoree` (largeur 0 ou x < 0 → `box` nul, valeur gardée) ; `lit_les_zones_du_specimen` ; `la_vue_d_une_piece_porte_les_zones` (`fields[0].box.width > 0`).
- [ ] Implémenter ; une décision 2K sans zone se relit (zone nulle). Régénérer les spécimens (`python3 frontend/scripts/fixtures/specimens/generate.py`).
- [ ] Vert : `./mvnw -B -q -pl core-platform test -Dtest='ClaudeDocumentUnderstandingTest,SpecimenDocumentUnderstandingTest,DocaiApiTest,ContractConformanceTest' -Dsurefire.failIfNoSpecifiedTests=false` ; Spectral.
- [ ] Commit `feat(docai): zones des champs lus`.

### Task 2: Image de revue

**Files:**
- Modify: `docai/DocumentPieces.java` (`byte[] reviewImage(Actor, UUID quoteId, UUID pieceId)`), `docai/DocaiController.java` (`GET /api/v1/quotes/{id}/documents/{pieceId}/image`, operationId `getQuoteDocumentImage`), `api/openapi/docai.yaml`
- Test: `DocaiApiTest`

**Interfaces:**
- Produces: `getQuoteDocumentImage` → 200 `image/jpeg` (corps : `ImageQuality.assess(original, type).normalizedJpeg()`), `Content-Disposition: inline; filename="piece-<type>.jpg"`, `Cache-Control: no-store`, `X-Content-Type-Options: nosniff` ; 403 hors `UNDERWRITER`/`TENANT_ADMIN` ; 404 pièce d'un autre dossier ou indécodable (« Image de la pièce indisponible. ») ; journal `document.viewed` (type, pieceId).

- [ ] Tests RED : `l_image_de_revue_est_le_jpeg_normalise` (type, en-têtes, décodable en 1200 × 760) ; `le_courtier_ne_voit_pas_l_image` (403) ; `une_piece_indecodable_n_a_pas_d_image` (404) ; `la_lecture_de_l_image_est_journalisee`.
- [ ] Implémenter ; vert ; Spectral ; commit `feat(docai): image de revue des pièces`.

### Task 3: File de revue priorisée et délai par produit

**Files:**
- Modify: `docai/policy/DecisionPolicy.java` et `DecisionPolicyReader.java` (`reviewDelay` ISO-8601, défaut `PT72H`, de `PT1H` à `P30D` ; `auditRate` de 0 à 1, défaut 0), `docai/policy/DecisionPolicies.java` (`Optional<DecisionPolicy> byCode(String code, String version)`), `task/OpenTask.java` (champ `Duration due` nullable, constructeur à dix arguments gardé), `task/TaskService.java` (délai de l'`OpenTask` prioritaire sur celui du type), `docai/PieceProcessor.java` (tâche à `reviewDelay`, lien `/revue-pieces/devis/{quoteId}/pieces/{pieceId}`), `docai/PieceRepository.java`, Create: `docai/DocumentReviews.java`, `docai/DocumentReviewController.java`, `api/openapi/docai.yaml`, politiques de test et de dev
- Test: `DecisionPolicyReaderTest`, `DocumentReviewsTest`, `DocaiWorkerTest`

**Interfaces:**
- Produces: `GET /api/v1/document-reviews?kind=REVIEW|AUDIT&limit=1..100` (défaut REVIEW, 50), operationId `listDocumentReviews` → `{items: [{pieceId, quoteId, quoteReference, partyName, type, label, status, instruction, uploadedAt, queuedAt, dueAt, overdue}]}` trié par `dueAt` croissant ; REVIEW = pièces `TO_REVIEW`, `dueAt = decidedAt + reviewDelay` ; AUDIT = pièces à l'audit (tâche 5), `dueAt = decidedAt + 7 j` ; 403 hors `UNDERWRITER`/`TENANT_ADMIN`.

- [ ] Tests RED : `lit_le_delai_de_revue_et_le_taux_d_audit` ; `refuse_un_delai_hors_bornes` ; `la_file_est_triee_par_echeance` ; `une_piece_en_retard_est_signalee` ; `le_courtier_n_a_pas_acces_a_la_file` ; `la_file_ignore_les_autres_locataires` ; `la_tache_de_revue_suit_le_delai_de_la_politique_et_mene_a_la_console`.
- [ ] Implémenter ; vert ; Spectral ; commit `feat(docai): file de revue priorisée`.

### Task 4: Corrections vérifiées et décision corrigée

**Files:**
- Create: `db/migration/docai/V2026_12_26_1000__corrections.sql` (`docai.correction` : tenant_id, piece_id, document_type, field, model_value, corrected_value, model, schema_version, corrected_by, corrected_at ; RLS ; aucune mise à jour), `docai/DossierContexts.java` (contexte du dossier tiré de `PieceProcessor`)
- Modify: `docai/DocumentPieces.java` (`CheckPreview check(Actor, UUID quoteId, UUID pieceId, Map<String,String> corrections)` ; `decide(…, Map<String,String> corrections, …)`), `docai/PieceDecision.java` (`corrections: [{field, before, after}]`), `docai/DocaiController.java` (`POST …/documents/{pieceId}/checks`, operationId `checkQuoteDocument` ; corps de décision `corrections` facultatif), `api/openapi/docai.yaml`
- Test: `DocumentCorrectionsTest`, `DocaiApiTest`

**Interfaces:**
- Produces: `checkQuoteDocument` → `{status, instruction, checks[]}` : contrôles rejoués sur les champs lus remplacés par les corrections (confiance 1,0, zone gardée), sans effet ; `decideQuoteDocument` accepte `corrections` : champs inconnus du type ou valeur de plus de 200 caractères → 400 `/corrections/{champ}` ; la décision garde les champs corrigés, les contrôles rejoués suivis de `HUMAN`, la liste des corrections ; une ligne `docai.correction` par champ changé.

- [ ] Tests RED : `une_correction_rejoue_les_controles_sans_rien_changer` (VIN corrigé → `VIN` réussi, pièce toujours `TO_REVIEW`) ; `un_champ_inconnu_est_refuse` ; `une_valeur_trop_longue_est_refusee` ; `la_decision_garde_les_corrections_pour_le_jeu_d_evaluation` ; `une_decision_concurrente_recoit_412`.
- [ ] Implémenter ; vert ; Spectral ; commit `feat(docai): corrections vérifiées dans la décision`.

### Task 5: Audit par échantillonnage des validations automatiques

**Files:**
- Create: `db/migration/docai/V2026_12_26_1010__audit.sql` (`docai.piece.audit_status` : null, `SAMPLED`, `CONFIRMED`, `OVERTURNED` ; `audit` jsonb), `db/migration/task/V2026_12_26_1020__audit_pieces.sql` (type `DOCUMENT_AUDIT`), `docai/AuditSampler.java`
- Modify: `task/TaskKind.java` (`DOCUMENT_AUDIT`, 168 h), `docai/PieceProcessor.java` (validation automatique échantillonnée → `SAMPLED` et tâche d'audit), `docai/DocumentPieces.java` (`audit(Actor, UUID quoteId, UUID pieceId, String outcome, String reason, LongConsumer precondition)`), `docai/DocaiController.java` (`POST …/documents/{pieceId}/audit`, operationId `auditQuoteDocument`), `docai/DocaiViews.java` (`audit` dans la vue), `api/openapi/docai.yaml`, `api/openapi/task.yaml`, `tools/spectral` (verbe `audit`), `mfe-tasks` (libellé)
- Test: `AuditSamplerTest`, `DocumentAuditTest`

**Interfaces:**
- Produces: `AuditSampler.sampled(UUID pieceId, double rate)` = `Integer.toUnsignedLong(pieceId.hashCode()) % 10_000 < rate × 10 000` ; `auditQuoteDocument` (If-Match) : `CONFIRMED` ferme l'audit ; `OVERTURNED` avant l'émission → pièce `REJECTED` (consigne « Refusée à l'audit par {agent} : {motif} », dossier incomplet de nouveau), après l'émission → pièce gardée `VALIDATED`, infirmation tracée ; 409 hors `SAMPLED` ; journal `document.audited` ; la file AUDIT de la tâche 3 liste les `SAMPLED`.

- [ ] Tests RED : `l_echantillon_est_deterministe_et_suit_le_taux` ; `une_validation_echantillonnee_ouvre_un_audit` ; `sans_taux_aucun_audit` ; `confirmer_ferme_l_audit` ; `infirmer_avant_l_emission_refuse_la_piece` ; `infirmer_apres_l_emission_ne_touche_pas_le_contrat` ; `une_piece_non_echantillonnee_ne_s_audite_pas` (409).
- [ ] Implémenter ; vert ; Spectral ; commit `feat(docai): audit par échantillonnage`.

### Task 6: Client API

**Files:**
- Modify: `frontend/packages/api-client/src/{client.ts,types.ts,index.ts,client.test.ts}` (types régénérés)

**Interfaces:**
- Produces: `listDocumentReviews(kind?, limit?)`, `getQuoteDocumentImage(quoteId, pieceId): Promise<Blob>`, `checkQuoteDocument(quoteId, pieceId, corrections)`, `decideQuoteDocument(…, { decision, reason, corrections? }, etag)`, `auditQuoteDocument(quoteId, pieceId, { outcome, reason }, etag)` ; types `DocumentReview`, `DocumentReviewKind`, `FieldBox`, `CheckPreview`, `PieceAudit`.

- [ ] Tests RED : `lit_la_file_de_revue`, `lit_l_image_en_blob`, `verifie_une_correction`, `audite_une_piece` ; vert : `pnpm -s generate && pnpm -s check-generated && pnpm -s typecheck && npx vitest run` ; commit `feat(api-client): console de revue des pièces`.

### Task 7: Microfrontend `mfe-docai-review` et file de revue

**Files:**
- Create: `frontend/apps/mfe-docai-review/` (sur le modèle de `mfe-tasks` : port 3005, nom `mfe_docai_review`, `App.tsx`, `QueuePage.tsx`, `i18n.ts`, `docai-review.css`, tests)
- Modify: `apps/shell` (`rsbuild.config.ts`, `federated-remotes.ts`, `remotes.ts`, `navigation.ts` : module `docaiReview`, `/revue-pieces`, rôles `UNDERWRITER`, `TENANT_ADMIN` ; `i18n.ts` « Revue des pièces » / « Document review »), `scripts/browser-support.mjs`, `scripts/check-bundle-budget.mjs` (250 Ko), `.github/workflows/ci.yml`, `frontend/README.md`

**Interfaces:**
- Produces: routes `/revue-pieces` (file, onglets « À vérifier » et « Audit ») et `/revue-pieces/devis/:quoteId/pieces/:pieceId` (tâche 8).

- [ ] Tests RED : `la_file_liste_les_pieces_par_echeance`, `une_piece_en_retard_porte_un_badge`, `l_onglet_audit_lit_la_file_d_audit`, `une_file_vide_le_dit` ; shell : `navigation` propose « Revue des pièces » au souscripteur, pas au courtier.
- [ ] Implémenter ; vert : `pnpm verify` ; budget ; commit `feat(mfe-docai-review): file de revue des pièces`.

### Task 8: Page de revue

**Files:**
- Create: `frontend/apps/mfe-docai-review/src/ReviewPage.tsx`, `PieceImage.tsx` (image en URL d'objet, calque SVG des zones à l'échelle), tests

**Interfaces:**
- Consumes: tâche 6.

- [ ] Tests RED : `l_image_et_les_zones_s_affichent` ; `survoler_un_champ_surligne_sa_zone` ; `corriger_et_verifier_montre_les_controles_rejoues` ; `la_decision_envoie_les_corrections_et_le_motif` ; `le_motif_est_obligatoire` ; `une_decision_concurrente_est_signalee` (412) ; `l_audit_se_confirme_avec_un_motif`.
- [ ] Implémenter ; vert : `pnpm verify` ; budget ; commit `feat(mfe-docai-review): page de revue`.

### Task 9: Parcours, ADR-0040, documentation

**Files:**
- Modify: spécimen `carte-grise-conjoint` (VIN lu `VF1RFBOOX56123456`, image portant le VIN exact), politique de dev (`auditRate` 1, `reviewDelay` `PT72H`), `frontend/scripts/e2e-subscription.mjs` (la carte grise se décide depuis la console : tâche de la corbeille, image et zones, VIN corrigé puis vérifié, validation motivée ; audit de la pièce d'identité confirmé), script de lancement (sixième microfrontend), `docs/adr/0040-console-revue-pieces.md`, `docs/adr/README.md`, `docs/PLAN-DIRECTEUR.md` (0.25), `docs/ETAT-AVANCEMENT.md`
- [ ] Parcours complet vert ; `npm run -s build` du site ; commit `test(e2e): console de revue ; docs: ADR-0040`.

## Closing checks

- `cd backend && ./mvnw -B -q verify` → exit 0.
- `cd tools/spectral && npm run -s lint && npm test` → aucune alerte.
- `cd frontend/packages/api-client && pnpm -s check-generated` → « Types d'API à jour. »
- `cd frontend && pnpm verify` ; `CHROMIUM_EXECUTABLE=/opt/pw-browsers/chromium pnpm budget` → tout ✔.
- `cd tools/docs-site && npm run -s build` → site généré.

Reportés : jeu d'évaluation `docai-evals` et mesures (exactitude par champ, taux automatique, faux acceptés) en intégration continue, recalibration des seuils, export des corrections, cellule centrale de revue inter-agences, revue des photos du véhicule.
