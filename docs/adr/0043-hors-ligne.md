# ADR-0043 — Parcours mobile hors ligne : coffre chiffré, brouillons, synchronisation et service worker

- **Statut** : acceptée
- **Date** : 2026-12-29
- **Décideurs** : Direction Technique, distribution (réseau d'agents), sécurité, conformité, architecte
- **Plan directeur** : §8.5 (hors ligne : « IndexedDB chiffrée pour les brouillons et les pièces en attente »,
  budget de poids des écrans), §5.1 (devis), décision n°6 (web mobile d'abord, application native en P2) ;
  ADR-0012 (pièces du dossier), ADR-0031 (devis), ADR-0037 (paiements hors ligne, au sens « hors passerelle »)

## Contexte

En Guinée, les agents et les apporteurs vont chez le client avec un téléphone d'entrée de gamme. Le réseau mobile y est
souvent coupé ou trop lent pour charger une application, et la batterie comme le stockage sont limités. Jusqu'ici, le
back-office exigeait le réseau à chaque écran : sans connexion, l'agent notait le devis sur papier et le ressaisissait
au bureau. Le plan directeur demande que le devis et ses pièces se saisissent sans réseau puis partent seuls au retour
de la connexion. Les données d'un client (nom, téléphone, pièce d'identité) ne doivent pas rester en clair sur un
téléphone qui peut être perdu, volé ou prêté.

## Décision

- **Coffre chiffré `@skyrocket/offline`.** Les données hors ligne vivent dans la base IndexedDB `skyrocket-offline`.
  Chaque utilisateur a sa clé AES-GCM 256, générée non exportable et gardée dans IndexedDB : le navigateur ne la rend
  jamais en clair. Chaque écriture tire un IV aléatoire de 12 octets. Les données associées
  « utilisateur|type|identifiant » lient chaque enregistrement à sa place, si bien qu'une copie sous un autre
  utilisateur ou un autre identifiant ne se déchiffre plus. Les pièces sont des blobs chiffrés de la même manière. Seuls
  le type MIME et la date d'écriture restent en clair. Un enregistrement illisible est écarté de la liste au lieu de la
  bloquer. Un autre utilisateur du même appareil ne voit pas les brouillons du premier. La déconnexion efface le profil
  hors ligne mais pas le coffre : des brouillons non envoyés ne doivent pas disparaître.
- **Session hors ligne du shell.** À chaque session en ligne, le shell garde un profil (identifiant, nom
  d'utilisateur, rôles, date) dans le localStorage, sans aucun jeton. Ce profil vaut 7 jours. Sans réseau et sans session
  valide, le shell rouvre le back-office avec ce profil. Aucune API n'est alors appelée, et un bandeau dit que les
  saisies restent sur l'appareil. En ligne, le profil ne remplace jamais une connexion.
- **Lectures gardées.** Le catalogue, l'offre de vente d'une version et la fiche client lues en ligne sont gardés au
  coffre (`catalog`, `offer:CODE:VERSION`, `party:ID`). Hors ligne, l'écran les relit du coffre ; une donnée jamais lue
  en ligne donne « Non disponible hors ligne ». Une panne réseau en ligne retombe aussi sur le coffre, mais un refus du
  serveur n'est jamais masqué.
- **Brouillon de devis.** Hors ligne, « Enregistrer » garde le devis au coffre au lieu de l'envoyer. Le brouillon
  contient la saisie, la requête prête à partir et l'heure de saisie. Le contrôle local reste celui d'en ligne (format
  des nombres, questionnaire) ; un refus du serveur à l'envoi rend le brouillon « À corriger ». Sa saisie se reprend
  avec les erreurs du serveur sous les champs.
- **Pièces capturées.** Le champ de fichier ouvre l'appareil photo (`capture="environment"`). Une photo est réencodée
  en JPEG (plus grand côté 1600 px, qualité 0,8), sauf une photo JPEG ou PNG déjà dans ces dimensions et de 1,5 Mo au
  plus, gardée telle quelle. Un PDF reste tel quel. Une pièce de plus de 10 Mo une fois préparée, une photo illisible ou
  un autre format sont refusés à l'écran.
- **Date de saisie côté serveur.** La création d'un devis accepte `capturedOfflineAt`. Le serveur refuse une date de
  plus de 5 minutes dans le futur (horloge de l'appareil) ou de plus de 30 jours, puis la garde sur le devis et dans
  l'historique. Le devis affiche « Saisi hors ligne le … ». La date n'est pas recopiée sur une révision.
- **Synchronisation.** Au retour du réseau, puis toutes les 60 s tant qu'il reste du travail, et sur « Synchroniser
  maintenant », les brouillons partent du plus ancien au plus récent. La clé d'idempotence du devis est l'identifiant
  du brouillon suivi de l'heure de sa saisie, celle d'un dépôt est l'identifiant de la pièce : un envoi coupé puis
  rejoué ne crée pas de doublon. Le serveur garde aussi la réponse d'un refus sous sa clé ; un brouillon corrigé
  change d'heure de saisie, donc de clé, et repart. Un 401, une panne (réseau, 5xx, 408, 429) ou une réponse « à
  réessayer » (le même envoi encore en cours depuis un autre onglet) arrête la tournée sans rien perdre. Un autre 4xx
  rend le brouillon « À corriger », ou la pièce « Refusée » avec le motif du serveur, et rien de refusé n'est renvoyé. Un devis créé dont des
  pièces restent à envoyer est « Envoi partiel ». Un brouillon entièrement envoyé quitte le coffre, et un lien vers
  son devis reste 7 jours sur la page « Brouillons ».
- **Page « Brouillons ».** Elle liste les brouillons et leur état (en attente, à corriger, envoi partiel), les devis
  envoyés, les clients récents (les 10 fiches gardées) pour commencer un devis sans réseau et la suppression
  confirmée. L'entrée de navigation compte les brouillons.
- **Service worker du shell (`public/sw.js`).** Il est inscrit en production seulement.
  - Navigations : réseau d'abord, puis la page gardée.
  - Fichiers `/static/` du shell et des distants (noms empreints) : cache d'abord.
  - `mf-manifest.json` et `remoteEntry.js` des distants : réseau d'abord.
  - `/api/` et `/dev/` : jamais gardés.
  - Toute autre origine : laissée au navigateur.

  À l'installation, le service worker garde les fichiers de `dist/manifest.json` (Rsbuild `output.manifest`). Le
  message `WARM`, envoyé à chaque ouverture, garde ceux du `mf-manifest.json` de chaque distant. Il retire les fichiers
  d'une version précédente quand le manifeste de leur origine a pu être lu. Les fichiers des distants sont relus en
  CORS : une réponse opaque compterait plusieurs mégaoctets dans le quota de Chromium.

## Conséquences

- Un agent qui a ouvert le back-office une fois en ligne peut, sans réseau, rouvrir l'application, saisir un devis pour
  un client récent, photographier ses pièces et retrouver ses brouillons. Le devis part seul au retour du réseau.
  Le parcours `pnpm e2e:offline` le vérifie dans Chromium sur la pile réelle :
  - le bandeau s'affiche ;
  - le brouillon et sa pièce sont gardés ;
  - IndexedDB ne contient ni le nom du client ni les octets du spécimen ;
  - la page rechargée hors ligne s'ouvre alors que les serveurs du shell et de la souscription sont arrêtés ;
  - le devis envoyé montre « Saisi hors ligne le … » et la pièce d'identité « Validée ».
- Le chiffrement protège les fichiers d'IndexedDB lus hors du navigateur (copie, sauvegarde, autre profil). Il ne
  protège pas d'une personne qui ouvre le navigateur de l'agent dans les 7 jours du profil : la clé est utilisable par
  la page. Le verrouillage de l'appareil reste la première protection, et la déconnexion ferme la session hors ligne.
- En production, les fichiers `/static/` des distants doivent porter `Access-Control-Allow-Origin` (comme leur
  `mf-manifest.json`, déjà lu en CORS par Module Federation). Sans cet en-tête, ils restent servis, mais pas gardés.
- `sw.js` n'est pas empreint et le navigateur ne le réinstalle qu'à sa modification : un changement de stratégie
  passe par un nouveau nom de cache (`skyrocket-shell-v2`), l'activation effaçant les anciens.
- Un build de production ouvert dans le navigateur sur `localhost:3000` (`rsbuild preview`, builds servis par les
  parcours E2E) laisse le service worker inscrit pour cette origine. Sous `rsbuild dev`, il servirait depuis son cache des fichiers `/static/` sans empreinte,
  donc périmés après un changement de code. Le rechargement à chaud de ces fichiers ne correspond plus au serveur et
  recharge la page en boucle. La page de développement porte donc un script en ligne
  (`apps/shell/dev/retire-service-worker.js`) qui retire le service worker et ses caches `skyrocket-shell-*`, puis
  recharge une seule fois si la page en dépendait. La page vient toujours du réseau : le script agit même quand les
  autres scripts viennent encore du cache.
- Hors ligne, aucune tarification : le prix est calculé par le serveur à la synchronisation, et l'agent n'annonce pas
  de prix au client sans réseau.
- La clé du coffre est liée au navigateur de l'appareil : effacer les données du site efface les brouillons non
  envoyés. La page « Brouillons » et le bandeau le rappellent implicitement en montrant ce qui reste à partir.

## Reportés

- création d'un client hors ligne (dédoublonnage à la synchronisation) ;
- tarification indicative hors ligne ;
- synchronisation en arrière-plan par Background Sync, onglet fermé ;
- verrou de l'application par code local ;
- effacement à distance des brouillons d'un appareil perdu ;
- application native (P2).
