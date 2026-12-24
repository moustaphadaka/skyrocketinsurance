# ADR-0031 — Devis : une ligne par révision, prix figé, re-tarification à l'émission et expiration calculée

- **Statut** : acceptée
- **Date** : 2026-12-24
- **Décideurs** : Direction Technique, Direction Juridique, direction commerciale, actuariat, architecte
- **Plan directeur** : §5.1 (parcours de bout en bout, étapes « devis » et « comparaison »), §4.3 (modèle
  tarifaire), §4.5 (pack juridictionnel), §1.2 R4 (vente numérique), ADR-0024 (journal d'audit), ADR-0027
  (durée et fractionnement), ADR-0030 (clients)

## Contexte

Après l'identification du client, l'intermédiaire établit un devis : il choisit un produit en vente et une
formule, saisit le risque, tarife, compare les formules et remet au client un prix qu'il doit pouvoir tenir. Le
client revient souvent plus tard, avec une autre valeur de véhicule ou une autre formule : le devis change, mais
celui déjà remis reste la référence de ce qui a été proposé.

Un prix remis ne peut pas bouger sous les pieds du client parce qu'un tarif a été republié ou qu'un pack
juridictionnel a changé de taux. À l'inverse, émettre un devis à un prix que le moteur ne donne plus exposerait
l'assureur. La durée de validité d'un devis est une décision commerciale, différente selon les pays.

## Décision

- **Module `quote` et numérotation.** Un module Spring Modulith « Devis », schéma `quote`, isolé par locataire
  (RLS forcée). Un devis porte un numéro `DEV-<année>-<000001>` attribué par un compteur par locataire et par
  année (`quote.counter`, incrément atomique `insert … on conflict do update`), sans trou dû aux annulations de
  transaction concurrentes au-delà de celles de PostgreSQL.
- **Une ligne par révision.** Une révision est une nouvelle ligne `(numéro, révision)` unique — R1, R2… — qui
  copie la saisie de la précédente en brouillon ; la précédente passe à `SUPERSEDED` et pointe vers la suivante.
  Un brouillon ou un devis tarifé se modifie directement (`PUT` sous `If-Match`) ; seul un devis émis ou expiré
  se révise. Une révision émise n'est jamais réécrite.
- **Instantané figé.** La tarification enregistre l'instantané complet de la vente : prime par garantie, prime
  nette, coût de police, taxes avec leur assiette et leur taux, arrondi, TTC, pack (pays, version, date d'effet),
  durée et échéancier. Le devis affiche toujours cet instantané, jamais un recalcul.
- **Re-tarification à l'émission.** L'émission rejoue le tarif avec la saisie du devis. Si la TTC diffère de
  l'instantané, l'émission est refusée (409 `QUOTE_PRICE_CHANGED`) et le nouveau prix est enregistré pour être
  vérifié avant une nouvelle émission ; si seule une autre partie change à TTC égale, le nouvel instantané est
  figé sans refus.
- **Expiration calculée à la lecture.** Un devis émis est valable jusqu'à `aujourd'hui + skyrocket.quotes.validity-days`
  (30 jours par défaut, date incluse, en UTC). L'état `EXPIRED` est déduit à la lecture de la date de validité,
  sans traitement planifié ; les filtres de liste l'appliquent aussi.
- **Port `ProductOffers`.** Le module devis ne lit pas l'atelier : le module produit expose un port de vente
  (offre d'une version publiée — formules, garanties, variables —, prix d'une saisie avec le pack en vigueur à la
  date d'effet, nom du produit quelle que soit la version). Seule une version `PUBLISHED` se vend
  (`PRODUCT_NOT_SELLABLE` sinon) ; une tarification sans pack en vigueur échoue (422 `PRICING_FAILED`) parce
  qu'un devis doit afficher la TTC.
- **API et écrans.** `/api/v1/quotes` : création, lecture, modification, tarification, comparaison des
  formules, émission, révisions, abandon et historique ; les actions permises sont des liens HAL. Le
  microfrontend de souscription ajoute l'éditeur de devis, la comparaison, le panneau du prix et de
  l'échéancier, la liste des devis et les devis du client sur sa fiche. Le journal note le client, le produit,
  la formule, la TTC et le pack, jamais un téléphone ni un numéro de pièce.

## Conséquences

- Le prix remis au client est opposable : il est figé, et l'émission ne le contredit jamais en silence.
- L'historique commercial reste lisible : chaque révision garde sa saisie, son prix et son état, et la chaîne
  des révisions se suit dans les deux sens.
- La validité se règle par configuration, sans migration ; un changement ne touche que les émissions suivantes.
- La date de début de commercialisation n'est pas encore imposée à la date d'effet : elle le sera par les règles
  de souscription.
- Reportés : document PDF du devis, lien de consultation, QR code et envoi au client (lot documents et
  notifications) ; acceptation par code à usage unique et dossier de preuve ; règles de souscription, renvois au
  souscripteur et remise bornée par délégation ; périmètre par organisation dans la liste.

## Options écartées

| Option | Raison |
|---|---|
| Révision par réécriture de la ligne avec un historique à part | Le devis remis au client disparaîtrait de la lecture courante ; l'historique devrait reconstruire chaque prix. |
| Recalcul du prix à chaque lecture | Le prix changerait sous les yeux du client après une republication ou un nouveau pack. |
| Émission au prix figé sans re-tarification | L'assureur émettrait à un tarif qu'il ne pratique plus. |
| Expiration par traitement planifié | Un traitement de plus, un état faux entre deux passages ; la date suffit à le déduire. |
| Séquence PostgreSQL unique pour la numérotation | Ne repart pas à 1 chaque année et serait partagée entre locataires. |
| Lecture directe des tables de l'atelier par le module devis | Couplerait les devis au modèle interne de conception ; le port isole la vente. |
