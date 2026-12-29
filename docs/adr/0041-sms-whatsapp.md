# ADR-0041 — SMS et WhatsApp : file d'envoi, fournisseurs et notifications au client

- **Statut** : acceptée
- **Date** : 2026-12-26
- **Décideurs** : Direction Technique, canaux et intégrations, souscription, conformité, architecte
- **Plan directeur** : §5.5 (code à usage unique par SMS ou WhatsApp), §5.11 (notifications au client), §8.2 (module
  `notification`), §8.7 (SMS par agrégateur ou API d'opérateur, WhatsApp Business, modèles, mode dégradé SMS ;
  adaptateurs avec simulateur, disjoncteur et journalisation), décision n°13 ; ADR-0034 (acceptation par code)

## Contexte

Depuis l'incrément 2E, le code d'acceptation du devis part par un port `OutboundMessages` dont la seule
implémentation est une boîte en mémoire de développement : aucun SMS ni WhatsApp réel, aucun suivi de remise, et
le client n'est prévenu d'aucune étape de sa souscription. Le plan directeur demande de vrais fournisseurs derrière
des ports (API SMS d'opérateur, WhatsApp Business), des reprises, un mode dégradé par SMS quand WhatsApp échoue, et
des notifications de service (§5.11) dans la langue du client. En Guinée, WhatsApp est très répandu mais pas
universel, et beaucoup de clients n'ont qu'un téléphone simple : le SMS doit toujours rester possible.

## Décision

- **File d'envoi persistante.** `OutboundMessages.send` n'envoie plus directement : il écrit le message dans
  `messaging.message` (RLS par locataire) et dans la file `messaging.message_queue` (sans RLS), dans la transaction
  de l'appelant. Rien ne part si cette transaction est annulée. Après la validation, un premier envoi a lieu aussitôt
  (`afterCommit`, transaction propre) ; un répartiteur planifié (`skyrocket.messaging.dispatcher.interval`, 5 s) ne
  fait que reprendre : bail par mise à jour conditionnelle (un seul envoi par message, même entre instances),
  5 essais à 30 s × 2ⁿ, disjoncteur par fournisseur (5 échecs consécutifs, ouvert 60 s).
- **Échecs et bascule.** Un échec est reprenable (5xx, 401, 408, 429, réseau) ou définitif (autres 4xx, message sans
  modèle WhatsApp). Un WhatsApp en échec définitif, à bout d'essais, derrière un disjoncteur ouvert, ou signalé
  « failed » par Meta (131026 : numéro sans WhatsApp) passe à l'état `FALLBACK` et un SMS part au même numéro, avec
  `fallbackOf`. Un code d'acceptation n'est pas basculé après un accusé d'échec : il passe en échec, et l'agent en
  redemande un par SMS. Les états sont `QUEUED`, `SENT`, `DELIVERED`, `READ`, `FAILED` et `FALLBACK`.
- **Modèles versionnés bilingues.** Les textes viennent de `messaging/templates.json` (nom, version, texte français et
  anglais, nom et paramètres du modèle WhatsApp approuvé). Toute autre langue retombe sur le français, et la langue
  servie est enregistrée sur le message. Hors de la fenêtre de conversation, WhatsApp n'accepte que des modèles
  approuvés : le texte rendu sert au SMS et à l'historique. Le modèle du code d'acceptation est `sensitive` : son
  texte et ses paramètres sont expurgés dès l'état final.
- **Fournisseurs réels.** L'API SMS d'Orange (`skyrocket.messaging.sms.provider: orange`, OAuth 2 client credentials)
  et l'API WhatsApp Business Cloud (`skyrocket.messaging.whatsapp.provider: cloud`) sont deux adaptateurs du port
  `MessageProvider`, codés sur leurs API publiques avec des délais d'appel bornés. Le fournisseur `memory` reste celui
  du développement, sur les deux canaux. Un fournisseur réel sans ses réglages obligatoires empêche le démarrage, avec
  le nom de la propriété manquante. Les secrets viennent seulement de variables d'environnement
  (`SKYROCKET_ORANGE_*`, `SKYROCKET_WHATSAPP_*`).
- **Accusés signés.** Les accusés arrivent hors de `/api/v1`. Pour WhatsApp, `POST /webhooks/messaging/whatsapp`
  vérifie `X-Hub-Signature-256` (HMAC du secret d'application, à temps constant), et `GET` vérifie l'adresse par son
  jeton. Pour Orange, `POST /webhooks/messaging/orange-sms/{jeton}` porte un jeton secret dans l'adresse. Une
  signature fausse donne 401 et un jeton faux 404 ; sans secret configuré, ces adresses répondent 404. Une référence
  inconnue reçoit la même réponse qu'une connue. Une table `messaging.provider_reference` sans RLS retrouve le
  locataire et le message. Les états ne font qu'avancer : un « remis » tardif ne recule pas un « lu ».
- **Notifications au client.** Le nouveau module `notification` écoute les événements publiés par `quote`
  (`QuoteIssued`), `docai` (`DocumentRejected`), `billing` (`PaymentConfirmed`) et `policy` (`PolicyIssued`).
  Il enfile, avant la validation de leur transaction et sous un point de sauvegarde, les messages `QUOTE_ISSUED`,
  `DOCUMENT_REJECTED`, `PAYMENT_CONFIRMED` et `POLICY_ISSUED` (ce dernier porte le lien de vérification de
  l'attestation). Un échec est journalisé et ne fait jamais échouer l'opération métier. Le routage suit
  `party.preferred_channel` (`WHATSAPP` par défaut, ou `SMS`) : WhatsApp seulement si le client le préfère et a un
  numéro WhatsApp, sinon SMS au téléphone principal. Si le canal n'a pas de fournisseur, l'autre canal est essayé. Un
  client sans téléphone n'est pas notifié. Le motif interne d'un refus humain ou d'audit n'est jamais envoyé au
  client : il reçoit une consigne générique, alors qu'un refus automatique transmet la consigne du contrôle.
- **Fiche du client.** La fiche porte le canal préféré (création, modification, lecture). `GET
  /api/v1/parties/{id}/messages` (`listPartyMessages`, risque `read`, paginé par curseur, du plus récent au plus ancien)
  liste les messages envoyés : canal, modèle, objet, état et dates, erreur, relais. Le numéro est masqué sauf ses
  quatre derniers chiffres et le texte expurgé n'est pas rendu. Les droits sont ceux de la lecture de la fiche. La
  souscription montre « Messages envoyés » sur la fiche et le choix du canal dans le formulaire.

## Conséquences

- Le client reçoit son code et le suivi de sa souscription sur le canal qu'il utilise, et un WhatsApp non remis
  arrive quand même par SMS.
- Une panne de fournisseur ne bloque ni la vente ni l'émission : les messages attendent dans la file, et
  l'historique de la fiche montre l'état réel de chacun.
- Un message part au plus une fois par fournisseur : le bail conditionnel l'assure, même avec plusieurs instances.
- Les messages de service partent sans consentement à la prospection. Si le régulateur les assimilait à de la
  prospection, il faudrait recueillir un consentement.
- L'enrôlement chez Orange (abonnement aux accusés) et chez Meta (approbation des modèles, catégorie du modèle du code)
  reste à faire avant la recette avec de vrais comptes. Les adaptateurs ne sont testés que contre un serveur HTTP local.
- Reportés :
  - courriel et notifications push ;
  - second fournisseur SMS (agrégateur) et bascule entre fournisseurs SMS ;
  - notification « paiement demandé » et relances d'échéance ;
  - validation des modèles par la Direction Juridique (procédure) ;
  - langues nationales (pular, malinké, soussou, wolof) ;
  - préférences par type de notification et désinscription ;
  - agent conversationnel WhatsApp (P1) ;
  - liens vers l'espace client dans les messages (incrément espace client).

## Options écartées

| Option | Raison |
|---|---|
| Envoi direct dans la requête, sans file | Un fournisseur lent ou en panne ralentirait ou ferait échouer la vente ; aucune reprise après un redémarrage. |
| Envoi dans la transaction métier | Un message partirait pour une opération ensuite annulée. |
| `SKIP LOCKED` sur la file | Le bail par mise à jour conditionnelle donne la même exclusivité, sans garder une transaction ouverte pendant l'appel au fournisseur. |
| Texte libre WhatsApp | Refusé par Meta hors de la fenêtre de 24 heures : seuls des modèles approuvés partent. |
| Notification après la validation (`AFTER_COMMIT`) | Un redémarrage entre la validation et l'enfilement perdrait la notification ; enfilée avant la validation, elle est durable avec l'opération. |
| Envoyer au client le motif de refus de l'agent | Le motif est une note interne, parfois sensible ; le client reçoit une consigne et passe par son conseiller. |
