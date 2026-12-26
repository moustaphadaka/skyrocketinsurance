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
et messages WhatsApp dans une boîte en mémoire au lieu de les envoyer : le code d'acceptation envoyé à un client
se lit sans jeton sur `curl 'http://localhost:8080/dev/messages?recipient=%2B224622123456'` (du plus récent au plus
ancien). Hors du profil `dev`, la configuration suivante est exigée :

| Variable | Rôle | Sans elle |
|---|---|---|
| `SKYROCKET_ACCEPTANCE_CODE_KEY` | Clé HMAC des empreintes des codes d'acceptation (base64, 32 octets au moins) | 503 `ACCEPTANCE_UNAVAILABLE` sur la demande et la saisie d'un code |
| `SKYROCKET_EVIDENCE_SEAL_KEY` | Clé privée Ed25519 du cachet du dossier de preuve (PKCS#8, base64) | 503 `EVIDENCE_SEAL_UNAVAILABLE` : aucune étape ne s'enregistre |
| `SKYROCKET_ATTESTATION_VERIFICATION_KEY` | Clé HMAC de la signature des adresses de vérification des attestations, portées par le QR code (base64, 32 octets au moins) | 503 `ATTESTATION_UNAVAILABLE` : aucune attestation ne se délivre, donc aucun contrat ne s'émet ; toute vérification répond 404 |
| `skyrocket.messaging.provider` | `none` (défaut : refus 503 en attendant les fournisseurs SMS et WhatsApp) ou `memory` (boîte de développement, jamais en production) | — |

Générer des clés : `openssl rand -base64 32` pour le code ; pour le cachet,
`openssl genpkey -algorithm ed25519 -outform DER | base64 -w0`.

## Realm `skyrocket`

| Client | Usage |
|---|---|
| `skyrocket-backoffice` | Shell du back-office : client public, code d'autorisation avec PKCE (S256), `http://localhost:3000/*` |
| `skyrocket-dev-cli` | Scripts et tests de développement : mot de passe (direct grant). **Jamais en dehors du poste local.** |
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

## Repartir de zéro

```bash
docker compose -f infra/docker-compose/compose.yaml down -v
```

Le realm n'est importé que s'il n'existe pas encore : après une modification de
`keycloak/realm-skyrocket.json`, repartir de zéro (la base Keycloak est dans le volume PostgreSQL).
