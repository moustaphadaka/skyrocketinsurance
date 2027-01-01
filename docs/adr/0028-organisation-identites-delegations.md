# ADR-0028 — Organisation, identités et délégations de souscription

- **Statut** : acceptée
- **Date** : 2026-12-23
- **Décideurs** : Direction Technique, Direction Juridique, architecte
- **Plan directeur** : §3.1 à §3.5 (acteurs, rôles, organisation, délégations, exemple chiffré), §7 (sécurité,
  séparation des tâches), ADR-0024 (journal d'audit), ADR-0027 (remises bornées)

## Contexte

Le §3.3 décrit l'organisation d'un locataire : des entités légales (distributeur, porteur de risque) et, pour
chacune, un arbre d'organisations (siège, directions, agents généraux, agences, points de vente, courtiers). Le
§3.4 décrit les délégations : un assureur porteur délègue au distributeur, par une convention, le droit de
souscrire certains produits jusqu'à des plafonds ; le distributeur redélègue à ses organisations et à ses
utilisateurs, jamais plus large que ce qu'il a reçu. Le §3.5 donne l'exemple : une agence peut émettre jusqu'à
300 000 000 GNF de valeur assurée et accorder 10 % de remise, la convention plafonne la remise à 15 %.

Jusqu'à l'incrément 1G, les rôles venaient du seul jeton Keycloak et aucune décision métier ne connaissait le
rattachement d'un utilisateur ni ses plafonds. La souscription (phase 2) a besoin d'une réponse fiable à la
question « cet utilisateur peut-il faire cette action, sur ce produit, pour cette valeur, à cette date ? ».

## Décision

- **Identités dans Keycloak, derrière un port.** Keycloak reste la source des comptes, des mots de passe et des
  rôles métier : un utilisateur appartient à un locataire par l'attribut `tenant_id`. Le module `org` y accède par
  le port `IdentityDirectory` (lister, lire, créer, modifier rôles et état), mis en œuvre par
  `KeycloakIdentityDirectory` sur l'API d'administration, avec le client confidentiel `skyrocket-admin-api` :
  compte de service limité aux rôles `view-users`, `query-users`, `manage-users` et `view-realm`, audience fournie
  par l'étendue `kc-admin-api`. Chaque lecture revérifie l'attribut du locataire : un utilisateur homonyme d'un
  autre locataire est introuvable (404). Annuaire indisponible : 503 `IDENTITY_PROVIDER_UNAVAILABLE`.
- **Rattachements et délégations dans la plateforme.** Entités légales, organisations, rattachement d'un
  utilisateur à une organisation, conventions et délégations sont des tables du schéma `org`, sous RLS par
  locataire. L'arbre refuse les cycles et les parents d'une autre entité légale.
- **Administration du locataire.** `TENANT_ADMIN` attribue sept rôles ; `PLATFORM_ADMIN` reste à l'opérateur de
  la plateforme, refusé à l'attribution et conservé à la modification. Un administrateur ne peut ni se retirer
  l'administration ni se désactiver (409), pour qu'un locataire ne reste jamais sans administrateur.
- **Mot de passe temporaire rendu une fois.** La création d'un utilisateur rend un mot de passe de 16 caractères,
  sans caractères ambigus, une seule fois (`Cache-Control: no-store`) ; Keycloak impose de le changer à la
  première connexion. La plateforme ne le conserve pas.
- **Délégations datées, immuables, à double validation.** Une délégation a un titulaire (utilisateur,
  organisation ou convention), une date d'effet et des pouvoirs : produits, valeur assurée maximale, remise
  maximale, niveau de renvoi, émission, résiliation, règlement de sinistre maximal ; un plafond absent signifie
  « sans limite ». Elle est proposée puis approuvée ou rejetée (motif obligatoire) par un second administrateur :
  l'auteur ne peut pas la décider (403 `SEPARATION_OF_DUTIES`). Elle ne se modifie jamais : une nouvelle
  délégation, de date d'effet plus récente, la remplace. Chaque étape est journalisée.
  - La délégation d'une organisation intermédiaire (agence, point de vente, agent général, courtier) porte aussi,
    facultativement, la règle d'acquisition de ses commissions (`commission.acquisition` : `ISSUANCE` à l'émission,
    `COLLECTION` à l'encaissement, par défaut) ; 3G, voir [ADR-0050](0050-commissions.md).
- **Combinaison au plus restrictif.** Pour un utilisateur, la délégation propre est la sienne, à défaut celle de
  l'organisation la plus proche dans l'arbre. Elle est bornée par la convention de son entité : produits en
  intersection, plafonds au minimum, autorisations en ET. `TENANT_ADMIN` n'est borné que par la convention.
- **« Puis-je ? ».** `GET /api/v1/permissions/check` vérifie le rôle requis, puis la délégation propre, puis la
  convention. La réponse nomme la contrainte déterminante (`ROLE`, `USER`, `ORGANIZATION`, `AGREEMENT`, `NONE`),
  son plafond et une explication bilingue (« Remise de 18 % au-delà de votre délégation (15 %, convention
  CONV-1). »). Un administrateur peut poser la question pour un autre utilisateur.
- **Administration.** Le microfrontend d'administration gagne Organisation, Marque, Utilisateurs et
  Délégations (titulaire, en vigueur, historique, proposition, décision, convention, vérification) ; le shell y
  fait entrer l'administrateur du locataire par l'organisation.

## Conséquences

- Nouveau contrat `organization` : entités légales, organisations, marque, utilisateurs, `/me` (rattachement et
  délégation propre), conventions, délégations et vérification.
- La souscription (phase 2) appellera `PermissionService` : la remise bornée par le produit (ADR-0027) le sera
  aussi par la délégation de l'intermédiaire.
- Le rattachement est écrit avant l'appel à Keycloak, dans la même transaction : un échec de Keycloak annule le
  rattachement, mais un succès de Keycloak suivi d'un échec de validation de la transaction laisserait un compte
  sans rattachement, que l'administrateur rattache ensuite. Cas rare, accepté.
- Reportés : notifications de proposition et de décision (1H, boîte de tâches), délégations de sinistres
  détaillées par garantie (phase 3), comptes d'encaissement, reversements et bordereaux de la convention
  (phase 3), délégation d'un titulaire à une date future affichée dans le simulateur.

## Options écartées

| Option | Raison |
|---|---|
| Rattachements et délégations en attributs Keycloak | Pas de dates d'effet, pas d'historique, pas de double validation, pas de RLS ; la règle « au plus restrictif » aurait dû lire Keycloak à chaque décision. |
| Base d'utilisateurs propre à la plateforme | Doublonne Keycloak (mots de passe, MFA, sessions) et casse la connexion unique du shell. |
| Délégations modifiables en place | Perd la trace de ce qui était autorisé à une date, exigée pour le contrôle et les litiges. |
| Validation par le seul auteur, journalisée | Insuffisant au §7 : la séparation des tâches doit empêcher, pas seulement tracer. |
