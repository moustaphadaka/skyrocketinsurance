# ADR-0007 — Multi-locataire par colonne et sécurité au niveau des lignes de PostgreSQL

- **Statut** : acceptée
- **Date** : 2026-12-19
- **Décideurs** : Direction Technique, architecte, sécurité
- **Plan directeur** : §3.6, §8.6, §8.8, risque n°19 (§16)

## Contexte

SkyRocket opère pour son compte (distribution déléguée) et comme éditeur SaaS pour plusieurs assureurs
(décision n°2). Une fuite de données entre assureurs clients serait grave (risque n°19). Le nombre de
locataires reste modeste (dizaines), mais tous partagent la même grappe PostgreSQL au P0. Un oubli de filtre
dans une requête ne doit pas suffire à exposer les données d'un autre locataire.

## Décision

- Chaque table métier porte une colonne **`tenant_id uuid not null`** ; les clés étrangères incluent
  `tenant_id` (`(tenant_id, product_id)`) pour qu'aucune ligne ne référence la ligne d'un autre locataire.
- Chaque table est protégée par la **sécurité au niveau des lignes** : `ENABLE` et **`FORCE ROW LEVEL SECURITY`**,
  politique `tenant_isolation` sur
  `tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid` (lecture et écriture). Sans
  locataire, aucune ligne n'est visible.
- L'application se connecte avec un **rôle applicatif** (`skyrocket_app`) qui n'est ni propriétaire des tables,
  ni `SUPERUSER`, ni `BYPASSRLS`, ni `CREATEROLE` ; la migration commune le vérifie et échoue sinon. Flyway
  s'exécute avec le rôle propriétaire, distinct.
- Le locataire vient de la revendication **`tenant_id` du jeton** Keycloak (ADR-0008), modifiable par un
  administrateur seulement. `TenantResolutionFilter` l'exige au format UUID canonique ; `TenantContext` le porte
  pendant la requête ; une API métier sans locataire répond 403 `TENANT_CONTEXT_MISSING`.
- `TenantAwareDataSource` enveloppe toute `DataSource` et pose `app.tenant_id` **à chaque emprunt de connexion**
  (`set_config(..., false)`), vide sans locataire, de sorte qu'une connexion du pool ne garde jamais le locataire
  d'une requête précédente. Il refuse un pool hors autocommit (une annulation restaurerait l'ancienne valeur).
- **Défense en profondeur** : les requêtes filtrent aussi explicitement par `tenant_id` (et les index
  commencent par `tenant_id`).
- Les tests `TenantIsolationTest` vérifient sur un vrai PostgreSQL 18 (Testcontainers) qu'un locataire ne lit
  ni n'écrit les lignes d'un autre, même sans filtre dans la requête, et qu'une connexion réutilisée est remise
  à zéro.

## Conséquences

- Un oubli de filtre dans le code ne suffit plus à faire fuiter des données : PostgreSQL refuse.
- Toute nouvelle table doit recevoir sa politique et ses droits dans sa migration ; la revue de code le vérifie
  et un test d'isolation l'accompagne.
- Les traitements multi-locataires (rapports de l'opérateur, tâches planifiées) devront ouvrir explicitement un
  contexte par locataire ; l'accès de support de l'opérateur sera tracé, limité dans le temps et consenti (§3.6).
- Les clés de chiffrement applicatif distinctes par locataire (§8.8) restent à mettre en place avec Vault.

## Options écartées

| Option | Raison |
|---|---|
| Une base ou un schéma par locataire | Migrations multipliées, coût d'exploitation, rapports consolidés difficiles |
| Filtrage seulement dans le code (Hibernate filters, requêtes) | Un oubli suffit à provoquer une fuite |
| Variable de session posée une fois par transaction | Valeur restaurée ou perdue selon le mode du pool ; emprunt de connexion plus sûr |

## Références

- `backend/core-platform/src/main/java/com/skyrocket/core/common/tenancy/`
- `backend/core-platform/src/main/resources/db/migration/common/V2026_12_19_0900__role_applicatif.sql`
- `backend/core-platform/src/test/java/com/skyrocket/core/common/tenancy/TenantIsolationTest.java`
- PostgreSQL, Row Security Policies : https://www.postgresql.org/docs/18/ddl-rowsecurity.html
