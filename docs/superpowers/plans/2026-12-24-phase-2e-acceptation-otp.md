# Phase 2E — Acceptation par code à usage unique et dossier de preuve : plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Le client accepte un devis émis en donnant le code à usage unique reçu par SMS ou WhatsApp ; chaque étape (présentation des documents précontractuels, envoi du code, consentement) est horodatée, hachée, chaînée et cachetée dans un dossier de preuve que l'intermédiaire consulte et dont l'intégrité se vérifie.

**Architecture:** Un module `evidence` (schéma `evidence`, en ajout seul) tient un dossier par objet (`QUOTE` aujourd'hui, `POLICY` demain) : chaque étape porte l'empreinte SHA-256 de ses champs et de l'étape précédente, et un cachet Ed25519 de cette empreinte ; la relecture recalcule la chaîne et vérifie les cachets. Un module `messaging` expose le port d'envoi `OutboundMessages` (SMS, WhatsApp) : au P0, une boîte en mémoire pour le développement et les tests (`provider: memory`, route `/dev/messages`), sinon un adaptateur qui refuse (503) en attendant l'incrément « SMS et WhatsApp ». Le module `quote` gagne l'état `ACCEPTED` : la demande d'acceptation tire un code à 6 chiffres (seul son HMAC est stocké), l'envoie au téléphone du client et ouvre le dossier ; la saisie du bon code accepte le devis.

**Tech Stack:** Java 25, Spring Boot 4.2, Spring Modulith, Jackson 3, JdbcClient, Flyway, PostgreSQL 18, JCA (Ed25519, HmacSHA256) ; React 19, TanStack Query 5, MSW, vitest, pnpm/nx ; Playwright.

**Spec:** `docs/PLAN-DIRECTEUR.md` §5.1 étape 8 « Recueillir l'acceptation », §5.2 (`ISSUED → ACCEPTED`, `ACCEPTED → EXPIRED`), §5.5 (niveau de signature P0 : code à usage unique et dossier de preuve), R4 (vente numérique, règlement CIMA n°01 de 2024 : chaque étape horodatée, hachée, signée), §9.x MCP (« l'acceptation d'un devis vient toujours du client lui-même »), §13 (limitation de débit, codes à usage unique) ; ADR-0031 (devis), ADR-0033 (déclaration archivée).

## Global Constraints

- Build Maven (`./mvnw`), jamais Gradle. Flyway partage un seul historique de versions : `evidence` en `V2026_12_24_1700`, `quote` en `V2026_12_24_1710`. Le dossier `db/migration/evidence` s'ajoute aux `locations` de `application.yml` et `application-dev.yml`.
- Code : 6 chiffres tirés par `SecureRandom` ; seul `HMAC-SHA256(clé, quoteId + ":" + code)` est stocké (hexadécimal). Validité `skyrocket.acceptance.code-validity` = `10m` ; `max-attempts` = 5 ; nouveau code possible après `resend-after` = `60s` ; au plus `max-codes-per-hour` = 3 codes par devis sur une heure glissante. Clé `skyrocket.acceptance.code-key` (base64, ≥ 32 octets), vide par défaut : vide ⇒ 503 `ACCEPTANCE_UNAVAILABLE`.
- Le code n'apparaît jamais dans une réponse d'API, le journal d'audit, le dossier de preuve ni les journaux applicatifs : seulement dans le message envoyé.
- Message (langue préférée du client, à défaut `fr`) — fr : « SkyRocket : votre code {code} vaut acceptation du devis {référence} (prime TTC {montant} {devise}). Valable 10 min. Ne le donnez que pour accepter ce devis. » ; en : « SkyRocket: your code {code} accepts quote {reference} (total premium {amount} {currency}). Valid 10 min. Only share it to accept this quote. »
- Canaux : `SMS` vers le téléphone principal du client ; `WHATSAPP` vers son premier téléphone joignable par WhatsApp. Sans téléphone utilisable pour le canal : 409 `CONTACT_CHANNEL_UNAVAILABLE`.
- Cachet : signature Ed25519 de l'empreinte hexadécimale (UTF-8), en base64 ; clé privée PKCS#8 en base64 dans `skyrocket.evidence.seal-key` (vide par défaut ⇒ 503 `EVIDENCE_SEAL_UNAVAILABLE`) ; identifiant de clé = 16 premiers caractères hexadécimaux du SHA-256 de la clé publique (X.509 DER). Clés de développement et de test générées pour l'occasion, déclarées sans valeur.
- Empreinte d'une étape : SHA-256 du tableau JSON compact `[previousHash, tenantId, subjectType, subjectId, sequence, occurredAt, step, subjectLabel, actorSubject, actorName, ip, userAgent, documents, details]`, `occurredAt` en ISO-8601 UTC à la microseconde, `documents` et `details` en JSON canonique (clés triées). Première étape : `previousHash` = 64 zéros.
- Étapes du dossier d'un devis : `DOCUMENTS_PRESENTED` (devis, déclaration, conditions générales : empreinte de chacun), `CODE_SENT` (canal, destinataire, expiration), `CONSENT_GIVEN` (canal, destinataire, instant d'envoi du code accepté). Les essais manqués vont au journal d'audit, pas au dossier.
- Messages et libellés en français et en anglais. Nouveaux codes d'erreur : `ACCEPTANCE_CODE_EXPIRED` (409), `CONTACT_CHANNEL_UNAVAILABLE` (409), `TOO_MANY_REQUESTS` (429, réessayable, en-tête `Retry-After` en secondes), `ACCEPTANCE_UNAVAILABLE` (503), `MESSAGING_UNAVAILABLE` (503), `EVIDENCE_SEAL_UNAVAILABLE` (503).

