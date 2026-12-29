# Phase 2O — Parcours mobile hors-ligne : brouillons de devis et pièces sans réseau — Plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Sur le terrain, sans réseau, l'agent saisit le devis d'un client et photographie ses pièces. L'ensemble est gardé chiffré sur son téléphone, puis envoyé tout seul au retour du réseau : le serveur crée le devis, revalide la saisie et lit les pièces. L'application s'ouvre même si le téléphone a fermé l'onglet.

**Architecture:** Une bibliothèque `@skyrocket/offline` porte un coffre IndexedDB chiffré (AES-GCM, une clé non exportable par utilisateur), la compression des photos et l'état du réseau. La souscription y garde les brouillons, les pièces et ce qu'il faut pour remplir le formulaire hors ligne (catalogue, offres, clients récents). Elle synchronise au retour du réseau avec des clés d'idempotence tirées des identifiants locaux : un envoi rejoué ne crée jamais deux devis. Le serveur reste la source de vérité. Il revalide tout, ne tarife et n'émet qu'en ligne, et garde la date de saisie déclarée. Le shell ouvre une session hors ligne à partir d'un profil récent, sans jeton : aucune API n'est appelée. Un service worker sert le shell et les microfrontends depuis le cache, et jamais l'API.

**Tech Stack:** React 19, TanStack Query, Web Crypto (AES-GCM), IndexedDB, service worker classique, Rsbuild (`output.manifest`), fake-indexeddb (tests), msw, Playwright (`context.setOffline`) ; Java 25, Spring Boot 4.2, PostgreSQL 18.

**Spec:** `docs/PLAN-DIRECTEUR.md` :
- §8.5, ligne « Hors-ligne » : service worker, IndexedDB chiffrée pour les brouillons et les pièces en attente, synchronisation en arrière-plan ;
- §8.5, « Hors-ligne au P0 » : brouillons de devis et capture des pièces sans réseau. La tarification et l'émission exigent une connexion. Le serveur reste la source de vérité et revalide tout brouillon synchronisé ;
- §12, exigence non fonctionnelle « Hors-ligne » ; décision n°6 (PWA mobile-first avec saisie hors-ligne pour le terrain) ;
- §1.3 : réseau intermittent, compression des images sur l'appareil ;
- §15.2, phase 2 : parcours mobile avec brouillons hors-ligne ;
- risque n°7.

## Global Constraints

- Maven uniquement ; `source /tmp/claude-0/s/846379751994/scratchpad/env.sh` avant `./mvnw`.
- Seule dépendance nouvelle : `fake-indexeddb` 6.2.9, en dépendance de développement.
- Coffre :
  - AES-GCM 256, avec un IV aléatoire de 12 octets par écriture ;
  - données associées `userId|kind|id` ;
  - clé générée non exportable, une par utilisateur (`sub` du jeton) ;
  - aucune donnée de client, réponse ou octet de pièce en clair dans IndexedDB.
- Profil hors ligne : `sub`, nom d'utilisateur, rôles et locataire, valable 7 jours après la dernière session en ligne. Il est effacé à la déconnexion. Sans lui, la connexion est demandée.
- Pièces : une photo est recompressée en JPEG (plus grand côté 1600 px, qualité 0,8) ; un PDF est gardé tel quel. Au-delà de 10 Mo, la pièce est refusée sur l'appareil.
- Synchronisation :
  - `Idempotency-Key` = identifiant local du brouillon pour le devis, de la pièce pour la pièce ;
  - `capturedOfflineAt` = heure d'enregistrement du brouillon sur l'appareil ;
  - le serveur la refuse si elle dépasse son heure de plus de 5 min, ou si elle date de plus de 30 jours.
- Service worker : l'API (`/api/`, `/dev/`) n'est jamais mise en cache.
- Budgets inchangés : shell ≤ 150 Ko compressés au démarrage, souscription ≤ 250 Ko.
- Écrans en français et en anglais ; tests front msw ; pas de `prettier --write` ; operationId = nom de la méthode Java.

## Review Focus

1. Brouillon envoyé deux fois (réponse perdue, deux onglets) : un seul devis — tests dans les tâches 2 et 6.
2. Brouillon dont la date d'effet est passée à la synchronisation : le serveur refuse. Le brouillon passe « À corriger », avec le message sous le champ — test dans la tâche 6.
3. Un autre agent se connecte sur le même téléphone : il ne lit ni n'envoie les brouillons du premier — tests dans les tâches 1 et 7.
4. Jeton expiré pendant la coupure : la synchronisation attend la connexion, sans rien perdre — tests dans les tâches 3 et 6.
5. Rien en clair dans IndexedDB (nom du client, réponses, octets de la photo) — tests dans les tâches 1 et 9.

