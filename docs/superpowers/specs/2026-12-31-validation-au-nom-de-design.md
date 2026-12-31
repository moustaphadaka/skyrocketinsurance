# Validation par l'administrateur « au nom de » — conception

Date : 2026-12-31. Demande de l'utilisateur, hors plan directeur, à traiter avant la suite de la phase 3 (3G).

## Intention

Toute action qui attend la validation d'une personne précise (le client qui saisit son code, la Direction juridique
qui donne son visa, un second administrateur…) peut se trouver bloquée : client sans téléphone, valideur absent,
agence avec un seul administrateur. L'utilisateur veut un **recours** : un administrateur du locataire valide **au
nom de** la personne attendue, avec **son propre code personnel**, défini à l'avance et conservé par le système. Le
recours ne se cache pas : il est tracé, motivé, et la personne remplacée en est prévenue.

Choix de l'utilisateur (31 décembre) :

- **toutes** les validations sont couvertes ;
- le code est **personnel à chaque administrateur**, stocké **haché** dans le système ;
- un **motif est obligatoire** ;
- la personne au nom de qui l'admin a validé est **prévenue par message** ;
- le recours se fait **depuis chaque écran** : un bouton « Valider au nom de… » à côté du bouton normal.

## Objectifs

1. Sur chaque écran de validation, un administrateur (`TENANT_ADMIN`) voit « Valider au nom de… » (ou « Refuser au
   nom de… ») **quand il ne peut pas faire l'action normalement**. Une fenêtre lui demande le motif et son code.
2. Le serveur vérifie le code, puis exécute l'action **comme si la personne attendue l'avait faite**. Les effets
   métier sont les mêmes (statut, tâches fermées, suites du circuit), avec la mention « par X au nom de Y ».
3. Chaque recours laisse une trace dans l'audit chaîné (qui, au nom de qui, quoi, motif, contrôle levé). Pour une
   acceptation client, il laisse aussi une étape dans le dossier de preuve cacheté, qui dit clairement que le client
   n'a pas saisi de code.
4. La personne remplacée est prévenue. Le client reçoit un message sur son canal préféré (SMS, WhatsApp, e-mail). Un
   valideur interne reçoit une tâche d'information dans sa corbeille.
5. Chaque administrateur définit et change son code dans l'administration. Un autre administrateur peut le remettre
   à zéro.

## Non-objectifs

- Se connecter à l'espace client à la place du client : la connexion par code (2N) est une authentification, pas une
  validation.
- Les étapes automatiques : notifications de paiement signées, tâches planifiées, passage à la date de publication.
- Les actions que l'administrateur peut **déjà** faire lui-même : soumission du produit (DT), publication,
  décision sur une pièce, contrôle final du devis. Aucun bouton n'est ajouté là.
- La re-authentification Keycloak au moment de définir le code. Le code est protégé autrement (voir plus bas).

## Anti-objectifs (ce qui ferait échouer la fonctionnalité même si elle marche)

- Un recours **indiscernable** d'une validation normale, dans l'audit, le dossier de preuve, l'historique ou les
  écrans.
- Un code qui apparaît en clair quelque part : base, journaux, audit, message d'erreur, URL ou en-tête.
- Un code devinable par essais : pas de limite, ou un compteur d'essais remis à zéro par une erreur.
- Un bouton visible pour qui n'est pas administrateur, ou montré quand l'action normale suffit.

## Validations couvertes