## Review Focus

1. Un code faux compte un essai même si la requête échoue (l'essai n'est pas annulé avec la transaction) ; au cinquième, le code est verrouillé ; une nouvelle demande remplace l'ancien code, qui ne vaut plus rien.
2. Un code n'accepte que son devis et sa révision, une seule fois, avant son expiration et avant la fin de validité du devis ; rejouer le bon code après l'acceptation rend 409 sans nouvelle étape au dossier.
3. Le code ne sort jamais du message : ni réponse, ni audit, ni dossier, ni journal ; la route `/dev/messages` n'existe qu'avec `provider: memory`.
4. Toute modification d'une étape stockée (par le propriétaire de la table) rend l'intégrité fausse à cette étape ; le cachet se vérifie avec la clé publique rendue dans le dossier.
5. Deux acceptations simultanées avec le bon code : une seule réussit, une seule étape `CONSENT_GIVEN`.

---

### Task 1: Module `evidence` : dossier de preuve chaîné et cacheté

**Files:**
- Create : `backend/core-platform/src/main/resources/db/migration/evidence/V2026_12_24_1700__dossier_de_preuve.sql`, `backend/core-platform/src/main/java/com/skyrocket/core/evidence/{package-info,EvidenceFiles,EvidenceRecord,EvidenceDocument,EvidenceFile,EvidenceStep,EvidenceIntegrity,EvidenceProperties}.java`, `evidence/internal/{EvidenceHashes,EvidenceSeal,EvidenceRepository}.java`
- Modify : `application.yml`, `application-dev.yml` (locations, `skyrocket.evidence.seal-key` dev), `support/IntegrationTest.java` (clé de test), `shared-kernel/.../ErrorCode.java` (`EVIDENCE_SEAL_UNAVAILABLE`)
- Test : `evidence/EvidenceFilesTest`, `ModularityTest`

**Interfaces:**
- Table `evidence.step` : `tenant_id`, `subject_type` (`^[A-Z][A-Z_]{1,29}$`), `subject_id uuid`, `sequence int > 0`, `occurred_at`, `step` (`^[A-Z][A-Z_]{1,49}$`), `subject_label`, `actor_subject`, `actor_name`, `ip`, `user_agent`, `documents jsonb` (tableau), `details jsonb` (objet), `previous_hash`, `hash`, `seal`, `seal_key_id` ; clé primaire `(tenant_id, subject_type, subject_id, sequence)` ; RLS par locataire ; le rôle applicatif a `select, insert` seulement.
- `@Service EvidenceFiles` : `EvidenceStep record(EvidenceRecord record)` (`Propagation.MANDATORY`) ; `EvidenceFile file(String subjectType, UUID subjectId)` (lecture, intégrité recalculée).
- `record EvidenceRecord(String subjectType, UUID subjectId, String subjectLabel, String step, Actor actor, String ip, String userAgent, List<EvidenceDocument> documents, Map<String, Object> details)` ; `record EvidenceDocument(String kind, String title, String sha256)`.
- `record EvidenceFile(String subjectType, UUID subjectId, List<EvidenceStep> steps, EvidenceIntegrity integrity, SealKey seal)` avec `record SealKey(String algorithm, String keyId, String publicKey)` ; `record EvidenceStep(int sequence, Instant occurredAt, String step, String actorName, String ip, String userAgent, List<EvidenceDocument> documents, Map<String, Object> details, String hash, String seal)` ; `record EvidenceIntegrity(boolean verified, Integer brokenAt, String reason)` avec `reason` ∈ `HASH_MISMATCH`, `SEAL_INVALID`, `UNKNOWN_KEY`, `SEQUENCE_GAP`.
- Clé vide : `record` et `file` lèvent 503 `EVIDENCE_SEAL_UNAVAILABLE`.

