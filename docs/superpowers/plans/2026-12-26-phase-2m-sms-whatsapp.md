# Phase 2M — SMS et WhatsApp : file d'envoi, fournisseurs, notifications au client — Plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Envoyer au client, par WhatsApp ou SMS selon sa préférence, les codes d'acceptation et les notifications du §5.11 (devis émis, pièce refusée, paiement confirmé, contrat émis), par de vrais fournisseurs (API SMS d'Orange, API WhatsApp Business Cloud) derrière des ports, avec une file d'envoi persistante, des reprises, la bascule WhatsApp → SMS, les accusés de remise et de lecture, et l'historique des messages sur la fiche du client.

**Architecture:** Le module `messaging` (2E) garde son port `OutboundMessages` mais n'envoie plus directement : `send` enregistre le message dans `messaging.message` (RLS) et la file `messaging.message_queue` dans la transaction de l'appelant ; après validation, un répartiteur l'envoie aussitôt par le fournisseur du canal, et un worker planifié reprend les échecs (bail, `SKIP LOCKED`, reprises exponentielles, disjoncteur par fournisseur, bascule SMS d'un WhatsApp en échec). Les messages sont rendus depuis des modèles versionnés bilingues (`messaging/templates.json`). Un nouveau module `notification` écoute les événements publiés par `quote`, `docai`, `billing` et `policy` et enfile les notifications avant la validation de leur transaction, selon le canal préféré du client (`party.preferred_channel`). Les accusés arrivent par des webhooks signés (WhatsApp : `X-Hub-Signature-256` ; Orange : jeton secret dans l'adresse) et passent par une table de correspondance sans RLS.

**Tech Stack:** Java 25, Spring Boot 4.2 (RestClient, `@TransactionalEventListener`), JdbcClient, PostgreSQL 18 (RLS), Jackson 3, React 19 + TanStack Query, msw, Playwright.

**Spec:** `docs/PLAN-DIRECTEUR.md` §5.11 (notifications au client), §8.2 (module `notification`), §8.7 (SMS : agrégateur ou API d'opérateur, bascule ; WhatsApp : API WhatsApp Business, modèles, mode dégradé SMS ; adaptateurs avec simulateur, disjoncteur, journalisation), §5.5 (code à usage unique par SMS ou WhatsApp), décision n°13 ; ADR-0034 (acceptation par code).

## Global Constraints

- Maven uniquement ; `source /tmp/claude-0/s/846379751994/scratchpad/env.sh` avant `./mvnw`.
- Un message n'est envoyé qu'après la validation de la transaction qui l'a créé ; un échec d'envoi ou de notification ne fait jamais échouer l'opération métier (sauf `MESSAGING_UNAVAILABLE` du code d'acceptation, comme au 2E).
- WhatsApp hors fenêtre de conversation : seuls des modèles approuvés (nom, langue, paramètres) ; le texte rendu par nos modèles sert au SMS et à l'historique.
- Codes d'acceptation : modèle `sensitive` ; texte et paramètres expurgés dès l'état final (remis, échoué ou basculé).
- Secrets (identifiants Orange, jeton WhatsApp, secret d'application, jeton des accusés Orange) par variables d'environnement uniquement ; aucun dans le dépôt ni dans les journaux.
- Webhooks hors de `/api/v1` (`/webhooks/messaging/...`) : signature ou jeton vérifiés à temps constant, 401 sinon ; réponse identique pour un identifiant inconnu.
- Téléphones en E.164 ; destinataire = premier contact téléphonique du client.
- Messages et écrans en français et en anglais ; operationId = nom de la méthode Java ; tests front msw ; pas de `prettier --write`.

## Review Focus

1. Opération métier annulée après l'enfilement d'une notification : rien n'est envoyé — test dans la tâche 1.
2. Fournisseur WhatsApp en panne : après les reprises (ou disjoncteur ouvert), le message part par SMS et l'historique montre la bascule — test dans la tâche 1.
3. Webhook WhatsApp à la signature fausse ou au corps modifié : 401, aucun statut changé — test dans la tâche 3.
4. Client sans téléphone : la notification est ignorée sans erreur et l'opération réussit — test dans la tâche 4.
5. Code d'acceptation : jamais lisible en base après l'envoi — test dans la tâche 2.

---

### Task 1: File d'envoi persistante et répartiteur

**Files:**
- Create: migration `messaging/V2026_12_26_1100__messages.sql` (`messaging.message` : id, tenant_id, channel, recipient, template, template_version, language, params jsonb, text, purpose, subject_id, party_id, status `QUEUED|SENT|DELIVERED|READ|FAILED|FALLBACK`, provider, provider_ref, attempts, last_error, fallback_of, created_at, sent_at, delivered_at, read_at, failed_at ; RLS ; `messaging.message_queue` (message_id, tenant_id, next_attempt_at, attempts, leased_until) sans RLS ; `messaging.provider_reference` (provider, provider_ref, tenant_id, message_id) sans RLS), `messaging/MessageProvider.java` (port : `String name()`, `MessageChannel channel()`, `ProviderReceipt send(Delivery delivery)` ; `Delivery(UUID messageId, String recipient, String text, WhatsAppTemplate template)`), `messaging/MessageStatus.java`, `messaging/internal/MessageRepository.java`, `messaging/internal/MessageDispatcher.java` (envoi après validation, worker planifié `skyrocket.messaging.dispatch-interval` défaut PT5S, 5 essais à 30 s × 2ⁿ, disjoncteur 5 échecs consécutifs → ouvert 60 s, bascule SMS d'un WhatsApp en échec final ou disjoncteur ouvert), `messaging/internal/MemoryProvider.java` (la boîte en mémoire devient deux fournisseurs `memory`, SMS et WhatsApp ; panne simulable pour les tests)
- Modify: `OutboundMessages` (inchangé côté appelant), `MessagingConfiguration` (`skyrocket.messaging.sms.provider` et `skyrocket.messaging.whatsapp.provider` : `memory`, `orange`, `cloud` ; l'ancien `skyrocket.messaging.provider=memory` vaut pour les deux), `application.yml` / `application-dev.yml`, `FlywayLocations`
- Test: `MessageDispatcherTest`

**Interfaces:**
- Produces: `OutboundMessages.send(OutboundMessage)` enregistre et enfile (503 `MESSAGING_UNAVAILABLE` sans fournisseur pour le canal ni repli) ; `MessageHistory.forParty(UUID partyId, int limit)` → `List<SentMessage>` (public, pour l'API de la tâche 5) ; `MessageStatusUpdates.apply(String provider, String providerRef, MessageStatus status, Instant at, String error)` (public, pour les webhooks).

- [ ] Tests RED : `un_message_part_apres_la_validation` ; `rien_ne_part_si_la_transaction_est_annulee` ; `un_echec_est_repris_plus_tard` ; `un_whatsapp_en_echec_final_bascule_en_sms` (statut `FALLBACK` + message SMS `fallback_of`) ; `le_disjoncteur_ouvert_bascule_sans_attendre` ; `sans_fournisseur_le_canal_est_indisponible` (503).
- [ ] Implémenter ; vert (`MessageDispatcherTest`, `QuoteAcceptanceTest`, `FlywayLocationsTest`) ; commit `feat(messaging): file d'envoi persistante, reprises et bascule SMS`.

### Task 2: Modèles bilingues versionnés

**Files:**
- Create: `messaging/templates.json` (ressource : `code`, `version`, `sensitive`, `fr`/`en` texte à `{{param}}`, `whatsapp` : nom du modèle approuvé, paramètres du corps dans l'ordre, bouton `copy_code` éventuel), `messaging/MessageTemplates.java`, `messaging/TemplatedMessage.java` (`record TemplatedMessage(String template, String language, Map<String,String> params, MessageChannel channel, String recipient, String purpose, UUID subjectId, UUID partyId)`)
- Modify: `OutboundMessages` (`send(TemplatedMessage)`), `MessageDispatcher` (rendu, expurgation des modèles `sensitive` à l'état final), `quote/QuoteAcceptance.java` (modèle `QUOTE_ACCEPTANCE_CODE`)
- Test: `MessageTemplatesTest`, `MessageDispatcherTest`, `QuoteAcceptanceTest`

**Interfaces:**
- Produces: modèles `QUOTE_ACCEPTANCE_CODE`, `QUOTE_ISSUED`, `DOCUMENT_REJECTED`, `PAYMENT_CONFIRMED`, `POLICY_ISSUED` (version 1) ; `MessageTemplates.render(code, language, params)` → texte (langue inconnue → `fr`) ; paramètre manquant → `IllegalArgumentException`.

- [ ] Tests RED : `rend_le_modele_dans_la_langue_du_client` ; `une_langue_inconnue_retombe_sur_le_francais` ; `un_parametre_manquant_est_refuse` ; `le_code_d_acceptation_est_expurge_apres_l_envoi` (colonne `text` = `••••••`, `params` vide).
- [ ] Implémenter ; vert ; commit `feat(messaging): modèles bilingues versionnés`.

### Task 3: Fournisseurs Orange SMS et WhatsApp Cloud, accusés

**Files:**
- Create: `messaging/internal/OrangeSmsProvider.java` (jeton OAuth2 `client_credentials` sur `{base}/oauth/v3/token`, gardé jusqu'à 60 s avant expiration ; envoi `POST {base}/smsmessaging/v1/outbound/tel%3A%2B{sender}/requests`, corps `outboundSMSMessageRequest` avec `senderName` ; référence = fin de `resourceURL`), `messaging/internal/WhatsAppCloudProvider.java` (`POST {base}/{version}/{phoneNumberId}/messages`, `Authorization: Bearer`, modèle `{name, language.code, components}` ; référence = `messages[0].id`), `messaging/internal/MessagingWebhookController.java` (`GET /webhooks/messaging/whatsapp` : `hub.mode=subscribe` et `hub.verify_token` → `hub.challenge`, 403 sinon ; `POST /webhooks/messaging/whatsapp` : `X-Hub-Signature-256` = `sha256=` HMAC-SHA256 du corps brut sous le secret d'application, statuts `sent|delivered|read|failed` ; `POST /webhooks/messaging/orange-sms/{token}` : `deliveryInfoNotification`, `DeliveredToTerminal` → remis, `DeliveryImpossible` → échoué), `messaging/MessagingProperties.java` (`skyrocket.messaging.orange.*`, `skyrocket.messaging.whatsapp.*`)
- Modify: `SecurityConfiguration` (webhooks publics), `MessagingConfiguration`
- Test: `OrangeSmsProviderTest`, `WhatsAppCloudProviderTest` (serveur HTTP local), `MessagingWebhookTest`

**Interfaces:**
- Produces: fournisseurs `orange` (SMS) et `cloud` (WhatsApp) ; un statut ne recule jamais (lu > remis > envoyé ; échoué seulement depuis envoyé).

- [ ] Tests RED : `obtient_un_jeton_puis_envoie_le_sms` ; `reutilise_le_jeton_jusqu_a_son_expiration` ; `une_erreur_5xx_est_un_echec_reprenable` ; `envoie_le_modele_whatsapp_avec_ses_parametres` ; `la_verification_du_webhook_renvoie_le_defi` ; `un_accuse_signe_marque_le_message_remis_puis_lu` ; `une_signature_fausse_est_refusee` (401, statut inchangé) ; `l_accuse_orange_exige_le_jeton` ; `un_statut_ne_recule_pas`.
- [ ] Implémenter ; vert ; commit `feat(messaging): fournisseurs Orange SMS et WhatsApp Cloud, accusés signés`.

### Task 4: Notifications au client

**Files:**
- Create: `notification/package-info.java` (module « Notifications au client »), `notification/internal/ClientNotifications.java` (`@TransactionalEventListener(phase = BEFORE_COMMIT)` sur chaque événement ; destinataire = premier téléphone du client, canal = `preferredChannel` du client, langue = `preferredLanguage` ; aucune exception ne remonte), événements publics : `quote/QuoteIssued.java` (`quoteId, partyId, reference, premium, currency, validUntil, issuedBy`), `docai/DocumentRejected.java` (`quoteId, pieceId, partyId, type, label (LocalizedMessage), instruction (LocalizedMessage)`), `billing/PaymentConfirmed.java` (`quoteId, partyId, amount, currency, method, reference`), `policy/PolicyIssued.java` (`policyId, partyId, number, verificationUrl`)
- Modify: `QuoteService.issue`, `PieceProcessor` / `DocumentPieces` (refus automatique, refus humain, refus à l'audit), `PaymentService` (confirmation, quel que soit le moyen), `PolicyService.bind` (publication), migration `party/V2026_12_26_1110__preferred_channel.sql` (`preferred_channel text not null default 'WHATSAPP'`, `WHATSAPP|SMS`), `Party`, `PartyRepository`, `PartyRequests`
- Test: `ClientNotificationsTest`

**Interfaces:**
- Produces: `Party.preferredChannel()` (`MessageChannel`) ; un message `QUOTE_ISSUED`, `DOCUMENT_REJECTED`, `PAYMENT_CONFIRMED` ou `POLICY_ISSUED` par événement, objet = devis ou contrat, `partyId` renseigné.

- [ ] Tests RED : `l_emission_du_devis_notifie_le_client_sur_whatsapp` ; `un_client_qui_prefere_le_sms_le_recoit_par_sms` ; `le_message_est_dans_la_langue_du_client` ; `une_piece_refusee_notifie_le_motif` ; `le_paiement_confirme_est_notifie` ; `le_contrat_emis_porte_le_lien_de_verification` ; `un_client_sans_telephone_n_est_pas_notifie` (opération réussie, aucun message).
- [ ] Implémenter ; vert (`ClientNotificationsTest` et les tests des modules touchés) ; commit `feat(notification): notifications au client par WhatsApp ou SMS`.

### Task 5: Contrats d'API et client front

**Files:**
- Modify: `api/openapi/party.yaml` (`preferredChannel` dans création, modification et vue ; `GET /api/v1/parties/{id}/messages` `listPartyMessages`, liste paginée par curseur : `id, channel, template, purpose, subjectId, status, recipient (masqué sauf les 4 derniers chiffres), text (null si expurgé), createdAt, sentAt, deliveredAt, readAt, failedAt, error, fallbackOf`), `party/PartyController.java`, `party/PartyViews.java`, `frontend/packages/api-client` (types, `listPartyMessages`, `preferredChannel`)
- Test: `PartyApiTest` (ou `PartyMessagesApiTest`), `ContractConformanceTest`, `client.test.ts`

- [ ] Tests RED : `la_fiche_porte_le_canal_prefere` ; `l_historique_des_messages_du_client` (ordre décroissant, numéro masqué) ; `un_courtier_ne_lit_que_les_messages_de_ses_clients` (règle de lecture de la fiche) ; côté client : `listPartyMessages` et `preferredChannel` envoyés.
- [ ] Implémenter ; Spectral ; `pnpm -s generate && pnpm -s check-generated` ; commit `feat(party): canal préféré et historique des messages`.

### Task 6: Souscription : canal préféré et messages envoyés

**Files:**
- Modify: `mfe-subscription` (formulaire du client : « Canal préféré » WhatsApp ou SMS ; fiche : section « Messages envoyés » avec canal, objet, état — En file, Envoyé, Remis, Lu, Échec, Basculé en SMS — dates et erreur), i18n fr/en
- Test: tests vitest de la fiche et du formulaire

- [ ] Tests RED : `la_fiche_liste_les_messages_envoyes` ; `un_message_bascule_le_dit` ; `le_canal_prefere_se_choisit_a_la_creation`.
- [ ] Implémenter ; `pnpm verify` ; budget ; commit `feat(subscription): canal préféré et messages envoyés`.

### Task 7: Parcours, ADR-0041, documentation

**Files:**
- Modify: `frontend/scripts/e2e-subscription.mjs` (la fiche du client montre « Code d'acceptation » et « Devis émis » par WhatsApp, puis « Contrat émis » ; le client passé au SMS reçoit la suite par SMS), `docs/adr/0041-sms-whatsapp.md`, `docs/adr/README.md`, `docs/PLAN-DIRECTEUR.md` (0.26), `docs/ETAT-AVANCEMENT.md`, `infra` (variables d'environnement documentées)
- [ ] Parcours complet vert ; `npm run -s build` du site ; commit `test(e2e): messages au client ; docs: ADR-0041`.

## Closing checks

- `cd backend && ./mvnw -B -q verify` → exit 0.
- `cd tools/spectral && npm run -s lint && npm test` → aucune alerte.
- `cd frontend/packages/api-client && pnpm -s check-generated` → « Types d'API à jour. »
- `cd frontend && pnpm verify` ; `CHROMIUM_EXECUTABLE=/opt/pw-browsers/chromium pnpm budget` → tout ✔.
- `cd tools/docs-site && npm run -s build` → site généré.

Reportés : e-mail et notifications push ; second fournisseur SMS ; notification « paiement demandé » et relances d'échéance ; validation des modèles par la Direction Juridique (procédure) ; agent conversationnel WhatsApp (P1) ; préférences par type de notification et désinscription.
