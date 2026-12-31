# ADR-0049 — Validation « au nom de » : recours de l'administrateur avec son code personnel

- **Statut** : acceptée
- **Date** : 2026-12-31
- **Décideurs** : Direction Technique, architecte, Direction Juridique, sécurité, souscription, administration
- **Plan directeur** : demande hors plan, traitée avant la phase 3G ; §5.3 (acceptation du devis par code), §5.10
  (délégations et double validation), circuit produit de l'atelier (1A) ; ADR-0028 (organisation et délégations),
  ADR-0016 (tâches), ADR-0034 (acceptation par code et dossier de preuve), ADR-0035 (transmissions), ADR-0037 (caisse
  et paiements déclarés), ADR-0041 (messages)
- **Conception** : `docs/superpowers/specs/2026-12-31-validation-au-nom-de-design.md`

## Contexte

Plusieurs actions attendent la validation d'une personne précise : le client qui saisit le code reçu par SMS,
WhatsApp ou e-mail, la Direction juridique ou l'assureur porteur qui donne son visa, un souscripteur dont la
délégation couvre le devis, un second administrateur pour une délégation, un paiement déclaré ou une caisse. Quand
cette personne manque (client sans téléphone, valideur absent, agence avec un seul administrateur), l'action reste
bloquée. Il faut un recours, et ce recours ne doit pas pouvoir se confondre avec une validation normale.

## Décision

- **Règle.** Toute validation attendue d'une personne précise offre le recours « au nom de » à l'administrateur du
  locataire (`TENANT_ADMIN`). Les validations à venir (acceptation client d'un avenant ou d'un renouvellement,
  sinistres, bordereaux…) l'offrent dès leur création, par le même composant du module `org`. Aucune validation
  nouvelle ne réimplémente le code, le motif ou le blocage.
- **Code personnel.** Chaque administrateur définit son code sur la page « Mon code de validation » de
  l'administration : 6 à 12 chiffres, saisi deux fois, ni un chiffre répété ni une suite montante ou descendante
  (`WEAK_CODE`). Pour le changer, il faut le code actuel ; un code actuel faux compte comme un échec.
  - Seule l'empreinte est conservée, dans `org.admin_validation_code` (RLS `tenant_isolation`) : BCrypt (coût 12) de
    l'hexadécimal de `HMAC-SHA256(clé, tenantId:username:code)`. Une copie de la base ne permet pas d'essayer les
    codes sans la clé.
  - Cinq codes faux de suite bloquent le code quinze minutes (`skyrocket.admin-validation.max-attempts`,
    `lock-duration`) ; pendant le blocage, la réponse est 429 `ADMIN_CODE_LOCKED` sans vérifier le code. Un bon code
    remet le compteur à zéro. Chaque essai est réservé avant la comparaison, dans sa propre transaction
    (`REQUIRES_NEW`) : des essais simultanés ne comparent jamais plus de cinq codes, et un échec reste compté même si
    l'action est annulée ensuite ; un bon code libère son essai de la même façon.
  - Un autre administrateur remet le code à zéro depuis la fiche de l'utilisateur. Un administrateur seul qui a oublié
    son code fait donner le rôle `TENANT_ADMIN` à un second utilisateur par l'exploitant.
  - Définir, changer, remettre à zéro, échouer et bloquer entrent dans l'audit. Définir ou remettre à zéro un code
    ouvre une tâche d'information pour les autres administrateurs. Le code n'est jamais écrit : ni en base en clair,
    ni dans l'audit, les journaux, une erreur, l'empreinte d'idempotence, un `toString`, une URL ou un en-tête.
- **Clé.** `SKYROCKET_ADMIN_CODE_KEY` (base64, 32 octets au moins) vient de l'environnement seulement ; le profil
  `dev` en fournit une de développement. Sans clé, définir un code et agir au nom d'un autre répondent 503
  `ADMIN_VALIDATION_UNAVAILABLE` ; le reste de l'application n'est pas touché.
  - **Rotation.** Changer la clé invalide tous les codes : aucune empreinte ne correspond plus. Chaque administrateur
    redéfinit alors le sien (un administrateur le remet à zéro pour les autres, puis chacun le définit). Il n'y a pas
    de double clé : la rotation est rare et la redéfinition prend une minute.
- **La demande.** Le corps JSON de l'action porte, à côté de ses champs habituels, `"onBehalf": { "reason", "code" }`.
  Sans lui, rien ne change. Avec lui, le serveur contrôle dans cet ordre :
  1. le rôle `TENANT_ADMIN` (403) ;
  2. le motif, de 10 à 500 caractères (`/onBehalf/reason`) ;
  3. le code : 409 `ADMIN_CODE_NOT_SET`, 429 `ADMIN_CODE_LOCKED`, ou 400 `INVALID_CODE` avec les essais restants
     (`/onBehalf/code`) ;
  4. les contrôles d'état et l'ETag habituels (409, 412) ;
  5. l'utilité du recours : 409 `ON_BEHALF_NOT_NEEDED` si l'action normale est permise à cet administrateur. Un
     administrateur qui a aussi le rôle remplacé n'a donc pas de recours. L'acceptation client y échappe :
     l'administrateur n'a jamais le code du client, le recours est possible tant que le devis est émis et non expiré.

  Le service métier ne lève que le contrôle qui bloque l'administrateur (rôle de la transition, délégation, règle
  « pas l'auteur », quatre yeux, code du client), garde tout le reste, et exécute l'action dans une seule
  transaction, sauf le compteur d'échecs.
