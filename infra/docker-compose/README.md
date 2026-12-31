# Environnement de développement local

PostgreSQL 18 (base applicative `skyrocket` et base `keycloak`) et Keycloak 26 avec le realm `skyrocket`
importé au démarrage. Le backend tourne sur le poste, en profil `dev`.

## Démarrer

```bash
docker compose -f infra/docker-compose/compose.yaml up -d
```

Si le port `5432` est déjà utilisé sur le poste, choisir un autre port hôte
(par exemple `5433`) ; le backend lit la même variable :

```bash
export POSTGRES_HOST_PORT=5433
docker compose -f infra/docker-compose/compose.yaml up -d
```

```bash
cd backend && ./mvnw -pl core-platform -am install -DskipTests && ./mvnw -pl core-platform spring-boot:run -Dspring-boot.run.profiles=dev
```

```bash
bash infra/docker-compose/smoke-test.sh
```

Le test de fumée (prérequis : `curl` et `jq`) vérifie la découverte OIDC, obtient un jeton pour `agent`,
lit le catalogue du locataire de développement (3 produits), obtient un jeton pour `porteur` et lit l'atelier
des produits avec ce jeton, puis contrôle le refus sans jeton (401).

Le circuit complet (création, définition, modèle tarifaire, jeux de tests, simulateur et quittance TTC, visas, publication) se rejoue dans Chromium avec
`cd frontend && pnpm e2e:circuit` : voir [frontend](../../frontend/README.md).

Images de remplacement (miroir, registre interne) : variables `POSTGRES_IMAGE` et `KEYCLOAK_IMAGE`.

## Services

| Service | Adresse | Identifiants |
|---|---|---|
| API (backend, profil `dev`) | http://localhost:8080 | jeton Keycloak |
| Keycloak (console) | http://localhost:8180/admin | `admin` / `admin` |
| PostgreSQL | localhost:`POSTGRES_HOST_PORT` (5432 par défaut), base `skyrocket` | propriétaire `skyrocket` / `skyrocket` (migrations) ; application `skyrocket_app` / `skyrocket_app` |

L'application se connecte avec `skyrocket_app`, rôle créé par la première migration : il ne possède
aucune table et reste soumis à l'isolation des locataires (RLS). Le profil `dev` ajoute les données de
démonstration : locataire `SKYROCKET` (`0193f6d0-0000-7000-8000-000000000001`) et les produits
`AUTO-PART-GN`, `DEUX-TROIS-ROUES-GN` et `MRH-GN` en version `0.1` publiée. Il remplace aussi les packs
juridictionnels de production (`jurisdiction-packs/`, encore sans taux ni frais) par le pack GN 2026.1 de
développement aux valeurs fictives (`backend/core-platform/src/main/resources/jurisdiction-packs-dev/`), lisible
sans jeton : `curl http://localhost:8080/api/v1/jurisdiction-packs/GN` (ADR-0005).

Le profil `dev` fournit aussi des clés de développement pour l'acceptation des devis (ADR-0034) et garde les SMS
et messages WhatsApp dans une boîte en mémoire au lieu de les envoyer (ADR-0041) : le code d'acceptation et les
notifications envoyés à un client se lisent sans jeton sur
`curl 'http://localhost:8080/dev/messages?recipient=%2B224622123456'` (du plus récent au plus ancien), et la fiche du
client les liste sous « Messages envoyés ». Le code de connexion à l'espace client (ADR-0042) s'y lit de même :
l'espace client se sert depuis `frontend/` avec `pnpm --filter @skyrocket/mfe-customer-portal dev` sur `http://localhost:3006/SKYROCKET/connexion`.
Hors du profil `dev`, la configuration suivante est exigée :

