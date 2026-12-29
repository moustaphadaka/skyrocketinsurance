# ADR-0011 — Serveur MCP dans une passerelle dédiée, sans droits propres

- **Statut** : acceptée
- **Date** : 2026-12-29
- **Décideurs** : Direction Technique, sécurité, conformité, distribution, architecte
- **Plan directeur** : §9.8 (serveur MCP : outils orientés tâches, jeton de l'appelant, phasage read/low au P0),
  §9.1 à §9.7 (APIs autoportantes, `x-agent-risk`, erreurs avec pistes, idempotence), §13 (sécurité) ;
  ADR-0008 (Keycloak, OAuth 2.1), ADR-0009 (HAL-FORMS et RFC 9457), ADR-0010 (idempotence et ETag)

## Contexte

Les clients et les intermédiaires commencent à passer par des assistants IA (Claude, ChatGPT, agents d'entreprise).
Ces assistants parlent le protocole MCP et y découvrent des outils. Sans serveur MCP, un assistant ne peut que lire la
documentation publique : il ne sait ni trouver le bon produit, ni préparer un devis réel, ni dire quelles pièces
manquent. Le plan directeur demande que les mêmes APIs servent les écrans, les partenaires et les agents IA, à deux
conditions :
- l'agent ne fait jamais plus que l'utilisateur qu'il représente ;
- tout ce qui engage le client ou l'assureur (émettre, faire accepter, encaisser, émettre le contrat) reste, au P0,
  fait par un humain dans l'application.

Chaque opération des contrats OpenAPI déclare déjà son risque pour un agent (`x-agent-risk` : read, low, high,
critical).

## Décision

- **Une application à part, `agent-gateway`.** Le serveur MCP de Spring AI 2.1 (SDK Java MCP officiel 2.2) tourne
  dans un module Maven distinct du cœur, sur son propre port (8081), en transport HTTP « streamable », synchrone. Les
  sessions MCP vivent dans la mémoire de l'instance. Il ne touche aucune base : chaque outil appelle les APIs publiques du cœur. Il peut ainsi être déployé, limité,
  arrêté ou exposé séparément, et une faille de la passerelle n'ouvre pas la base.
- **Sans droits propres : le jeton de l'appelant.** La passerelle n'a ni compte de service ni secret. Elle accepte un
  jeton Keycloak dont l'audience est `skyrocket-agent-gateway` (émetteur et signature vérifiés, RFC 8707). Elle relaie
  ce même jeton au cœur, qui applique ses règles habituelles : rôles, locataire (`tenant_id`, RLS), délégations. Un
  agent voit donc exactement ce que voit l'utilisateur connecté, et rien de plus.
- **Découverte et connexion conformes à la spécification MCP.**
  - Sans jeton, ou avec un jeton d'une autre application, la passerelle répond 401. L'en-tête `WWW-Authenticate` porte
    `resource_metadata`, et `/.well-known/oauth-protected-resource` (RFC 9728) désigne le realm `skyrocket` comme
    serveur d'autorisation.
  - Le client Keycloak `skyrocket-mcp` est public. Il n'admet que le code d'autorisation avec PKCE S256 et des retours
    sur `http://localhost:*` et `http://127.0.0.1:*`, comme les clients MCP de bureau. Il ajoute l'audience de la
    passerelle et le locataire au jeton.
- **La limite des agents est dans le cœur, pas dans la passerelle.** Un filtre du cœur (`AgentAccessFilter`) reconnaît
  un jeton d'agent à son `azp` (client listé sous `skyrocket.agents.clients`). Il retrouve l'opération appelée dans les
  contrats OpenAPI du classpath (gabarits de chemin, le plus précis d'abord) et compare son `x-agent-risk` au risque
  maximal du client (`low` pour `skyrocket-mcp`).
  - Une opération plus risquée, ou absente des contrats, est refusée avant toute idempotence : 403
    `AGENT_ACTION_NOT_ALLOWED`, avec la piste `ASK_A_HUMAN` (« Faites réaliser cette action par un utilisateur dans
    l'application SkyRocket »).
  - Un client arrêté (`enabled: false`) reçoit 403 `AGENT_DISABLED`.
  - Ainsi, un agent qui contournerait la passerelle avec le même jeton reste bloqué.
  - Chaque appel admis est journalisé : agent, utilisateur, outil (`X-Agent-Tool`), intention (`_meta`
    `com.skyrocket/intent` ou `X-Agent-Intent`, réduite à 200 caractères ASCII), opération et trace.
- **Outils orientés tâches, read et low seulement au P0.**
  - Treize outils : `search_products`, `get_product_details`, `find_customer`, `create_customer`, `create_quote`,
    `get_quote`, `update_quote_risk`, `price_quote`, `compare_plans`, `list_required_documents`,
    `get_document_status`, `get_policy`, `get_attestation`.
  - Chaque outil porte les annotations MCP (lecture seule, destructif, idempotent, monde ouvert). Son `_meta` donne
    `com.skyrocket/risk`, `com.skyrocket/requiresApproval` (faux) et l'`operationId` appelé. Le risque annoncé est celui
    du contrat de l'opération.
  - Un résultat donne un court résumé en français (montants « 1 685 000 GNF »), le JSON utile en `structuredContent`,
    et les actions séparées entre outils de l'agent et actions réservées à un utilisateur (`userActions` : issue,
    cancel…).
- **Règles d'écriture reprises du cœur.**
  - Les outils qui créent prennent une `idempotencyKey` facultative (tirée au hasard sinon) : la même clé rejoue le
    même appel sans doublon.
  - `update_quote_risk` et `price_quote` relisent le devis et envoient son `ETag` en `If-Match`. Un 412 dit de relire
    le devis.
  - Une erreur du cœur revient avec son titre, son code, son détail, ses champs en cause et ses pistes. Une erreur
    passagère (5xx, 429, `retryable`) dit de réessayer avec la même clé.
- **Minimisation.** `get_document_status` ne rend ni les valeurs lues sur les pièces (numéros, noms), ni les
  corrections, ni l'audit : seulement l'état, la consigne au client et les contrôles en échec. Les liens de
  téléchargement des PDF ne sont pas rendus.
- **Ressources MCP** : `glossary://terms` (toutes les pages du glossaire), `catalog://products/{code}` (offre de la
  version en vente) et `jurisdiction://{country}/rules` (pack réglementaire en vigueur). Une erreur du cœur y devient une
  erreur JSON-RPC lisible (-32002 pour une ressource introuvable).
- **Annonce.** `llms.txt` du cœur donne l'adresse du serveur MCP (`skyrocket.api.mcp-url`), la connexion et ce qui
  reste réservé aux humains.

## Conséquences

- Un assistant MCP connecté pour `agent` trouve « Auto Particulier Guinée », retrouve Mamadou DIALLO par son
  téléphone, crée et tarife un devis en GNF, compare les formules et dit quelles pièces manquent. Il ne peut ni
  émettre le devis, ni encaisser, ni émettre le contrat. Le parcours `pnpm e2e:mcp` le vérifie sur la pile réelle avec
  le client MCP TypeScript officiel :
  - découverte depuis le 401 ;
  - connexion PKCE dans Chromium ;
  - refus d'un jeton d'une autre application ;
  - outils read et low seulement ;
  - relance idempotente de `create_quote` ;
  - émission envoyée directement au cœur avec le même jeton : 403 `AGENT_ACTION_NOT_ALLOWED` ;
  - lecture du glossaire.
- La sécurité repose sur des contrats exacts. Une opération dont le `x-agent-risk` est sous-déclaré s'ouvre aux
  agents. Spectral exige le champ sur chaque opération, et la revue du contrat est la revue du risque.
- Les agents sont déclarés en configuration (`skyrocket.agents.clients`). Arrêter un agent en urgence demande une
  modification de configuration et un redémarrage du cœur, ou la désactivation du client dans Keycloak.
- Le cœur ne voit qu'un jeton d'utilisateur émis pour un agent. Il n'y a pas de jeton propre à la passerelle
  (RFC 8693) : un audit qui voudrait prouver le passage par la passerelle, et non par un appel direct avec le même
  jeton, n'a que le journal de l'outil (`X-Agent-Tool`).
- `skyrocket-mcp` n'a pas d'origine web autorisée : un client MCP qui tourne dans un navigateur ne peut pas échanger
  son code. Les clients de bureau et en ligne de commande le peuvent.
- Les sessions MCP sont gardées en mémoire : plusieurs instances de la passerelle demandent l'affinité de session au
  répartiteur de charge. Un redémarrage oblige le client à rouvrir sa session. Le protocole « streamable » avec
  sessions est gardé pour les notifications du serveur vers le client, dont auront besoin les approbations du P1. Un
  flux ouvert par un client retarde l'arrêt de l'instance jusqu'au délai d'arrêt progressif (30 s).
- Les résultats portent le JSON deux fois (texte et `structuredContent`), pour les clients qui ne lisent que le
  texte : plus de jetons consommés par l'assistant.

## Reportés

- outils `high` et `critical` avec approbation de l'humain mandant (`issue_quote`, `request_customer_acceptance`,
  `create_payment_request`, `bind_policy`…), par CIBA ou confirmation dans l'application (P1) ;
- échange de jetons RFC 8693 (jeton propre à la passerelle, acteur `act`) ;
- enregistrement dynamique des clients MCP (RFC 7591) ou documents de métadonnées de client ;
- prompts MCP dérivés des workflows Arazzo (`souscrire_assurance_auto`, `comparer_formules`…) ;
- `explain_coverage`, `check_eligibility`, `create_document_upload_link` et la ressource
  `terms://{productCode}/{version}` (conditions générales) ;
- registre des agents en base, avec arrêt d'urgence sans redémarrage et quotas par agent ;
- outils sinistres, avenants et assistance à la Direction Technique.
