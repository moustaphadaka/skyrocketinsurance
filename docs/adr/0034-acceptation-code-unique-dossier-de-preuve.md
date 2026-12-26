# ADR-0034 — Acceptation du devis par code à usage unique et dossier de preuve chaîné et cacheté

- **Statut** : acceptée
- **Date** : 2026-12-24
- **Décideurs** : Direction Technique, Direction Juridique, conformité, souscription, architecte
- **Plan directeur** : §5.1 (étape 8 « Recueillir l'acceptation »), §5.5 (documents, niveau de signature P0,
  dossier de preuve), R4 (preuve de la vente numérique), ADR-0031 (devis), ADR-0033 (déclaration archivée)

## Contexte

Un devis émis (ADR-0031) porte un prix figé et une déclaration archivée (ADR-0033). Pour devenir un contrat, le
client doit l'accepter. Au P0, la signature électronique est **simple** : un code à usage unique envoyé par SMS ou
WhatsApp, que le client dicte à l'agent ou au courtier. Ce code ne vaut que s'il est accompagné d'un **dossier de
preuve** : quels documents ont été présentés (avec leur empreinte), à qui le code est parti, quand, par quel canal,
depuis quel poste, et l'instant du consentement. Le dossier doit résister à une modification après coup, y compris
par quelqu'un qui aurait accès à la base : c'est lui qu'on produira en cas de contestation de la vente.

Le code lui-même est un secret à courte durée de vie : il ne doit apparaître ni dans la base en clair, ni dans
l'audit, ni dans le dossier, et il faut empêcher qu'on le devine (essais limités) ou qu'on inonde le client de
messages (débit limité). Les fournisseurs SMS et WhatsApp ne sont pas encore choisis.

## Décision

- **Code à usage unique.** Six chiffres tirés par un générateur cryptographique. Seule une empreinte HMAC-SHA256
  est gardée (clé `skyrocket.acceptance.code-key`, 32 octets au moins, en base64) ; la comparaison se fait en temps
  constant. Sans clé, la demande et la saisie répondent 503 `ACCEPTANCE_UNAVAILABLE`.
- **Délais, essais, débit.** Un code vaut 10 minutes (`code-validity`) ; 5 essais faux le verrouillent
  (`max-attempts`), chaque essai faux étant compté même si la requête répond 400 (`/code`, « Code incorrect :
  encore n essais. ») ; un nouveau code s'obtient après 60 secondes (`resend-after`), 3 au plus par heure et par
  devis (`max-codes-per-hour`). Au-delà : 429 `TOO_MANY_REQUESTS`, en-tête `Retry-After` et `retryAfterSeconds`
  dans le problème. Un code périmé : 409 `ACCEPTANCE_CODE_EXPIRED`. Un nouveau code remplace l'ancien (un seul
  code en attente par devis, garanti par un index unique partiel).
- **Canaux.** Le code part au téléphone principal du client (SMS) ou au premier numéro joignable par WhatsApp. Sans
  téléphone : 409 `CONTACT_CHANNEL_UNAVAILABLE`, et l'écran explique quoi faire.
- **Acceptation.** Le bon code fait passer le devis émis et encore valable à l'état `ACCEPTED`, avec la trace
  `acceptance` (canal, destinataire, envoi du code, acceptation, auteur de la saisie). Deux saisies simultanées du
  bon code n'acceptent qu'une fois (mise à jour conditionnelle du code en attente). Un devis accepté expire à sa
  date de validité s'il n'est pas transformé en contrat ; il ne se révise plus.