- [ ] **Step 1:** tests : `les_etapes_se_chainent_et_se_cachetent`, `le_cachet_se_verifie_avec_la_cle_publique` (`Signature.getInstance("Ed25519")` sur `hash`), `une_etape_modifiee_rompt_l_integrite` (mise à jour par le propriétaire de la table, `brokenAt` = la séquence modifiée, `HASH_MISMATCH`), `chaque_objet_a_son_dossier`, `un_autre_locataire_ne_voit_pas_le_dossier`, `le_role_applicatif_ne_peut_ni_modifier_ni_supprimer`, `hors_transaction_l_enregistrement_est_refuse` ; `EvidenceSealTest.sans_cle_le_cachet_est_indisponible` (unitaire).
- [ ] **Step 2:** échec attendu (classes absentes).
- [ ] **Step 3:** implémentation ; empreinte comme `AuditHashes` (tableau JSON, JSON canonique) ; étapes d'un même dossier ordonnées par `sequence` = max + 1 sous la clé primaire (une collision rend 409 `RESOURCE_ALREADY_EXISTS`).
- [ ] **Step 4:** `-Dtest='Evidence*Test,ModularityTest'` : succès.
- [ ] **Step 5:** commit `feat(evidence): dossier de preuve chaîné et cacheté`.

### Task 2: Module `messaging` : port d'envoi et boîte de développement

**Files:**
- Create : `messaging/{package-info,OutboundMessages,OutboundMessage,MessageChannel,MessagingProperties,MessagingConfiguration}.java`, `messaging/internal/{MemoryMessageBox,UnavailableMessages,DevMessagesController}.java`
- Modify : `application.yml` (`skyrocket.messaging.provider: none`), `application-dev.yml` (`memory`), `support/IntegrationTest.java` (`memory`), `common/security/SecurityConfig.java` (`GET /dev/messages` sans authentification), `ErrorCode.java` (`MESSAGING_UNAVAILABLE`)
- Test : `messaging/MessagingConfigurationTest` (`ApplicationContextRunner`), `messaging/DevMessagesTest`

**Interfaces:**
- `interface OutboundMessages { void send(OutboundMessage message); }` ; `record OutboundMessage(MessageChannel channel, String recipient, String text, String purpose, UUID subjectId)` ; `enum MessageChannel { SMS, WHATSAPP }`.
- `provider: memory` : `MemoryMessageBox` garde les 200 derniers messages (locataire, canal, destinataire, texte, `sentAt`) et sert `GET /dev/messages?recipient=+224…` → `[{channel, recipient, text, sentAt}]`, du plus récent au plus ancien (route hors `/api/`, hors contrat). `provider: none` : `UnavailableMessages` lève 503 `MESSAGING_UNAVAILABLE` ; aucune route `/dev/messages`.

- [ ] **Step 1:** tests : `sans_fournisseur_l_envoi_est_indisponible`, `la_boite_de_developpement_n_existe_qu_avec_memory` (MessagingConfigurationTest) ; `la_boite_rend_les_messages_d_un_destinataire_du_plus_recent_au_plus_ancien` (DevMessagesTest).
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** implémentation.
- [ ] **Step 4:** `-Dtest='Messaging*Test,DevMessagesTest,ContractConformanceTest,ModularityTest'` : succès.
- [ ] **Step 5:** commit `feat(messaging): port d'envoi SMS et WhatsApp, boîte de développement`.

### Task 3: Acceptation du devis : code, consentement, dossier

