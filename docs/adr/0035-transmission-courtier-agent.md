# ADR-0035 — Transmission du devis accepté du courtier vers l'agent souscripteur

- **Statut** : acceptée
- **Date** : 2026-12-24
- **Décideurs** : Direction Technique, souscription, distribution (courtiers), conformité, architecte
- **Plan directeur** : §3.2 E (courtier), §3.3 (matrice des droits : « Transmettre un devis à un agent »),
  §5.1 (étape 9 « Transmettre »), §5.2 (états du devis), §5.3 (transmission du courtier vers l'agent),
  décision n°20 (prise en charge sous 72 heures), ADR-0016 (corbeille de tâches), ADR-0034 (acceptation)

## Contexte

Le courtier conduit la vente jusqu'à l'acceptation du client (ADR-0034), mais la décision de souscription et
l'émission reviennent à un agent souscripteur ou à l'assureur (§3.2 E, §5.3). Le dossier doit donc passer de l'un
à l'autre sans perdre de trace : qui l'a transmis, quand, ce qui a été demandé et répondu, qui l'a pris en charge
ou refusé, et pourquoi. Le courtier suit l'état de son dossier ; l'agent le trouve dans sa corbeille, avec un délai
de prise en charge de 72 heures (décision n°20).

La convention de distribution qui désignera les agents de rattachement d'un courtier (§3.4) et les règles de
routage (zone, produit, charge) n'existent pas encore ; les pièces, le mandat et la preuve de paiement non plus.

## Décision

- **États.** Deux états s'ajoutent au devis : `TRANSFERRED` (transmis par le courtier, en attente d'un agent) et
  `READY_TO_BIND` (pris en charge par un agent, prêt à émettre). Ni l'un ni l'autre n'expire à la date de validité :
  une tâche resterait ouverte sur un devis sans action, et l'émission re-vérifiera le prix (§5.2). Le refus du
  dossier par l'agent rend le devis `DECLINED`, définitivement, comme le refus d'un renvoi.
- **Trace.** Le devis garde une transmission (`transfer`) : auteur, date et mot du courtier, échanges dans l'ordre
  (demande de l'agent `REQUEST`, réponse du courtier `RESPONSE`, chacun avec son auteur, sa date et son message),
  prise en charge ou refus avec son motif. Un complément est attendu tant que le dernier échange est une demande.
  Chaque action donne une nouvelle version du devis et une entrée du journal chaîné : `quote.transferred`,
  `quote.complement_requested`, `quote.complement_provided`, `quote.transfer_claimed`, `quote.transfer_rejected`.
- **Corbeille d'agence.** La transmission ouvre une tâche `QUOTE_TRANSFER` dans la file `UNDERWRITER` du locataire,
  sans l'auteur (séparation des tâches) ; chaque agent souscripteur la voit et peut la prendre. Une demande de
  complément ouvre une tâche `QUOTE_COMPLEMENT` confiée directement au courtier qui a transmis (nouveau champ
  `assignee` des tâches ouvertes par un module). Délai de 72 heures pour les deux (paramétrable par type).
- **Règles.** Transmettre : courtier ou administrateur du locataire, devis `ACCEPTED` et valable, mot facultatif.
  Demander un complément, prendre en charge, refuser : agent souscripteur qui n'est pas l'auteur de la transmission
  (403 sinon), devis `TRANSFERRED`. Une seule demande à la fois ; pas de prise en charge pendant un complément attendu
  (409). Le refus exige un motif (400 sous `/reason`) et ferme aussi une demande de complément en attente
  (`WITHDRAWN`). Toutes les actions sont sous `If-Match` et `Idempotency-Key` : deux prises en charge simultanées,
  une seule réussit. Les tâches s'ouvrent et se ferment dans la transaction de l'action.
- **Responsabilités tracées.** Le journal distingue le devoir de conseil (le courtier : saisie, acceptation,
  transmission, compléments) de la décision de souscription (l'agent : prise en charge ou refus motivé).
- **API et écrans.** `POST /api/v1/quotes/{id}/transfer` (`transferQuote`, risque `high`), `…/complement-request`
  (`requestQuoteComplement`, `low`), `…/complement` (`sendQuoteComplement`, `low`), `…/transfer-claim`
  (`claimQuoteTransfer`, `high`), `…/transfer-rejection` (`rejectQuoteTransfer`, `high`) ; le résumé d'un devis
  signale `complementRequested`. La souscription montre le panneau « Transmission » ; la liste filtre « Transmis »
  et « Prêt à émettre » et signale « Complément demandé » ; la corbeille nomme « Dossier transmis » et « Complément
  demandé ».

## Conséquences

- Le courtier voit à tout moment où en est son dossier (transmis, complément demandé, pris en charge, refusé avec
  motif) ; l'agent dispose de tout l'échange au même endroit que le devis et la preuve de l'acceptation.
- Un dossier refusé ne revient pas au courtier : il établit un nouveau devis s'il veut le représenter.
- Les dossiers transmis ne vieillissent pas avec la validité du devis ; l'émission (incrément suivant) devra
  re-tarifer et refuser un prix changé.
- Reportés :
  - choix d'un agent nommé et routage automatique (zone, produit, charge), avec la convention de distribution ;
  - transmission d'un agent à un confrère (matrice des droits, colonne AG), qui suppose le choix d'un destinataire ;
  - relance à mi-délai et escalade au superviseur à l'échéance (décision n°20), avec le planificateur ;
  - périmètre par organisation (un courtier ne voit que son portefeuille, un agent ses dossiers) ;
  - pièces et statut de validation, mandat et preuve de paiement dans le dossier (incréments pièces et paiement) ;
  - passage direct `ACCEPTED` → `READY_TO_BIND` pour l'agent qui travaille seul, avec les pièces ;
  - rémunération : frais de gestion de l'agent émetteur (lot 2). La commission du courtier est venue avec la 3G
    ([ADR-0050](0050-commissions.md)) : le contrat issu d'un devis transmis reste rattaché au courtier.

## Options écartées

| Option | Raison |
|---|---|
| Transmission vers un agent nommé dès ce lot | Sans convention de distribution, rien ne dit quels agents sont ceux du courtier ; la corbeille d'agence est la règle de repli du §5.3. |
| Statut « complément demandé » distinct de `TRANSFERRED` | Le dossier reste chez l'agent pendant l'échange ; l'indicateur `complementRequested` suffit à l'affichage et au filtre, sans doubler les transitions. |
| Expiration des devis transmis à la date de validité | Laisserait des tâches ouvertes sur des devis morts et pénaliserait le client pour le délai de l'agent ; la re-tarification à l'émission protège le prix. |
| Retour du dossier au courtier après un refus | Brouille la responsabilité de la décision ; un nouveau devis, avec son propre dossier de preuve, est plus clair. |
| Tâche de complément dans la file `BROKER` | Tous les courtiers du locataire la verraient ; elle concerne le courtier qui a transmis. |