| Écran | Action (point d'API actuel) | Valideur attendu | Ce que le recours lève | Personne prévenue |
|---|---|---|---|---|
| Souscription, devis | Acceptation `POST /quotes/{id}/acceptance` | Client (code SMS, WhatsApp ou e-mail) | Le code du client ; l'envoi préalable du code n'est pas exigé | Client, par message |
| Souscription, devis | Renvoi accordé ou refusé `…/referral-approval`, `…/referral-rejection` | Souscripteur dont la délégation couvre le devis (`requireArbitrator`) | Le contrôle de délégation | Les souscripteurs (tâche) |
| Souscription, corbeille | Transmission prise en charge ou refusée `…/transfer-claim`, `…/transfer-rejection` | Souscripteur (`UNDERWRITER`), autre que l'auteur | Le rôle et la règle « pas l'auteur » | Les souscripteurs (tâche) |
| Atelier produit | Visa juridique, corrections ou rejet `…/legal-review/approve`, `…/request-changes`, `…/reject` | Direction juridique (`LEGAL_REVIEWER`) | Le rôle de la transition | Direction juridique (tâche) |
| Atelier produit | Visa ou corrections de l'assureur porteur `…/carrier-review/approve`, `…/request-changes` | Assureur porteur (`RISK_CARRIER`) | Le rôle de la transition | Assureur porteur (tâche) |
| Administration | Délégation ou convention approuvée ou rejetée `…/delegations/{id}/approve`, `…/reject` | Un **autre** administrateur | Le contrôle à quatre yeux | Les autres administrateurs (tâche) |
| Caisse et paiements | Paiement déclaré (virement, chèque) validé ou rejeté `…/payments/{id}/confirmation`, `…/rejection` | Un **autre** administrateur | Le contrôle à quatre yeux | Les autres administrateurs (tâche) |
| Caisse | Clôture de caisse approuvée `…/cash-sessions/{id}/approval` | Un **autre** administrateur | Le contrôle à quatre yeux | Les autres administrateurs (tâche) |

Les validations à venir (acceptation client d'un avenant ou d'un renouvellement, sinistres, bordereaux…) passeront
par le même mécanisme dès leur création. La règle est écrite dans l'ADR.

**Quatre yeux.** Quand l'administrateur qui valide au nom d'un autre est celui qui a proposé la délégation, déclaré
le paiement ou tenu la caisse, le recours est permis (choix de l'utilisateur). La trace porte alors
`fourEyesLifted: true`, et l'écran d'historique l'affiche : « contrôle à quatre yeux levé ».

## Le code de l'administrateur

- **Définition.** Page « Mon code de validation » de l'administration (`mfe-admin`). Le premier code se définit avec
  la session. Pour le changer, il faut le code actuel. Format : 6 à 12 chiffres, saisi deux fois.
- **Stockage.** Table du module `org`, isolée par locataire avec RLS comme les autres. Une ligne par utilisateur :
  empreinte, compteur d'échecs, date de fin de blocage, dates de création et de changement. L'empreinte est un
  HMAC-SHA-256 du code avec une clé serveur (`SKYROCKET_ADMIN_CODE_KEY`, variable d'environnement, comme
  `SKYROCKET_PORTAL_CODE_KEY`), puis BCrypt. Une copie de la base ne permet pas d'essayer les codes sans la clé.
- **Essais.** Après 5 codes faux de suite, le code est bloqué 15 minutes. L'échec est compté même quand la requête
  échoue (même principe que les codes d'acceptation : `noRollbackFor`). Un bon code remet le compteur à zéro.
- **Remise à zéro.** Un autre `TENANT_ADMIN` efface le code d'un administrateur depuis la page Utilisateurs (seuls les
  `TENANT_ADMIN` gèrent les utilisateurs aujourd'hui). L'administrateur en définit alors un nouveau. Un administrateur
  seul qui a oublié son code demande à l'exploitant de donner le rôle `TENANT_ADMIN` à un second utilisateur, ce qui
  est la procédure actuelle.
- **Trace.** Définition, changement, remise à zéro, échec et blocage entrent dans l'audit. Définir ou remettre à zéro
  un code ouvre une tâche d'information pour les autres administrateurs, pour qu'un code défini à leur insu se voie.
  Le code lui-même n'est jamais écrit.

## La demande « au nom de »

Chaque point d'API de la table accepte, dans son corps JSON, un objet facultatif :

```json
{ "onBehalf": { "reason": "Client sans téléphone, accord donné en agence le 31/12", "code": "48213907" } }
```

Il s'ajoute aux champs actuels (commentaire, motif de refus…). Sans `onBehalf`, rien ne change. Avec `onBehalf`, le
serveur :

1. exige le rôle `TENANT_ADMIN` ;
2. exige un motif de 10 à 500 caractères ;
3. vérifie que l'administrateur a un code, qu'il n'est pas bloqué et qu'il est juste ;
4. vérifie que le recours a un sens : l'action normale doit être **refusée** à cet administrateur. Si elle est permise,
   la réponse est une erreur `on-behalf-not-needed`, pour que les deux chemins ne se mélangent pas. L'acceptation client
   fait exception : l'administrateur n'a jamais le code du client, le recours y est donc toujours possible tant que le
   devis est émis ;
5. exécute l'action avec les mêmes contrôles d'état et la même précondition `If-Match` (ETag), en ne levant que le
   contrôle de la colonne « Ce que le recours lève » ;
6. trace, ferme les tâches de l'action comme d'habitude (résultat suffixé `_ON_BEHALF`), puis prévient la personne
   remplacée.

Tout cela se fait dans une seule transaction, sauf le compteur d'échecs.

**Composant partagé.** Un composant du module `org` (« OnBehalf », nom exact laissé au constructeur) vérifie le code et
le motif, et rend une autorisation à usage unique liée à l'action et à l'objet. Chaque service métier prend cette
autorisation en paramètre facultatif là où il appliquait le contrôle levé. Les modules restent séparés : le composant
ne connaît ni les devis ni les produits.

**Erreurs** (format Problem habituel, messages bilingues) :

- `admin-code-not-set` : définissez d'abord votre code ;
- `admin-code-invalid` : code faux, avec le nombre d'essais restants ;
- `admin-code-locked` : bloqué jusqu'à telle heure ;
- `on-behalf-reason-required` ;
- `on-behalf-not-needed` ;
- `access-denied` : pas administrateur.

**Actions HAL-FORMS.** Les vues (devis, version de produit, délégation, paiement, caisse) annoncent déjà leurs
actions possibles, par exemple `approveReferral`. Elles annoncent en plus `approveReferralOnBehalf` (et ainsi de
suite) quand l'acteur est administrateur et que l'action normale lui est refusée. Le front affiche le bouton d'après
cette liste, sans recalculer les règles.

## Traces

- **Audit.** L'événement habituel de l'action (`quote.referral_approved`…) porte en détail :
  - `onBehalf: true` ;
  - `onBehalfOf` (le rôle attendu, ou `CLIENT` avec l'identifiant de la partie) ;
  - `reason` ;
  - `fourEyesLifted` ;
  - l'administrateur, qui est l'acteur.
- **Dossier de preuve (acceptation client).** L'étape d'acceptation porte `method: ADMIN_ON_BEHALF`,
  l'administrateur, le motif et l'heure, à la place du code consommé. Le dossier reste chaîné et cacheté, et sa vue dit
  « Accepté par l'administrateur … au nom du client — le client n'a pas saisi de code ».
- **Historiques à l'écran.** Les historiques du devis, de la version, de la délégation et du paiement affichent
  « par Awa Diallo (admin) au nom de la Direction juridique — motif : … ».

## Prévenir

- **Client.** Un nouveau modèle de message bilingue versionné (`on_behalf.client`), envoyé sur le canal préféré de la
  partie. Il donne l'action, la référence du devis et le nom de l'administrateur. Il ne contient pas le motif, qui peut
  être une note interne (mon choix). Si la partie n'a aucun canal joignable (c'est souvent la raison du recours),
  l'acceptation se fait quand même, et l'audit note « client non prévenu : aucun canal ».
- **Valideur interne.** Une tâche d'information (nouveau type, par exemple `ON_BEHALF_NOTICE`) pour le rôle attendu
  (file du rôle), ou pour les autres administrateurs (file `TENANT_ADMIN`, sans l'administrateur qui a agi). Elle contient l'action, l'objet, l'administrateur et le motif, et se ferme par
  « Pris connaissance ».

## Écrans

- **Bouton.** À côté du bouton normal, visible seulement quand la vue annonce l'action `…OnBehalf`. Bouton secondaire
  libellé « Valider au nom de… » ou « Refuser au nom de… ».
- **Fenêtre.** Un composant partagé (bibliothèque front commune), aux libellés bilingues :
  - le rappel « Vous agissez au nom de : Direction juridique », ou « du client Mamadou Bah » ;
  - le motif, obligatoire ;
  - le code, champ masqué numérique ;
  - « Confirmer » ;
  - les erreurs affichées sur place : essais restants, blocage, code non défini avec un lien vers la page du code.
- **Administration.** Page « Mon code de validation » (définir ou changer), et action « Remettre à zéro le code » dans
  la fiche d'un autre utilisateur administrateur.

```
┌ Valider au nom de la Direction juridique ─────────┐
│ Visa juridique — Auto Essentiel v3                │
│ Motif *  [ DJ en congé, visa donné par téléphone ]│
│ Votre code de validation *  [ ••••••• ]           │
│                       [ Annuler ]  [ Confirmer ]  │
└───────────────────────────────────────────────────┘
```

## Contraintes

- Construction Maven, contrats OpenAPI à jour et conformes aux règles Spectral. Client d'API front régénéré
  (`check-generated`).
- Messages bilingues fr/en, comme partout. RLS par locataire pour la table des codes. Migration Flyway dans
  `db/migration/org`.
- La clé `SKYROCKET_ADMIN_CODE_KEY` vient de l'environnement seulement. Une valeur de développement est fournie par le
  profil `dev`, comme les autres clés.
- Tests : unitaires sur le composant (code juste, faux, bloqué, motif, « pas nécessaire ») ; intégration
  Testcontainers sur au moins un chemin par famille (acceptation client, circuit, quatre yeux) ; tests front de la
  fenêtre et du bouton. Les parcours E2E existants restent verts.
- Documentation : un ADR « Validation au nom de » qui pose la règle pour les validations à venir, ainsi que l'état
  d'avancement et le README.

## Approches considérées

1. **Bouton sur chaque écran et composant serveur partagé (retenue par l'utilisateur).** L'admin décide en voyant le
   contexte (le devis, ses pièces, la version du produit). Chaque validation existante gagne un chemin « au nom de »,
   et les futures validations recevront le même bouton. Coût : une quinzaine d'actions à compléter, une par une.
2. **Page unique « Validations en attente » dans l'administration.** Un seul écran, mais l'admin valide sans voir le
   dossier, et la page doit connaître tous les modules (couplage central). L'acceptation client n'y figure même pas,
   car elle n'ouvre pas de tâche. Écartée.
3. **Jeton de dérogation en deux temps** (obtenir un jeton avec le code, puis appeler l'action normale avec un en-tête).
   C'est une variante serveur de l'approche 1 : même écran, deux requêtes, et un code ou un jeton qui circule en
   en-tête. Écartée au profit d'un champ du corps, qui garde une seule requête avec sa précondition ETag (mon choix).

## Laissé au constructeur

- Les noms exacts du composant, des types, du modèle de message et du type de tâche.
- Le schéma `OnBehalf` partagé entre les fichiers OpenAPI, ou répété dans chacun, selon ce que permettent les règles
  Spectral du dépôt.
- L'ordre des tâches. Je suggère : code et composant d'abord, puis acceptation client, renvoi et transmission, circuit
  produit, quatre yeux (délégations, paiements, caisse), puis écrans et documentation.
