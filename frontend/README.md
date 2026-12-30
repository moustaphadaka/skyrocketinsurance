# Frontend du back-office

Shell et microfrontends React 19 du back-office (§8.5 du plan directeur, ADR-0014), dans un espace de travail
pnpm piloté par Nx.

| Dossier | Contenu |
|---|---|
| `apps/shell` | Hôte Module Federation (port 3000) : connexion OIDC, navigation selon le rôle, langue, thème, chargement des microfrontends |
| `apps/mfe-product-studio` | Usine à produits (port 3001) : expose `./App` ; catalogue publié (`/produits/catalogue`) et atelier (`/produits/atelier`) : création de produit, éditeurs de la définition et du modèle tarifaire (variables, tables de décision, étapes dont le tarif minimum RC du pack, l'ajustement en pourcentage et le court terme, durée et options de fractionnement, jeux de tests avec prime TTC facultative, tests de propriétés), bilan des tests et des propriétés, export et import Excel des jeux de tests (devis de référence), simulateur avec trace (coefficients compris), quittance du pack juridictionnel (coût de police, taxes, arrondi, total TTC) et échéancier, pack en vigueur dans l'onglet Tarification, export et import Excel de chaque table de décision, onglet Comparaison (non-régression entre deux versions, cas par cas), contrôles, circuit de visas en HAL-FORMS, historique |
| `apps/mfe-admin` | Administration (port 3002, rôles `TENANT_ADMIN` et `PLATFORM_ADMIN`) : expose `./App` ; référentiels communs (`/administration/referentiels`) : listes, éléments d'une juridiction avec recherche et navigation dans la hiérarchie, statut « à valider », export Excel et, pour `PLATFORM_ADMIN` seulement, import d'un classeur qui remplace la liste |
| `apps/mfe-tasks` | Corbeille de tâches (port 3003, tous les rôles métier) : expose `./App` ; `/taches` : onglets « À traiter » (tâches attribuées et à prendre dans mes files, par échéance, pastille « En retard »), « Terminées » (issue et commentaire) et, pour `TENANT_ADMIN`, « Toutes » ; actions Prendre, Rendre et Terminer selon les liens de l'API ; lien vers l'objet (version de produit, délégation) ; création d'une tâche libre pour une file ou une personne. Le shell affiche « Tâches (n) », relu toutes les 60 s, à chaque navigation et quand la corbeille signale un changement |
| `apps/mfe-subscription` | Souscription (port 3004, `UNDERWRITER`, `BROKER`, `TENANT_ADMIN`) : expose `./App` ; `/souscription/clients` : recherche d'un client par nom (même mal orthographié), téléphone ou numéro de pièce, gardée dans l'adresse (`?q=`), avec les raisons de chaque correspondance ; fiche (identité, contacts, pièces, adresse, KYC expliqué, consentements en vigueur à accorder ou retirer sous `If-Match`, historique) ; création avec vérification des doublons (« Ce client existe peut-être déjà », « Ouvrir la fiche », « Créer quand même ») et modification sous `If-Match` ; erreurs 400 sous leur champ ; « Nouveau devis » depuis la fiche (`/souscription/devis/nouveau?client=`) : produit publié, formule et options, une saisie par variable de l'offre, date d'effet ; page du devis (`/souscription/devis/:id`) : actions selon ses liens (enregistrer, tarifer, comparer les formules, émettre, réviser, abandonner), prix figé par garantie avec quittance et échéancier, lecture seule une fois émis avec sa validité, nouveau prix montré si l'émission le refuse, rechargement proposé sur 412, historique et révisions ; règles de souscription déclenchées, état « Renvoyé » (niveau) ou « Refusé » (motif de l'exclusion ou de l'arbitre), arbitrage du renvoi pour qui en a la délégation (accord avec commentaire facultatif, refus avec motif obligatoire), remise refusée au-delà de la délégation sous sa variable ; liste `/souscription/devis` filtrée par état et « Mes devis », devis du client sur sa fiche ; liste `/souscription/contrats` et page du contrat (`/souscription/contrats/:id`) : documents, attestation, historique des transactions avec leurs avenants, suspension, remise en vigueur (report du terme), résiliation et annulation simulées puis confirmées, duplicata des conditions particulières ou de l'attestation, selon les gabarits du contrat (ADR-0006) ; avenant simulé puis confirmé (ADR-0046) ; section « Renouvellement » : proposition du terme suivant sur les seules conditions de vente, simulée puis proposée, et non-renouvellement avec motif ; portefeuille `/souscription/renouvellements` « À renouveler » pour l'agent et l'administrateur (ADR-0047) ; relances de chaque quittance (« Relancée le … (J-30) »), étape de sa procédure de non-paiement et suite prévue, avis de mise en demeure à télécharger, et page `/souscription/impayes` « Impayés » pour l'agent et l'administrateur, triée par retard (ADR-0048) |
| `apps/mfe-docai-review` | Console de revue des pièces (port 3005, `UNDERWRITER`, `TENANT_ADMIN`) : expose `./App` ; `/revue-pieces` : onglets « À vérifier » (pièces que l'IA n'a pas validées seule) et « Audit » (validations automatiques tirées pour l'audit, `?file=audit`), par échéance avec la pastille « En retard », le client, le devis et le motif ; page de revue d'une pièce (`/revue-pieces/devis/:quoteId/pieces/:pieceId`) |
| `packages/api-client` | Types générés depuis `contracts/openapi`, client `fetch`, erreurs RFC 9457, exécution des gabarits HAL-FORMS (`If-Match`, `Idempotency-Key`) ; fixtures de test sous `@skyrocket/api-client/testing` |
| `packages/auth` | Session OIDC (oidc-client-ts, code + PKCE), rôles métier |
| `packages/design-system` | Variables CSS, thème par locataire, composants (`Button`, `MoneyText`, `StatusBadge`…) |
| `packages/i18n` | Français et anglais, formats des montants et des dates, adaptateur React (`@skyrocket/i18n/react`) |
| `packages/questionnaire` | Questionnaire dynamique (§5.1) : modèle, conditions d'affichage, contrôle et conversion des réponses, formulaire accessible par étape (`QuestionnaireForm`) et textes fr/en ; partagé par la souscription et l'aperçu mobile de l'atelier |
| `packages/mfe-runtime` | Contrat des props d'un microfrontend, limite d'erreur `RemoteBoundary` et événement `skyrocket:tasks-changed` (`notifyTasksChanged`) par lequel la corbeille fait relire le compteur du shell |

Les paquets internes sont consommés en source (pas de build séparé). Un microfrontend n'importe jamais un autre
microfrontend : il reçoit du shell `apiBaseUrl`, `locale`, `getAccessToken`, `basePath` et les rôles de
l'utilisateur (`roles`, pour adapter l'interface ; l'API vérifie elle-même chaque droit).

## Prérequis

Node.js 22.12 ou plus récent et pnpm 10 (`corepack enable` suffit : la version est fixée par `packageManager`).

```bash
pnpm install
```

## Développer

Backend et Keycloak locaux : voir [infra/docker-compose](../infra/docker-compose/README.md) (utilisateurs `dt`,
`dj`, `porteur` et `adm` pour l'usine à produits, `plateforme` pour l'administration des référentiels, mot de
passe `skyrocket`).

```bash
pnpm --filter @skyrocket/mfe-product-studio dev
```

```bash
pnpm --filter @skyrocket/mfe-admin dev
```

```bash
pnpm --filter @skyrocket/mfe-tasks dev
```

```bash
pnpm --filter @skyrocket/mfe-subscription dev
```

```bash
pnpm --filter @skyrocket/mfe-docai-review dev
```

```bash
pnpm --filter @skyrocket/shell dev
```

Puis ouvrir http://localhost:3000. Un microfrontend peut aussi s'ouvrir seul, sur http://localhost:3001,
http://localhost:3002, http://localhost:3003, http://localhost:3004 ou http://localhost:3005 (sans session : les appels protégés de l'API répondent 401).

Variables de build (préfixe `PUBLIC_`) : `PUBLIC_API_BASE_URL` (défaut `http://localhost:8080`),
`PUBLIC_OIDC_AUTHORITY` (défaut `http://localhost:8180/realms/skyrocket`), `PUBLIC_OIDC_CLIENT_ID`,
`PUBLIC_APP_URL`, `PUBLIC_PRODUCT_STUDIO_URL`, `PUBLIC_ADMIN_URL`, `PUBLIC_TASKS_URL`, `PUBLIC_SUBSCRIPTION_URL` et
`PUBLIC_DOCAI_REVIEW_URL` (adresses des distants, défauts `http://localhost:3001` à `http://localhost:3005`) et, pour un distant, `PUBLIC_SHELL_URL` (seule origine autorisée par son serveur de développement).

## Vérifier

```bash
pnpm verify
```

Tests (Vitest, Testing Library, MSW), vérification des types (TypeScript strict) et builds de production.

```bash
pnpm --filter @skyrocket/api-client generate
```

Régénère les types après une modification des contrats ; `check-generated` (lancé en intégration continue)
échoue s'ils ne sont plus à jour.

Contrôles dans Chromium sur les builds de production (après `pnpm build`, Chromium installé par
`pnpm exec playwright install chromium`) :

```bash
pnpm budget
```

Budgets de poids : JavaScript chargé à l'ouverture du shell ≤ 150 Ko gzip, à l'ouverture de chaque microfrontend
(usine à produits, administration, corbeille de tâches, puis souscription) ≤ 250 Ko.

```bash
pnpm check:recovery
```

Panne d'un microfrontend : « Module indisponible » sans perdre la navigation, puis « Réessayer » remonte le module
une fois le distant revenu.

```bash
pnpm e2e:circuit
```

Circuit produit de bout en bout sur la pile locale réelle (PostgreSQL et Keycloak de `infra/docker-compose`,
backend en profil `dev` sur le port 8080, builds de production) : `dt` crée un produit `E2E-<horodatage>`, saisit
une définition (RC de catégorie fiscale `AUTO_RC`) puis un modèle tarifaire (variable `puissanceFiscale`, table
`RC_BASE`, étape de la garantie RC terminée par le tarif minimum RC du pack, deux jeux de tests dont l'un attend la
prime TTC) qui passent les neuf contrôles, vérifie « 2 tests sur 2 réussis », exporte les jeux de tests en Excel
et les réimporte tels quels (« Import réussi : 2 jeux de tests. »), ajoute la propriété « la prime ne diminue pas
quand la puissance augmente » (5 ; 10 ; 15), respectée, vérifie le simulateur (150 000 FG pour
10 CV) et la quittance du pack GN 2026.1 de développement (174 300 FG TTC), exporte la table `RC_BASE` en Excel et
la réimporte telle quelle, ajoute le fractionnement (annuel, ou semestriel majoré de 5 %) et vérifie qu'en
semestriel l'échéancier compte deux échéances dont la somme est la prime TTC, puis soumet ; `dt` ne voit pas
la revue juridique de sa version dans sa corbeille ; `dj` y trouve « Revue juridique de … » (file Juriste, à
prendre, avec son échéance), dont le lien ouvre la version, et donne le visa juridique ; la revue passe alors
dans ses tâches « Terminées » (Approuvée) ; `porteur` donne le visa de l'assureur porteur ; `adm` publie. Le
catalogue doit afficher le produit et l'historique chaque étape ; plus aucune tâche de la version n'est ouverte
(vue « Toutes » de `adm`) ; enfin `dt` crée la version suivante, dont la comparaison avec la version publiée
montre deux cas inchangés. Le script sert lui-même le shell (port 3000), l'usine à produits (port 3001) et la
corbeille (port 3003), sauf si `E2E_SHELL_URL` désigne un shell déjà servi ; une ligne ✔ ou ✘ par étape, code
de sortie non nul en cas d'échec.

```bash
pnpm e2e:referentials
```

Référentiels communs sur la même pile : `plateforme` ouvre Administration → Référentiels, consulte le découpage
administratif de la Guinée (46 éléments, à valider), descend dans Conakry (5 communes), exporte la liste en Excel
et la réimporte telle quelle ; `adm` consulte et exporte la liste sans pouvoir l'importer. Le script sert
lui-même le shell (port 3000) et l'administration (port 3002), sauf si `E2E_SHELL_URL` désigne un shell déjà
servi.

```bash
pnpm e2e:organization
```

Organisation et délégations sur la même pile, remise à zéro, avec le vrai Keycloak : `adm` arrive sur
Administration → Organisation (7 organisations pour SkyRocket Guinée), crée l'agence `AG-MATOTO` sous le siège,
puis l'utilisateur `agent.matoto` (souscripteur, mot de passe temporaire montré une fois) ; il lui propose une
délégation (Auto Particulier Guinée, 400 000 000, remise 20 %, renvoi 1, émission) sans pouvoir l'approuver,
et ne voit pas la tâche d'approbation dans sa corbeille ; `adm2` y trouve « Approuver la délégation de
agent.matoto », dont le lien ouvre ses délégations, l'approuve, puis vérifie qu'une remise de 18 % est refusée
(la convention la borne à 15 %) et qu'une émission de 350 000 000 est autorisée (limite 400 000 000, délégation
de l'utilisateur) ; la tâche n'est alors plus à traiter. Le script sert lui-même le shell, l'administration et
la corbeille, sauf si `E2E_SHELL_URL` désigne un shell déjà servi.

```bash
pnpm e2e:subscription
```

Clients sur la même pile, remise à zéro, avec le vrai Keycloak : `agent` (souscripteur) ouvre Souscription,
crée Mamadou DIALLO (+224 622 12 34 56, né le 12 mars 1985, carte d'identité guinéenne valide, traitement des
données et communications commerciales accordés) dont la fiche montre KYC « Identifié », puis le retrouve en
cherchant « Mamadou Dialo » (nom approché) et « 622 12 34 56 » (téléphone) ; `courtier` saisit le même client,
reçoit l'alerte « Ce client existe peut-être déjà » qui cite la fiche existante, l'ouvre et y retire le
consentement aux communications commerciales : l'historique montre l'accord de `agent` puis le retrait. Puis
`agent` établit depuis la fiche un devis Auto Particulier Guinée (Tiers, 7 CV essence, Conakry), le tarife (prime
TTC et échéancier), compare les trois formules, l'émet (référence `DEV-<année>-… R1`, « Valable jusqu'au », saisie
figée, historique), le révise (R2 en brouillon, R1 « Remplacé »), passe à 9 CV, tarife et émet R2 ; la liste des
devis montre R1 « Remplacé » et R2 « Émis ». Enfin, sur un nouveau devis, `agent` demande 12 % de remise
(« Remise commerciale (%) » à -12) : la tarification est refusée sous le champ, au-delà des 10 % de sa délégation ;
10 % passe. Une valeur vénale de 200 000 000 renvoie le devis au niveau 2 (« Renvoyé », règles affichées) sans lui
offrir « Accorder le renvoi » ; `souscripteur` trouve « Renvoi du devis … (niveau 2) » dans sa corbeille, ouvre le
devis et accorde le renvoi avec un commentaire ; `agent` émet le devis, dont l'historique montre le renvoi puis
l'accord. Le parcours se poursuit jusqu'au contrat émis, à son attestation et à l'espace client (voir l'en-tête du
script) ; enfin, `agent` change l'immatriculation du contrat par avenant depuis sa page (ADR-0046) : la simulation
annonce une nouvelle attestation, qui porte la nouvelle plaque après confirmation, et l'historique montre l'avenant.
`agent` prépare ensuite le renouvellement depuis la même page (ADR-0047) : la simulation montre le terme 2, sa
période, la tacite reconduction et les primes TTC des deux termes ; une fois proposé, la section dit « Proposée »,
l'échéance « Renouvellement — échéance 1 sur … » apparaît aux quittances et le contrat figure au portefeuille « À
renouveler ».
Le script sert lui-même le shell, la souscription (port 3004) et la corbeille, sauf si `E2E_SHELL_URL` désigne un
shell déjà servi.