| Variable | Rôle | Sans elle |
|---|---|---|
| `SKYROCKET_ACCEPTANCE_CODE_KEY` | Clé HMAC des empreintes des codes d'acceptation (base64, 32 octets au moins) | 503 `ACCEPTANCE_UNAVAILABLE` sur la demande et la saisie d'un code |
| `SKYROCKET_ADMIN_CODE_KEY` | Clé HMAC des empreintes des codes de validation des administrateurs (base64, 32 octets au moins ; ADR-0049). La changer invalide tous les codes, que chaque administrateur redéfinit | 503 `ADMIN_VALIDATION_UNAVAILABLE` sur la définition d'un code et sur toute validation « au nom de » ; les actions ordinaires ne sont pas touchées |
| `SKYROCKET_EVIDENCE_SEAL_KEY` | Clé privée Ed25519 du cachet du dossier de preuve (PKCS#8, base64) | 503 `EVIDENCE_SEAL_UNAVAILABLE` : aucune étape ne s'enregistre |
| `SKYROCKET_ATTESTATION_VERIFICATION_KEY` | Clé HMAC de la signature des adresses de vérification des attestations, portées par le QR code (base64, 32 octets au moins) | 503 `ATTESTATION_UNAVAILABLE` : aucune attestation ne se délivre, donc aucun contrat ne s'émet ; toute vérification répond 404 |
| `skyrocket.messaging.sms.provider` | `orange` (API SMS d'Orange) ou `memory` (boîte de développement, jamais en production) ; à défaut, `skyrocket.messaging.provider` | 503 `MESSAGING_UNAVAILABLE` sur l'envoi d'un code par SMS ; les notifications passent par WhatsApp si possible, sinon ne partent pas |
| `skyrocket.messaging.whatsapp.provider` | `cloud` (API WhatsApp Business Cloud) ou `memory` ; à défaut, `skyrocket.messaging.provider` | Codes et notifications par SMS seulement |
| `SKYROCKET_ORANGE_CLIENT_ID`, `SKYROCKET_ORANGE_CLIENT_SECRET` | Identifiants OAuth 2 de l'application Orange (`sms.provider: orange`) | Démarrage refusé, la propriété manquante est nommée |
| `SKYROCKET_ORANGE_SENDER` | Numéro d'expéditeur Orange, chiffres et indicatif compris | Démarrage refusé |
| `SKYROCKET_ORANGE_WEBHOOK_TOKEN` | Jeton secret de l'adresse des accusés `POST /webhooks/messaging/orange-sms/{jeton}`, à déclarer chez Orange | Accusés refusés (404) : les SMS restent « Envoyé » |
| `SKYROCKET_WHATSAPP_PHONE_NUMBER_ID`, `SKYROCKET_WHATSAPP_ACCESS_TOKEN` | Numéro d'envoi et jeton d'accès de WhatsApp Business (`whatsapp.provider: cloud`) | Démarrage refusé |
| `SKYROCKET_WHATSAPP_APP_SECRET` | Secret de l'application Meta, qui signe les accusés `POST /webhooks/messaging/whatsapp` (`X-Hub-Signature-256`) | Accusés refusés (404) : les WhatsApp restent « Envoyé » |
| `SKYROCKET_WHATSAPP_VERIFY_TOKEN` | Jeton de vérification de l'adresse des accusés (`GET /webhooks/messaging/whatsapp`) | Vérification de l'adresse refusée (404) |
| `SKYROCKET_PORTAL_CODE_KEY` | Clé HMAC des codes de connexion à l'espace client et des adresses des demandeurs (base64, 32 octets au moins) | 503 `PORTAL_UNAVAILABLE` sur la demande et la saisie d'un code ; le back-office n'est pas touché |
| `SKYROCKET_PORTAL_TOKEN_KEY` | Clé de signature HS256 des jetons du client (base64, 32 octets au moins), distincte de toute clé du back-office | 503 `PORTAL_UNAVAILABLE` : aucune session de l'espace client ne s'ouvre |

Générer des clés : `openssl rand -base64 32` pour le code d'acceptation, le code des administrateurs et chaque clé de
l'espace client ; pour le cachet, `openssl genpkey -algorithm ed25519 -outform DER | base64 -w0`.

## Realm `skyrocket`

| Client | Usage |
|---|---|
| `skyrocket-backoffice` | Shell du back-office : client public, code d'autorisation avec PKCE (S256), `http://localhost:3000/*` |
| `skyrocket-dev-cli` | Scripts et tests de développement : mot de passe (direct grant). **Jamais en dehors du poste local.** |
| `skyrocket-mcp` | Clients MCP des agents IA (ADR-0011) : client public, code d'autorisation avec PKCE (S256) seulement, retours `http://localhost:*` et `http://127.0.0.1:*` ; ajoute au jeton l'audience `skyrocket-agent-gateway` et le locataire. |
| `skyrocket-admin-api` | Compte de service du backend pour l'annuaire des identités (ADR-0028) : client confidentiel, rôles `realm-management` view-users, query-users, manage-users et view-realm, portée `kc-admin-api` (audience de l'API d'administration, exigée par Keycloak 26.8). Secret de développement `skyrocket-admin-api-dev` ; en production, `SKYROCKET_IDENTITY_CLIENT_SECRET`. |

Utilisateurs (mot de passe `skyrocket`), tous rattachés au locataire de développement par l'attribut
`tenant_id`, copié dans les jetons par un mappeur :

| Utilisateur | Profil | Rôle |
|---|---|---|
| `dt` | Direction Technique | `PRODUCT_DESIGNER` |
| `dj` | Direction Juridique | `LEGAL_REVIEWER` |
| `porteur` | Assureur porteur du risque | `RISK_CARRIER` |
| `adm` | Administration globale | `TENANT_ADMIN` |
| `adm2` | Second administrateur (double validation des délégations) | `TENANT_ADMIN` |
| `plateforme` | Administration de la plateforme (référentiels communs) | `PLATFORM_ADMIN` |
| `agent` | Agent souscripteur | `UNDERWRITER` |
| `souscripteur` | Souscripteur du siège (arbitre les renvois de niveau 2) | `UNDERWRITER` |
| `courtier` | Courtier | `BROKER` |
| `sinistres` | Gestionnaire sinistres | `CLAIMS_HANDLER` |

Seul un administrateur peut modifier l'attribut `tenant_id` (profil utilisateur déclaratif).

Obtenir un jeton à la main :

```bash
curl -s http://localhost:8180/realms/skyrocket/protocol/openid-connect/token -d grant_type=password -d client_id=skyrocket-dev-cli -d username=agent -d password=skyrocket | jq -r .access_token
```

## Serveur MCP (agents IA)

La passerelle `agent-gateway` (ADR-0011) sert le serveur MCP sur `http://localhost:8081/mcp`. Elle n'a ni base ni
secret : elle relaie au cœur le jeton de l'utilisateur connecté. La démarrer après le cœur :

```bash
cd backend && ./mvnw -pl agent-gateway spring-boot:run
```

Un client MCP (Claude Code, Claude Desktop, MCP Inspector…) s'y connecte en HTTP « streamable ». Il découvre Keycloak
depuis le 401 de la passerelle, puis ouvre la page de connexion avec le client `skyrocket-mcp` (PKCE). Par exemple :

```bash
claude mcp add --transport http --client-id skyrocket-mcp skyrocket http://localhost:8081/mcp
```

L'identifiant de client est à donner au client MCP : le realm n'accepte pas l'enregistrement dynamique des clients.
Se connecter ensuite avec `agent` / `skyrocket`. L'agent a les droits
d'`agent`, limités aux opérations `read` et `low` : émettre un devis, encaisser ou émettre un contrat lui sont refusés
(`AGENT_ACTION_NOT_ALLOWED`).

Le parcours complet (découverte, connexion PKCE, outils, refus d'émission, glossaire) se rejoue avec
`cd frontend && pnpm e2e:mcp`, après `pnpm e2e:subscription` sur la même pile.

Le realm est importé au premier démarrage seulement : sur un volume Keycloak plus ancien que le client
`skyrocket-mcp`, repartir de zéro (ci-dessous) pour l'ajouter.

## Repartir de zéro

```bash
docker compose -f infra/docker-compose/compose.yaml down -v
```

Le realm n'est importé que s'il n'existe pas encore : après une modification de
`keycloak/realm-skyrocket.json`, repartir de zéro (la base Keycloak est dans le volume PostgreSQL).