---

### Task 1: Bibliothèque `@skyrocket/offline` : coffre chiffré

**Files:**
- Create: `frontend/packages/offline/` (`package.json`, `tsconfig.json`, `vitest.config.ts` en environnement node, `src/vault.ts`, `src/index.ts`)
- Test: `src/vault.test.ts`

**Interfaces:**
- Produces:
  - `openVault(userId: string, factory?: IDBFactory): Promise<Vault>` ;
  - `Vault` :
    - `put<T>(kind: string, id: string, value: T)`, `get<T>(kind, id)`, `list<T>(kind): Promise<{ id: string; value: T; updatedAt: string }[]>`, `remove(kind, id)` ;
    - `putBlob(id: string, blob: Blob)`, `getBlob(id): Promise<Blob | undefined>`, `removeBlob(id)` ;
    - `erase()` : données et clé de l'utilisateur.
  - Base `skyrocket-offline`, avec les magasins `keys`, `records` et `blobs`, et un index par utilisateur.

- [ ] Tests RED :
  - `un_brouillon_se_relit_apres_reouverture` ;
  - `rien_n_est_lisible_en_clair_dans_indexeddb` ;
  - `la_cle_n_est_pas_exportable` ;
  - `un_autre_utilisateur_ne_lit_pas_les_brouillons` (liste vide, et déchiffrement refusé avec sa clé) ;
  - `un_enregistrement_deplace_ne_se_dechiffre_pas` ;
  - `une_piece_se_relit_a_l_octet_pres` ;
  - `effacer_supprime_donnees_et_cle`.
- [ ] Implémenter ; vert ; `pnpm verify` ; commit `feat(offline): coffre chiffré sur l'appareil`.

### Task 2: Saisie hors ligne datée côté serveur

**Files:**
- Modify:
  - migration `quote/V2026_12_29_1000__saisie_hors_ligne.sql` (`quote.quote.captured_offline_at timestamptz`) ;
  - `QuoteInput`, `QuoteService` (validation de la date), le dépôt, la vue du devis (`capturedOfflineAt`), l'historique (« Saisi hors ligne le … ») ;
  - `contracts/openapi/quote.yaml` ; types générés ; `api-client` (`Quote.capturedOfflineAt`, `QuoteInput.capturedOfflineAt`).
- Test: `QuoteApiTest` ou `QuoteOfflineCaptureTest`

**Interfaces:**
- Produces: `capturedOfflineAt?: string` (date-heure) dans `QuoteInput` et dans `Quote`.

- [ ] Tests RED :
  - `un_devis_saisi_hors_ligne_garde_sa_date_de_saisie` ;
  - `une_date_de_saisie_future_est_refusee` (400, `/capturedOfflineAt`) ;
  - `une_date_de_saisie_de_plus_de_30_jours_est_refusee` ;
  - `le_meme_brouillon_renvoye_ne_cree_qu_un_devis` (même `Idempotency-Key`, même corps : même devis).
- [ ] Implémenter ; vert, avec `ContractConformanceTest` ; Spectral ; `check-generated` ; commit `feat(quote): date de saisie hors ligne`.

### Task 3: Shell : session hors ligne et identité transmise

**Files:**
- Modify:
  - `packages/auth` (statut `offline` ; profil hors ligne en localStorage `skyrocket.offline.profile`) ;
  - `packages/mfe-runtime/src/props.ts` (`userId?: string`, `offline?: boolean`) ;
  - le shell : il transmet `userId` et `offline`, et affiche un bandeau `role="status"` « Hors ligne : vos brouillons restent sur cet appareil et partiront au retour du réseau. ».
- Test: `auth.test.tsx`, `shell.test.tsx`

- [ ] Tests RED :
  - `hors_ligne_avec_un_profil_recent_la_session_est_hors_ligne` (sans jeton) ;
  - `hors_ligne_sans_profil_la_connexion_est_demandee` ;
  - `un_profil_de_plus_de_7_jours_ne_vaut_plus` ;
  - `le_retour_du_reseau_relit_la_session` ;
  - `la_deconnexion_efface_le_profil` ;
  - `le_shell_hors_ligne_monte_la_souscription_avec_l_identite`.
- [ ] Implémenter ; `pnpm verify` ; budget (shell ≤ 150 Ko) ; commit `feat(shell): session hors ligne`.

