# ADR-0030 — Clients : recherche tolérante, doublons reconnus, consentements en ajout seul et KYC calculé

- **Statut** : acceptée
- **Date** : 2026-12-24
- **Décideurs** : Direction Technique, Direction Juridique, direction commerciale, architecte
- **Plan directeur** : §5.1 (parcours de bout en bout, « identification du client »), §1.2 R4 (vente numérique),
  §1.3 (réalités du terrain), §8.8 (sécurité, vie privée), ADR-0024 (journal d’audit), ADR-0028 (organisation)

## Contexte

La souscription commence par le client. Sur le terrain, un agent ou un courtier le cherche avant de le créer, et
les noms se saisissent de mémoire ou à l'oreille : « Diallo » devient « Dialo », « Thierno » devient « Tierno »,
le même nom s'écrit avec ou sans accent, le prénom et le nom s'inversent. Les noms les plus portés (Diallo, Bah,
Barry, Camara, Sow, Condé) font beaucoup d'homonymes. Le téléphone mobile est l'identifiant le plus fiable, mais
il se saisit sous des formes variées (« 622 12 34 56 », « 00224 622… », « +224622… »).

Un doublon disperse les contrats, les quittances et les sinistres d'une même personne et fausse le contrôle des
cumuls. Une création refusée à tort, à l'inverse, bloque une vente devant le client. La loi de protection des
données de chaque pays (Guinée L/2016/037/AN, Sénégal 2008-12, Côte d'Ivoire 2013-450) et la vente numérique
(R4) demandent la trace des consentements recueillis.

## Décision

- **Module `party` et modèle.** Un module Spring Modulith « Clients », schéma `party`, isolé par locataire (RLS
  forcée). Une seule table `party` porte les personnes physiques (prénom, nom, date de naissance, sexe) et les
  organisations (raison sociale, forme juridique), avec une adresse unique au P0 (division administrative,
  adresse libre, coordonnées GPS, Plus Code) et la langue de communication (`fr`, `en`). Les pièces d'identité
  (`identifier` : type, pays, numéro, validité), les contacts (`contact` : téléphone ou e-mail, principal,
  WhatsApp) et les consentements (`consent`) sont des tables filles. Le type d'un client ne change pas.
- **Normalisation à l'entrée.** Un téléphone est ramené au format E.164 (« 00 » devient « + » ; un numéro sans
  indicatif prend celui de la Guinée, et les formes nationales sénégalaise et ivoirienne sont reconnues). Un
  numéro de pièce perd ses espaces, points, tirets et barres obliques et passe en majuscules. Une pièce (type,
  pays, numéro) n'appartient qu'à un client du locataire : la réutiliser rend 409 `RESOURCE_ALREADY_EXISTS` en
  nommant son titulaire.