```bash
pnpm e2e:mcp
```

Agent IA par le serveur MCP, sur la même pile après `pnpm e2e:subscription`, la passerelle `agent-gateway` démarrée
(port 8081) : un `POST /mcp` sans jeton reçoit 401 et l'adresse des métadonnées de ressource protégée, qui
désignent Keycloak ; `agent` se connecte dans Chromium avec le client `skyrocket-mcp` (code d'autorisation, PKCE
S256, paramètre `resource`) et le jeton obtenu vise la passerelle. Un jeton d'une autre application est refusé. Le
client MCP TypeScript officiel liste les 13 outils, tous `read` ou `low`, puis trouve Auto Particulier Guinée, lit
son offre, retrouve Mamadou DIALLO par « 622 12 34 56 », crée un devis (rejoué avec la même clé sans doublon), le
tarife (prime totale en GNF, émission réservée à un utilisateur), compare les formules et liste les pièces qui
manquent. Avec le même jeton, l'émission envoyée directement au cœur est refusée (403 `AGENT_ACTION_NOT_ALLOWED`,
piste `ASK_A_HUMAN`). La ressource `glossary://terms` traduit `quote` par « Devis ». Enfin, le prompt
`souscrire_assurance_auto` cite chaque outil du parcours et ce qui revient à un utilisateur ; sans la formule, il est
refusé (-32602). Variables : `E2E_GATEWAY_URL` (par défaut `http://localhost:8081`), `E2E_API_URL`, `E2E_PASSWORD`,
`E2E_TIMEOUT`.