### Task 4: Souscription : brouillon gardé sur l'appareil

**Files:**
- Create: `apps/mfe-subscription/src/offline/` :
  - `OfflineContext.tsx` : coffre de l'utilisateur, état du réseau ;
  - `offline-cache.ts` : le catalogue, les offres lues et les clients ouverts sont gardés au coffre ; des lectures de secours les relisent sans réseau ;
  - `drafts.ts` : `OfflineDraft { id, partyId, partyName, draft: QuoteDraft, productName, capturedAt, status: 'PENDING' | 'INVALID' | 'PARTIAL', errors: Record<string, string>, quoteId? }`.
- Modify: `App.tsx` (props `userId` et `offline`), `NewQuotePage` (hors ligne ou panne réseau à l'envoi : brouillon gardé, puis `/brouillons/:id`), `PartyPage` (client gardé), `i18n.ts`
- Test: `offline/offline-quote.test.tsx`

- [ ] Tests RED :
  - `hors_ligne_le_devis_est_garde_sur_l_appareil` ;
  - `une_panne_reseau_a_l_envoi_garde_le_brouillon` ;
  - `hors_ligne_le_formulaire_se_remplit_depuis_l_offre_gardee` ;
  - `sans_offre_gardee_le_formulaire_le_dit` ;
  - `les_erreurs_de_saisie_bloquent_aussi_hors_ligne`.
- [ ] Implémenter ; `pnpm verify` ; commit `feat(subscription): brouillon de devis hors ligne`.

### Task 5: Pièces capturées hors ligne, compressées sur l'appareil

**Files:**
- Create: `packages/offline/src/images.ts`. `compressImage(file: Blob, options?)` : décodage et encodage injectables, défaut `createImageBitmap` et canvas `toBlob` ; `fitWithin(width, height, maxSide)`.
- Create: `apps/mfe-subscription/src/offline/DraftPage.tsx` (`/brouillons/:id`) :
  - résumé du brouillon ;
  - pièces : type de pièce, champ `accept="image/*,application/pdf" capture="environment"`, liste, retrait ;
  - reprise de la saisie.
- Test: `packages/offline/src/images.test.ts`, `offline/offline-pieces.test.tsx`

- [ ] Tests RED :
  - `le_plus_grand_cote_est_ramene_a_1600` ;
  - `une_petite_image_n_est_pas_agrandie` ;
  - `une_piece_photographiee_hors_ligne_est_gardee_compressee` ;
  - `un_pdf_est_garde_tel_quel` ;
  - `une_piece_trop_lourde_est_refusee` ;
  - `une_piece_se_retire` ;
  - `la_saisie_du_brouillon_se_reprend`.
- [ ] Implémenter ; `pnpm verify` ; commit `feat(subscription): pièces capturées hors ligne`.

### Task 6: Synchronisation au retour du réseau

**Files:**
- Create:
  - `apps/mfe-subscription/src/offline/sync.ts` : `synchronize(vault, api, now)` → `SyncReport` ;
  - `useOfflineSync()` : à l'ouverture en ligne, à l'événement `online`, puis toutes les 60 s tant qu'un brouillon attend ; un seul envoi à la fois.
- Test: `offline/offline-sync.test.tsx`

**Interfaces:**
- Consumes:
  - `api.createQuote(input, idempotencyKey)` avec `capturedOfflineAt` (tâche 2) ;
  - `api.uploadQuoteDocument(quoteId, type, blob, fileName, idempotencyKey)`.
- Produces: enregistrement `sent` `{ draftId, quoteId, quoteNumber, partyName, sentAt }`, gardé 7 jours.

- [ ] Tests RED :
  - `au_retour_du_reseau_le_brouillon_devient_un_devis` ;
  - `les_pieces_suivent_le_devis_et_quittent_l_appareil` ;
  - `un_envoi_interrompu_reprend_sans_doublon` ;
  - `un_refus_de_validation_rend_le_brouillon_a_corriger` (400 : erreurs par champ) ;
  - `une_piece_refusee_reste_sur_l_appareil_avec_le_motif` ;
  - `sans_session_la_synchronisation_attend` (401) ;
  - `une_panne_serveur_laisse_le_brouillon_en_attente`.
- [ ] Implémenter ; `pnpm verify` ; commit `feat(subscription): synchronisation des brouillons`.

### Task 7: Page « Brouillons hors ligne »

**Files:**
- Create: `apps/mfe-subscription/src/offline/DraftsPage.tsx` (`/brouillons`) :
  - brouillons et leur état : « En attente », « À corriger », « Envoi partiel » ;
  - devis envoyés, avec leur lien ;
  - « Synchroniser maintenant » ;
  - suppression confirmée ;
  - nouveau devis pour un client récent ;
  - entrée de navigation avec le nombre de brouillons.
- Test: `offline/offline-drafts.test.tsx`

- [ ] Tests RED :
  - `la_liste_montre_les_brouillons_et_leur_etat` ;
  - `synchroniser_maintenant_envoie_les_brouillons` ;
  - `un_brouillon_se_supprime_apres_confirmation` ;
  - `hors_ligne_un_devis_se_commence_pour_un_client_recent` ;
  - `les_devis_envoyes_renvoient_au_devis` ;
  - `un_autre_utilisateur_ne_voit_pas_les_brouillons`.
- [ ] Implémenter ; `pnpm verify` ; budget ; commit `feat(subscription): page des brouillons hors ligne`.

### Task 8: Service worker : ouvrir l'application sans réseau

**Files:**
- Create: `apps/shell/public/sw.js` (classique). Le routage `route(request, remotes)` est exposé sur `self` pour les tests :
  - navigation : réseau d'abord, puis `/index.html` gardé ;
  - `/static/` du shell et des distants : cache d'abord ;
  - `mf-manifest.json` et `remoteEntry.js` des distants : réseau d'abord ;
  - `/api/` et `/dev/` : réseau seul.
  - À l'installation, les fichiers de `/manifest.json` (Rsbuild `output.manifest`) sont mis en cache ; le message `WARM` met en cache les fichiers listés par chaque manifeste distant.
- Modify: `rsbuild.config.ts` du shell (`output.manifest`), `bootstrap.tsx` (inscription en production seulement, puis `WARM` avec les origines des distants)
- Test: `apps/shell/src/service-worker.test.ts` (le fichier est chargé dans un contexte `vm` avec un `self` simulé)

- [ ] Tests RED :
  - `l_api_n_est_jamais_mise_en_cache` ;
  - `une_navigation_hors_ligne_rend_la_page_gardee` ;
  - `les_fichiers_statiques_se_servent_du_cache` ;
  - `le_manifeste_d_un_distant_se_relit_d_abord_sur_le_reseau` ;
  - `warm_garde_les_fichiers_du_manifeste_distant`.
- [ ] Implémenter ; `pnpm verify` ; budget ; commit `feat(shell): service worker hors ligne`.

### Task 9: Parcours, ADR-0043, documentation

**Files:**
- Create: `frontend/scripts/e2e-offline.mjs`. Il s'exécute après `e2e:subscription`, avec l'agent et Mamadou DIALLO :
  - l'agent ouvre la fiche de Mamadou et le formulaire de devis, puis passe hors ligne ; le bandeau s'affiche ;
  - il saisit le devis : « Gardé sur cet appareil » ; il ajoute la pièce d'identité ;
  - IndexedDB ne contient ni « DIALLO » ni les octets du spécimen ;
  - il recharge hors ligne : l'application s'ouvre et le brouillon est listé « En attente » avec sa pièce ;
  - au retour du réseau, le brouillon est envoyé ; le devis montre « Saisi hors ligne le … » et la pièce d'identité « Validée ».
- Modify:
  - `frontend/package.json` (`e2e:offline`) ;
  - `.github/workflows/ci.yml` (étape après la souscription) ;
  - `docs/adr/0043-hors-ligne.md` ; `docs/adr/README.md` ;
  - `docs/PLAN-DIRECTEUR.md` (0.28) ; `docs/ETAT-AVANCEMENT.md`.
- [ ] Parcours complet vert ; `npm run -s build` du site ; commit `test(e2e): parcours hors ligne ; docs: ADR-0043`.

## Closing checks

- `cd backend && ./mvnw -B -q verify` → exit 0.
- `cd tools/spectral && npm run -s lint && npm test` → aucune alerte.
- `cd frontend/packages/api-client && pnpm -s check-generated` → « Types d'API à jour. »
- `cd frontend && pnpm verify` ; `CHROMIUM_EXECUTABLE=/opt/pw-browsers/chromium pnpm budget` → tout ✔.
- `cd tools/docs-site && npm run -s build` → site généré.

Reportés :
- création d'un client hors ligne (dédoublonnage à la synchronisation) ;
- tarification indicative hors ligne ;
- synchronisation en arrière-plan par Background Sync, onglet fermé ;
- verrou de l'application par code local ;
- effacement à distance des brouillons d'un appareil perdu ;
- application native (P2).
