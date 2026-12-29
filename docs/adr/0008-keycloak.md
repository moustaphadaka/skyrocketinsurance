# ADR-0008 — Keycloak pour l'identité, OAuth 2.1, échange de jetons et CIBA

- **Statut** : acceptée
- **Date** : 2026-12-19
- **Décideurs** : Direction Technique, architecte, sécurité
- **Plan directeur** : §8.8, §9 (agents IA), §3.6

## Contexte

La plateforme a plusieurs publics (back-office SkyRocket et assureurs clients, courtiers, clients finaux,
agents IA) et doit pouvoir être hébergée en interne (§8.9). Elle a besoin d'OIDC, d'authentification forte,
de rôles, d'attributs par utilisateur (locataire), de l'échange de jetons (un agent IA agit pour le compte d'un
humain) et de CIBA (approbation d'une action par un humain sur un autre appareil).

## Décision

- **Keycloak** est le fournisseur d'identité. En local, il tourne dans `infra/docker-compose` (Keycloak 26 sur
  PostgreSQL) et importe le realm `skyrocket` versionné (`realm-skyrocket.json`).
- Clients : `skyrocket-backoffice` (public, code d'autorisation avec **PKCE S256**, sans flux par mot de passe) et,
  en développement seulement, `skyrocket-dev-cli` (flux direct pour les scripts et le test de fumée).
- Les **rôles métier** sont des rôles de realm en majuscules (`PRODUCT_DESIGNER`, `LEGAL_REVIEWER`,
  `TENANT_ADMIN`, `UNDERWRITER`, `BROKER`, `CLAIMS_HANDLER`, `RISK_CARRIER`, `PLATFORM_ADMIN`).
- Le **locataire** est un attribut utilisateur `tenant_id`, modifiable par un administrateur seulement (profil
  utilisateur déclaratif), émis dans le jeton par un mappeur sur chaque client (ADR-0007).
- Le backend est un **serveur de ressources OAuth2** (Spring Security 7) : émetteur et clés (`jwk-set-uri`)
  configurés, de sorte qu'il démarre sans Keycloak ; un jeton absent ou invalide donne un problème 401
  `AUTHENTICATION_REQUIRED`, un droit manquant 403 `ACCESS_DENIED`. Il publie ses métadonnées
  **RFC 9728** (`/.well-known/oauth-protected-resource`) pour qu'un agent sache où obtenir un jeton.
- Le shell utilise **oidc-client-ts** (code + PKCE), jetons en `sessionStorage`, retour après connexion
  limité aux chemins internes.

## Conséquences

- Identité standard, remplaçable côté clients (OIDC) ; aucun mot de passe géré par la plateforme.
- À compléter avant la production : authentification forte obligatoire du back-office (TOTP ou WebAuthn),
  sessions courtes, choix entre un realm par locataire et les organisations Keycloak, vérification de
  l'audience des jetons par le backend, échange de jetons et CIBA pour `agent-gateway` (ADR-0011), connexion par
  code à usage unique pour l'espace client.
- Keycloak est un composant à exploiter (mises à jour, sauvegarde de sa base) ; sa configuration est versionnée.
- Les **clients finaux** ne passent pas par Keycloak : l'espace client les connecte par un code à usage unique
  envoyé à leur téléphone et leur émet un jeton propre (HS256, chaîne de sécurité séparée, droit `PORTAL_CUSTOMER`),
  que le back-office refuse (son décodeur n'admet que RS256) — voir ADR-0042.

## Options écartées

| Option | Raison |
|---|---|
| Service d'identité SaaS (Auth0, Entra ID…) | Hébergement interne exigé ; coût par utilisateur ; données d'identité hors du pays |
| Authentification maison (Spring Authorization Server seul) | Console d'administration, fédération, MFA et CIBA à réécrire |

## Références

- `infra/docker-compose/keycloak/realm-skyrocket.json`, `infra/docker-compose/smoke-test.sh`
- `backend/core-platform/src/main/java/com/skyrocket/core/common/security/SecurityConfig.java`
- `frontend/packages/auth/`
- RFC 9728 (OAuth 2.0 Protected Resource Metadata), RFC 7636 (PKCE)