**Files:**
- Create : `db/migration/quote/V2026_12_24_1710__acceptation.sql`, `quote/{AcceptanceCodes,AcceptanceProperties,QuoteAcceptance,InvalidAcceptanceCodeException}.java`
- Modify : `quote/{Quote,QuoteStatus,QuoteRepository,QuoteService,package-info}.java`, `product/Offer.java` + `product/studio/StudioProductOffers.java` (empreinte de la version dans l'offre), `application.yml`, `application-dev.yml`, `IntegrationTest.java` (clé de code), `ErrorCode.java`
- Test : `quote/QuoteAcceptanceTest`, `QuoteRepositoryTest`, `QuoteServiceTest`

**Interfaces:**
- Migration : statut `ACCEPTED` ajouté à `quote_status_check` ; colonne `acceptance jsonb` (`{channel, recipient, codeSentAt, acceptedAt, acceptedBy}`), contrainte `status <> 'ACCEPTED' or acceptance is not null` ; table `quote.acceptance_code` (`id`, `tenant_id`, `quote_id`, `channel`, `recipient` E.164, `code_hash`, `sent_at`, `sent_by`, `expires_at`, `attempts`, `status` ∈ `PENDING`, `USED`, `LOCKED`, `REPLACED`), RLS, `select, insert, update`.
- `Offer.fingerprint : String` (empreinte de la version, `DefinitionFingerprint`).
- `QuoteService.requestAcceptance(Actor, UUID id, MessageChannel channel, ClientContext context, LongConsumer precondition) : Quote` — devis `ISSUED` non expiré, sinon 409 `INVALID_STATE_TRANSITION` ; canal sans téléphone ⇒ 409 `CONTACT_CHANNEL_UNAVAILABLE` ; moins de `resend-after` depuis le dernier code, ou déjà `max-codes-per-hour` codes ⇒ 429 `TOO_MANY_REQUESTS` (`retryAfterSeconds`) ; sinon : code précédent `REPLACED`, nouveau code `PENDING`, message envoyé, devis touché (version + 1), étapes `DOCUMENTS_PRESENTED` (la première demande seulement) et `CODE_SENT`, audit `quote.acceptance_requested` (canal, destinataire).
- `QuoteService.accept(Actor, UUID id, String code, ClientContext context, LongConsumer precondition) : Quote` (`noRollbackFor = InvalidAcceptanceCodeException`) — code au format `^[0-9]{6}$` sinon 400 `/code` `INVALID_VALUE` ; pas de code `PENDING`, code expiré ou verrouillé ⇒ 409 `ACCEPTANCE_CODE_EXPIRED` ; code faux ⇒ essai compté, 400 `VALIDATION_FAILED` `/code` `INVALID_CODE` « Code incorrect : encore n essai(s). » (le cinquième verrouille : « Code incorrect : demandez un nouveau code. »), audit `quote.acceptance_failed` ; bon code ⇒ code `USED`, devis `ACCEPTED` avec `acceptance`, étape `CONSENT_GIVEN`, audit `quote.accepted`.
- `record ClientContext(String ip, String userAgent)` ; `Quote.acceptance : Acceptance(channel, recipient, codeSentAt, acceptedAt, acceptedBy)` ; `QuoteService.pendingAcceptance(Quote) : Optional<PendingAcceptance(channel, recipient, sentAt, expiresAt, resendAfter, attemptsLeft)>` ; `QuoteService.acceptanceChannels(Quote) : List<MessageChannel>` ; `QuoteService.evidence(Actor, UUID id) : EvidenceFile`.
- Documents de `DOCUMENTS_PRESENTED` : `QUOTE` « Devis DEV-… R1 » (SHA-256 du JSON canonique de `{number, revision, productCode, versionNumber, plan, options, effectiveDate, validUntil, price}`), `DECLARATION` « Déclaration du risque » (SHA-256 du JSON canonique de la déclaration), `PRODUCT_TERMS` « Conditions générales AUTO-PART-GN 0.1 » (empreinte de la version).
- Actions : `ISSUED` ⇒ `requestAcceptance` si au moins un canal, plus `accept` si un code est `PENDING` ; `ACCEPTED` ⇒ aucune ; `ACCEPTED` expire à `validUntil` comme `ISSUED`.

- [ ] **Step 1:** tests (QuoteAcceptanceTest, boîte en mémoire) : `la_demande_envoie_un_code_au_telephone_du_client`, `le_bon_code_accepte_le_devis_et_complete_le_dossier`, `un_code_faux_compte_un_essai_et_le_cinquieme_verrouille`, `une_nouvelle_demande_remplace_l_ancien_code`, `un_code_ne_sert_qu_une_fois`, `un_code_expire_est_refuse`, `un_nouveau_code_attend_une_minute_et_trois_par_heure`, `whatsapp_exige_un_telephone_whatsapp`, `seul_un_devis_emis_et_valable_se_fait_accepter`, `le_code_n_apparait_ni_dans_l_audit_ni_dans_le_dossier`, `deux_acceptations_simultanees_n_en_font_qu_une` ; `l_acceptation_se_relit` (QuoteRepositoryTest) ; `un_devis_accepte_expire_a_sa_date_de_validite` (QuoteServiceTest).
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** implémentation (horloge injectable comme aujourd'hui pour l'expiration et les délais).
- [ ] **Step 4:** `-Dtest='Quote*Test,Evidence*Test,StudioProductOffers*Test,ModularityTest'` : succès.
- [ ] **Step 5:** commit `feat(quote): acceptation par code à usage unique et dossier de preuve`.

### Task 4: Contrat et API de l'acceptation ; client front

**Files:**
- Modify : `contracts/openapi/quote.yaml`, `contracts/openapi/platform.yaml` (problèmes), `quote/{QuoteController,QuoteViews}.java`, `docs/api/` (catalogue des problèmes s'il existe), `frontend/packages/api-client/src/{generated/quote.ts,types.ts,index.ts,client.ts,testing.ts,client.test.ts}`
- Test : `quote/QuoteAcceptanceApiTest`, `ContractConformanceTest`, `ProblemCatalogTest` s'il existe, api-client

**Interfaces:**
- `POST /api/v1/quotes/{id}/acceptance-request` (`requestQuoteAcceptance`, `If-Match`, corps `{channel}`) → 200 `Quote` ; `POST /api/v1/quotes/{id}/acceptance` (`acceptQuote`, `If-Match`, corps `{code}`) → 200 `Quote` ; `GET /api/v1/quotes/{id}/evidence` (`getQuoteEvidence`) → `EvidenceFile`. Le contrôleur fournit `ClientContext(request.getRemoteAddr(), User-Agent tronqué à 300)`.
- `Quote` : statut `ACCEPTED` ; `acceptance` (facultatif) ; `pendingAcceptance` (facultatif : `channel`, `recipient`, `sentAt`, `expiresAt`, `resendAfter`, `attemptsLeft`) ; `acceptanceChannels` (tableau, facultatif) ; liens `requestAcceptance`, `accept`, `evidence` (dès qu'un dossier existe).
- `EvidenceFile` : `{subjectType, subjectId, steps: [{sequence, occurredAt, step, actorName, ip, userAgent, documents: [{kind, title, sha256}], details, hash, seal}], integrity: {verified, brokenAt?, reason?}, seal: {algorithm, keyId, publicKey}}`.
- 429 : en-tête `Retry-After` et `retryAfterSeconds` dans le problème.
- Client : `requestQuoteAcceptance(id, etag, {channel})`, `acceptQuote(id, etag, {code})`, `getQuoteEvidence(id)` ; types `QuoteAcceptance`, `QuotePendingAcceptance`, `AcceptanceChannel`, `EvidenceFile`, `EvidenceStep`, `EvidenceDocument`, `EvidenceIntegrity`.

- [ ] **Step 1:** tests : `un_devis_s_accepte_par_le_code_recu` (demande, lecture du code dans la boîte, acceptation, dossier en trois étapes vérifié, lien `evidence`), `un_code_faux_rend_400_sous_code`, `trop_de_demandes_rend_429_avec_retry_after`, `le_dossier_d_un_autre_locataire_est_introuvable` (QuoteAcceptanceApiTest) ; api-client `demande_et_valide_l_acceptation`, `lit_le_dossier_de_preuve`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** implémentation.
- [ ] **Step 4:** tests ciblés, Spectral, `check-generated`, api-client : succès.
- [ ] **Step 5:** commit `feat(quote): contrat et API de l'acceptation ; client front`.

### Task 5: Souscription : recueil de l'acceptation et dossier de preuve

**Files:**
- Create : `frontend/apps/mfe-subscription/src/quotes/{AcceptancePanel,EvidencePanel}.tsx`, `src/quotes/quote-acceptance.test.tsx`
- Modify : `src/quotes/{QuotePage,fixtures}.tsx|ts`, `src/i18n.ts`, libellés d'état (`ACCEPTED` : « Accepté » / « Accepted ») dans la liste et les filtres, `src/subscription.css`
- Test : `quote-acceptance.test.tsx`, tests existants de la liste

**Interfaces:**
- `AcceptancePanel` (section « Acceptation du client ») : devis `ISSUED` avec `requestAcceptance` — choix du canal (boutons radio parmi `acceptanceChannels`, libellés « SMS » et « WhatsApp »), bouton « Envoyer le code » ; sans canal : « Ajoutez un téléphone au client pour recueillir son acceptation. » ; code en attente — « Code envoyé par SMS au +224 … à 10:42, valable jusqu'à 10:52. », champ « Code reçu par le client » (`inputMode="numeric"`, `autoComplete="one-time-code"`, 6 chiffres), bouton « Valider l'acceptation », bouton « Renvoyer un code » inactif jusqu'à `resendAfter` ; erreur `/code` sous le champ ; 409 `ACCEPTANCE_CODE_EXPIRED` et 429 affichés en alerte avec leur message. Devis `ACCEPTED` : « Accepté le … par code envoyé par SMS au +224 …, saisi par agent. »
- `EvidencePanel` (section « Dossier de preuve », chargée par le lien `evidence`) : état d'intégrité (« Intégrité vérifiée » ou « Intégrité rompue à l'étape n »), une entrée par étape (heure, libellé : « Documents présentés », « Code envoyé », « Consentement donné » ; auteur ; documents avec les 12 premiers caractères de leur empreinte ; adresse IP et appareil), clé du cachet (`keyId`, Ed25519).

- [ ] **Step 1:** tests : `envoie_le_code_par_le_canal_choisi`, `valide_l_acceptation_avec_le_code`, `un_code_faux_s_affiche_sous_le_champ`, `sans_telephone_explique_quoi_faire`, `un_devis_accepte_montre_son_dossier_de_preuve` (quote-acceptance.test.tsx) ; `le_filtre_propose_l_etat_accepte` (liste).
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** implémentation.
- [ ] **Step 4:** `pnpm --filter @skyrocket/mfe-subscription test`, `pnpm verify`, budget : succès.
- [ ] **Step 5:** commit `feat(souscription): acceptation par code et dossier de preuve`.

### Task 6: Parcours, ADR-0034, documentation

**Files:**
- Create : `docs/adr/0034-acceptation-code-unique-dossier-de-preuve.md`
- Modify : `frontend/scripts/e2e-subscription.mjs`, `docs/adr/README.md`, `docs/PLAN-DIRECTEUR.md` (0.18), `docs/ETAT-AVANCEMENT.md`, `backend/README.md` ou `infra` (configuration : clés, fournisseur), `frontend/README.md` si besoin
- Test : parcours de bout en bout (`t8-2d.sh` adapté), DevSeedTest si une donnée change

**Interfaces:**
- Parcours de la souscription, après l'émission du premier devis : `agent demande l'acceptation par SMS ; un code faux est refusé sous le champ ; le bon code accepte le devis et le dossier de preuve compte trois étapes vérifiées` — le code est lu sur `http://localhost:8080/dev/messages?recipient=<téléphone du client du parcours>`.
- ADR-0034 : code à usage unique (HMAC, délais, essais, débit), dossier de preuve chaîné et cacheté Ed25519, port d'envoi et boîte de développement ; reportés : PDF/A et cachet X.509 PAdES, stockage à verrouillage d'objets (Alfresco), envoi réel SMS et WhatsApp, géolocalisation, acceptation depuis l'espace client ou par lien, refus explicite du client, signature qualifiée (P1) ; options écartées.

- [ ] **Step 1:** parcours écrit ; exécution sur la pile locale remise à zéro (quatre parcours).
- [ ] **Step 2:** ADR, index, plan directeur 0.18, état d'avancement (phase 2 : 5 livrables sur 14), configuration documentée ; site de la documentation.
- [ ] **Step 3:** commit `test(e2e): acceptation par code et dossier de preuve ; docs: ADR-0034`.

## Closing checks

- `cd backend && ./mvnw -B -q verify` : succès.
- `cd tools/spectral && npm run -s lint && npm test` : aucun constat.
- `cd frontend/packages/api-client && pnpm -s check-generated` : « Types d'API à jour. »
- `cd frontend && pnpm verify` puis `CHROMIUM_EXECUTABLE=/opt/pw-browsers/chromium pnpm budget` : succès.
- `cd tools/docs-site && npm run -s build` : succès.