- **Recherche trigramme et phonétique.** `POST /api/v1/parties/search` accepte un texte de 2 à 100 caractères :
  un téléphone (reconnu à sa forme) ou un numéro de pièce sort à l'identique ; un nom est comparé au nom plié
  (minuscules, sans accents, ponctuation réduite à des espaces) par similarité de trigrammes (`pg_trgm`) et par
  clés phonétiques (`dmetaphone` de `fuzzystrmatch`, une clé par mot d'au moins deux lettres). Le score est le
  plus grand de : 1 pour un téléphone ou une pièce identiques, la similarité, 0,8 × la part de clés communes.
  Vingt résultats au plus, chacun avec ses raisons (`PHONE`, `IDENTIFIER`, `NAME` à partir de 0,3 de
  similarité, `PHONETIC`). La recherche passe en POST pour garder noms et téléphones hors des adresses, des
  journaux d'accès et de l'historique du navigateur.
- **Limites de `dmetaphone`.** L'algorithme est conçu pour l'anglais. Il rapproche bien les doubles consonnes et
  les voyelles finales (Diallo et Dialo, Barry et Bari), moins bien les graphies propres aux langues de la région
  (« Ng », « Mb », « Gb », « Kp », « Tch » et « Ch », « Ou » et « W ») et pas du tout les translittérations
  concurrentes (Mohamed, Mouhamed, Muhammad). La similarité de trigrammes compense en partie. Une phonétique
  adaptée au pular, au malinké, au soussou et au wolof est reportée, à calibrer sur des recherches réelles.
- **Doublons reconnus explicitement.** `POST /api/v1/parties/duplicate-checks` et la création cherchent les
  fiches proches : même téléphone, même pièce, personne née le même jour au nom proche (similarité d'au moins
  0,6) ou de mêmes clés phonétiques, organisation au nom proche. La création refuse (409
  `PARTY_DUPLICATE_SUSPECTED`, message qui liste les candidats) tant que chaque candidat n'est pas déclaré vu
  dans `acknowledgedDuplicates`. L'écran fait la vérification avant de créer, affiche « Ce client existe
  peut-être déjà » avec un lien vers chaque fiche, puis « Créer quand même ». Les candidats reconnus sont
  journalisés avec la création. La fusion de deux fiches est reportée.
- **Consentements en ajout seul.** Chaque décision (finalité, accordé ou refusé, canal, horodatage du serveur,
  auteur) est une ligne nouvelle : rien ne se modifie ni ne s'efface. L'état en vigueur est la dernière décision
  par finalité. Trois finalités au P0 : traitement des données (obligatoire à la création), communications
  commerciales, traitement automatisé des pièces ; trois canaux : par l'intermédiaire, sur papier signé, en
  ligne. Un consentement s'ajoute sous `If-Match` et incrémente la version de la fiche.
- **KYC calculé.** Le niveau n'est pas stocké : il se calcule à la lecture, à la date du jour. `NONE` sans
  téléphone, `BASIC` avec un téléphone, `IDENTIFIED` avec une pièce d'identité en cours de validité adaptée au
  type de client (carte d'identité, passeport ou permis pour une personne ; RCCM ou NIF pour une organisation).
  `VERIFIED` est réservé à la vérification des pièces (IA documentaire et revue, phase 2). Une pièce qui expire
  fait baisser le niveau sans traitement planifié.
- **Visibilité au P0.** Les rôles de souscription (`UNDERWRITER`, `BROKER`) et l'administrateur du locataire
  voient et modifient tous les clients du locataire. Le journal garde le nom affiché du client, jamais ses
  téléphones ni ses numéros de pièce.
- **Écrans.** Le microfrontend `mfe-subscription` (port 3004, monté sous `/souscription`) porte la recherche, la
  fiche (identité, contacts, pièces, adresse, KYC expliqué, consentements et historique), la création et la
  modification. Le shell ne propose « Souscription » qu'aux trois rôles ci-dessus.

## Conséquences

- Un client se retrouve malgré une faute de frappe, une transcription à l'oreille ou un numéro saisi sans
  indicatif ; un homonyme se crée en connaissance de cause, avec la trace de qui l'a décidé.
- Les extensions `pg_trgm`, `unaccent` et `fuzzystrmatch` deviennent des prérequis de la base ; les index GIN
  sur le nom plié et les clés phonétiques tiennent la recherche à l'échelle d'un locataire du P0.
- Le contrôle du KYC avant émission (phase 2, règles de souscription) lira un niveau toujours à jour.
- Reportés : fusion de fiches, périmètre par organisation (un courtier ne verrait que ses clients, §3.3),
  plusieurs adresses, liste des divisions administratives dans le formulaire (le code se saisit au P0), phonétique
  adaptée aux langues de la région, droits des personnes (export, effacement) et rétention.

## Options écartées

| Option | Raison |
|---|---|
| Moteur de recherche dédié (OpenSearch) | Une infrastructure de plus pour un volume que PostgreSQL tient ; la RLS ne s'y applique pas. |
| Création bloquée dès qu'un doublon est possible | Les homonymes sont fréquents : la vente serait bloquée devant le client. La reconnaissance explicite garde la décision à l'intermédiaire et la trace. |
| Fusion automatique des doublons | Irréversible en pratique une fois des contrats rattachés ; à concevoir avec un circuit de validation. |
| Niveau de KYC stocké | Faux dès qu'une pièce expire ; exige un traitement planifié pour le recalculer. |
| Consentements en colonnes modifiables | Perdent la preuve de ce qui a été accordé, quand et par qui (R4). |
| Recherche en `GET` avec le texte dans l'adresse | Les noms et téléphones se retrouveraient dans les journaux d'accès et l'historique. |
| Tables séparées pour les personnes et les organisations | Doublerait la recherche et les doublons pour deux champs d'identité différents. |