```bash
pnpm e2e:arazzo
```

Workflows Arazzo (ADR-0044), sur la même pile après `pnpm e2e:subscription`, avec l'outillage de `tools/arazzo`
installé (`npm ci` dans ce dossier). Le script lit le catalogue `GET /arazzo`, vérifie chaque document contre
`/openapi/all.json`, puis exécute les workflows tels quels avec les jetons d'`agent`, `adm` et `courtier` (mot de
passe, client `skyrocket-dev-cli`) : `agent` prépare et tarife un devis Tiers pour Mamadou DIALLO (plaque
`RC-7310-GN`, 7 CV), compare les formules, l'émet et le fait accepter par le code reçu par SMS (boîte de
développement) ; les trois pièces valides sont déposées par l'API ; `agent` déclare le virement, `adm` le valide,
`agent` émet le contrat dès les pièces validées et l'attestation est valide, à la plaque du devis. Sur ce contrat
(ADR-0006), `agent` le suspend à J+10, le remet en vigueur à J+20 en reportant le terme de 10 jours, puis le résilie
dès aujourd'hui pour vente du véhicule après simulation de la ristourne : l'historique compte les quatre transactions
et leurs avenants, la vérification publique de l'attestation dit REVOKED, et la couverture du jour, telle que connue
avant la résiliation, reste IN_FORCE ; `agent` en délivre un duplicata des conditions particulières. `agent` souscrit
ensuite un second contrat qui prend effet à J+5 et l'annule pour erreur d'émission : la prime TTC est remboursée,
l'attestation est REVOKED et la couverture VOID à sa date d'effet. Un troisième contrat, payé en quatre échéances
trimestrielles (ADR-0045), voit sa deuxième échéance encaissée par virement validé ; `agent` le modifie par avenant
dès aujourd'hui (7 → 9 CV, `modifierContrat`, ADR-0046) : la prime complémentaire est émise, les échéances 3 et 4 ne
changent pas, et elle est encaissée par virement validé ; puis il le résilie : les échéances 3 et 4 sont annulées et
le remboursement simulé est émis, puis enregistré par `adm` ; avant la résiliation, l'assuré ne veut pas le
renouveler (`nePasRenouveler`, ADR-0047). Un quatrième contrat, annuel, est renouvelé (`renouvelerContrat`) avec une
remise de 5 % : l'échéance du terme 2 est payée par virement validé et le contrat passe au terme 2 (transaction
`RENEWAL`, attestation de la nouvelle période « Pas encore en vigueur »). Un cinquième contrat, trimestriel, reste
impayé (ADR-0048) : `adm` joue la passe des impayés à des dates futures par la route de dev — relance J-30 et avis
au client, relance J+1 et tâche « Prime à relancer » de `agent`, mise en demeure à J+10 avec son avis PDF, garantie
suspendue (`UNPAID_PREMIUM`) trente jours après, contrat résilié pour non-paiement dix jours plus tard, échéances 3 et
4 annulées et tâche fermée. `courtier` prépare,
fait accepter et transmet son devis ; `agent` le prend en charge. Enfin, `accepterDevis` rejoué sur un devis déjà
accepté s'arrête à l'étape fautive avec le détail du cœur. Variables : `E2E_API_URL`, `E2E_PASSWORD`,
`E2E_TIMEOUT`.