- **Annonce.** Les vues annoncent `…OnBehalf` (liens du devis, du paiement, de la caisse et de la délégation ;
  gabarits HAL-FORMS de l'atelier) seulement quand l'action normale est refusée à un administrateur. Le front affiche
  le bouton secondaire « … au nom de … » d'après cette annonce, sans recalculer les règles, et ouvre la fenêtre
  partagée `OnBehalfDialog` (`@skyrocket/design-system`) : rappel de la personne remplacée, motif, code masqué,
  erreurs sur place, lien vers la page du code quand il n'est pas défini.
- **Quatre yeux.** Le recours lève la séparation des tâches quand c'est elle qui bloque l'administrateur (il a
  proposé la délégation, déclaré le paiement ou tenu la caisse) : choix de l'utilisateur. La trace porte alors
  `fourEyesLifted: true`, et l'historique affiche « contrôle à quatre yeux levé ». La base l'accepte seulement avec le
  motif du recours (`delegation_four_eyes_check`).
- **Traces.** L'événement d'audit habituel de l'action porte `onBehalf: true`, `onBehalfOf` (le rôle remplacé, ou
  `CLIENT`), `onBehalfReason` et `fourEyesLifted` ; l'acteur est l'administrateur. Les tâches fermées par l'action le
  sont avec l'issue `<ISSUE>_ON_BEHALF` (`APPROVED_ON_BEHALF`…). L'acceptation client ajoute au dossier de preuve
  cacheté une étape `method: ADMIN_ON_BEHALF`, qui dit que le client n'a pas saisi de code. Les historiques du devis,
  de la version, de la délégation, du paiement et de la caisse montrent « au nom de … — motif : … ».
- **Prévenir.** Le client reçoit le modèle `QUOTE_ACCEPTED_ON_BEHALF` sur son canal préféré ; le message ne contient
  pas le motif, qui peut être une note interne. Sans canal joignable, l'acceptation se fait quand même. Un valideur
  interne reçoit une tâche `INFORMATION_NOTICE` dans la file du rôle remplacé (ou des administrateurs, sans celui qui
  a agi), qui se termine à la main dans la corbeille.

## Conséquences

- Le recours est visible partout où l'action l'est : audit, dossier de preuve, historiques, corbeille. Un contrôle
  interne repère les recours par `onBehalf: true` dans l'audit.
- Chaque nouvelle validation coûte un chemin de plus : un `OnBehalfRequest` facultatif dans le service, l'appel à
  `AdminValidation.authorize` en premier, un lien ou gabarit `…OnBehalf`, la notification, et un bouton à l'écran.
- La rotation de `SKYROCKET_ADMIN_CODE_KEY` bloque le recours jusqu'à ce que chaque administrateur ait redéfini son
  code. L'action normale n'est pas touchée.
- Un administrateur qui connaît son code peut tout valider dans son locataire. Le motif, la trace et l'avis à la
  personne remplacée sont la contrepartie de ce pouvoir ; la Direction juridique valide la formulation du message au
  client ⚠️.

## Non couvert

- La connexion à l'espace client à la place du client (ADR-0042) : c'est une authentification, pas une validation.
- Les étapes automatiques : notifications de paiement signées, tâches planifiées, passage à la date de publication.
- Les actions que l'administrateur peut déjà faire lui-même (soumission, publication, décision sur une pièce,
  contrôle final du devis) : aucun bouton n'y est ajouté.
- La re-authentification Keycloak au moment de définir le code.

## Options écartées

1. **Page unique « Validations en attente » dans l'administration.** L'administrateur valide sans voir le dossier, et
   la page doit connaître tous les modules. L'acceptation client n'y figure pas, faute de tâche.
2. **Jeton de dérogation en deux temps** (obtenir un jeton avec le code, puis appeler l'action avec un en-tête). Deux
   requêtes, et un code ou un jeton qui circule en en-tête. Le champ du corps garde une seule requête avec sa
   précondition ETag.
3. **Code partagé par le locataire.** Plus simple à distribuer, mais aucune trace ne dirait qui a agi, et un départ
   oblige à changer le code de tous.

## Références

- Composant : `org.AdminCodeService` (code), `org.AdminValidation` (`authorize`, `notice`), `OnBehalfRequest`,
  `OnBehalfGrant`.
- Migrations : `db/migration/org/V2026_12_31_1000__code_de_validation.sql`,
  `V2026_12_31_1010__decision_au_nom_de.sql`.
- Contrats : `GET`/`PUT /api/v1/me/validation-code`, `DELETE /api/v1/users/{username}/validation-code`, champ
  `onBehalf` des actions de la table de la conception.
- Écrans : `OnBehalfDialog` (`@skyrocket/design-system`), page « Mon code de validation » (`mfe-admin`), boutons de
  `mfe-subscription`, `mfe-product-studio` et `mfe-admin`.