- **Dossier de preuve.** Module `evidence` (schéma `evidence`, une ligne par étape, insertion et lecture seules pour
  l'application) : `DOCUMENTS_PRESENTED` (devis, déclaration et conditions du produit, chacun avec l'empreinte
  SHA-256 de son contenu canonique), `CODE_SENT` (canal, destinataire, échéance) et `CONSENT_GIVEN`. Chaque étape
  porte l'instant, l'auteur, l'adresse IP et l'appareil (User-Agent tronqué à 300 caractères). Son empreinte
  SHA-256 couvre l'empreinte de l'étape précédente et tous ses champs : les étapes forment une chaîne. Chaque
  empreinte est cachetée par une clé Ed25519 de l'assureur (`skyrocket.evidence.seal-key`, PKCS#8 en base64 ;
  sans clé : 503 `EVIDENCE_SEAL_UNAVAILABLE`). La lecture recalcule la chaîne et les cachets et dit où elle
  rompt (`SEQUENCE_GAP`, `HASH_MISMATCH`, `UNKNOWN_KEY`, `SEAL_INVALID`).
- **Port d'envoi.** Module `messaging` : port `OutboundMessages` (canal, destinataire, texte, objet). Fournisseur
  `none` (503 jusqu'au choix des fournisseurs) ou `memory`, une boîte de développement lisible sur
  `GET /dev/messages?recipient=…`, jamais en production. Le texte du message rappelle ce que le code engage
  (référence du devis, prime TTC) et de ne le donner que pour accepter ce devis.
- **API et écrans.** `POST /api/v1/quotes/{id}/acceptance-request` (`requestQuoteAcceptance`, risque `high`),
  `POST /api/v1/quotes/{id}/acceptance` (`acceptQuote`, risque `critical`) et
  `GET /api/v1/quotes/{id}/evidence` (`getQuoteEvidence`) ; le devis expose `acceptanceChannels`,
  `pendingAcceptance` et `acceptance`. La souscription montre le panneau « Acceptation du client » et le
  « Dossier de preuve ».

## Conséquences

- La vente au guichet ou sur le terrain se conclut sans papier : le client accepte depuis son téléphone, le
  dossier garde de quoi le prouver.
- Une modification d'une étape en base (même par un administrateur) se voit à la lecture : l'empreinte ou le
  cachet ne correspond plus.
- Le code n'est lisible nulle part côté serveur ; l'audit garde la demande (canal, destinataire), les essais faux
  (essais restants, verrouillage) et l'acceptation.
- Deux clés s'ajoutent à l'exploitation (`SKYROCKET_ACCEPTANCE_CODE_KEY`, `SKYROCKET_EVIDENCE_SEAL_KEY`), à
  conserver dans le coffre des secrets ; la rotation du cachet exigera de garder les clés publiques passées.
- Reportés :
  - documents PDF/A et cachet X.509 au format PAdES (avec les documents d'émission) ;
  - stockage à verrouillage d'objets du dossier (Alfresco) ;
  - envoi réel par SMS et WhatsApp (choix des fournisseurs, accusés de réception) ;
  - géolocalisation consentie ;
  - acceptation depuis l'espace client ou par lien sécurisé ;
  - refus explicite par le client ;
  - signature qualifiée par un prestataire de confiance (P1, décision n°11).

## Options écartées

| Option | Raison |
|---|---|
| Code gardé en clair ou chiffré | Lisible par qui accède à la base ou à la clé de chiffrement ; une empreinte HMAC suffit à vérifier. |
| Empreinte SHA-256 simple du code | Un million de codes possibles : l'empreinte se retrouve par force brute ; le HMAC exige la clé. |
| Dossier dans le journal d'audit existant | L'audit trace les actions de tous les modules ; le dossier de preuve est un document par vente, cacheté, que l'on produira tel quel. |
| Cachet HMAC plutôt qu'Ed25519 | Un tiers (juge, assureur porteur) doit pouvoir vérifier sans détenir le secret ; la clé publique suffit avec Ed25519. |
| Signature X.509 PAdES dès maintenant | Elle porte sur des PDF que la plateforme ne produit pas encore ; le cachet des étapes s'y ajoutera. |
| Lien de consentement envoyé au client | Demande un espace client et des pages publiques, prévus plus tard ; le code dicté marche avec tout téléphone. |
