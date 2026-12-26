# ADR-0040 — Console de revue des pièces et audit par échantillonnage

- **Statut** : acceptée
- **Date** : 2026-12-26
- **Décideurs** : Direction Technique, souscription, conformité, IA, architecte
- **Plan directeur** : §7.6 (verrou, forçage tracé), §7.7 (revue humaine par exception), §7.8 (audit par
  échantillonnage, corrections), §7.9 (zones en pixels), décision n°20 (72 heures, paramétrable par produit) ;
  ADR-0012 (IA documentaire), ADR-0013 (politique de décision)

## Contexte

L'incrément 2K lit les pièces du dossier avec un modèle multimodal et décide par des règles versionnées : « Validée »,
« Refusée » ou « À vérifier ». La pièce à vérifier se décidait depuis la souscription, sans l'image ni les valeurs
lues sous les yeux, et sans moyen de corriger une lecture fautive. Le plan directeur (§7.7) demande une console
dédiée : file priorisée par délai, image et champs côte à côte avec les zones surlignées, valeurs corrigeables,
résultats des contrôles et décision motivée ; ses corrections alimentent le jeu d'évaluation. Le §7.8 demande aussi
d'auditer une part des validations automatiques, pour mesurer les fausses acceptations en production.

Deux principes de l'ADR-0012 restent entiers : « le modèle lit, les règles décident », et le fichier déposé par le
client n'est jamais renvoyé tel quel à un navigateur.

## Décision

- **Zones des champs.** Le schéma d'extraction passe à `2026.2` : chaque champ lu porte sa zone `{x, y, width,
  height}` en pixels de l'image normalisée envoyée au modèle. Une zone vide, négative ou hors de l'image est ignorée
  (la valeur est gardée). Les décisions 2K, sans zone, se relisent.
- **Image de revue.** `GET /api/v1/quotes/{id}/documents/{pieceId}/image` (`getQuoteDocumentImage`) sert le JPEG
  normalisé recalculé depuis l'original, mêmes coordonnées que les zones, jamais l'octet du client :
  `Content-Disposition: inline; filename="piece-<type>.jpg"`, `Cache-Control: no-store`,
  `X-Content-Type-Options: nosniff`. Lecture réservée à `UNDERWRITER` et `TENANT_ADMIN` (403 avant toute recherche),
  journalisée `document.viewed` sans donnée personnelle.
- **File de revue.** `GET /api/v1/document-reviews?kind=REVIEW|AUDIT` (`listDocumentReviews`, paginée par curseur)
  liste les pièces à vérifier, ou les validations tirées pour l'audit, triées par échéance croissante, avec le devis,
  le client, la consigne et un indicateur de retard. L'échéance d'une revue suit le `reviewDelay` de la politique du
  produit (ISO-8601, de `PT1H` à `P30D`, 72 heures par défaut) ; la tâche `DOCUMENT_REVIEW` prend ce délai et mène à
  la console.
- **Corrections vérifiées.** `POST .../checks` (`checkQuoteDocument`, risque `read`) rejoue, sans rien enregistrer,
  les mêmes contrôles déterministes sur les valeurs corrigées (confiance 1, zone gardée ; valeur vide = champ absent),
  sous la politique enregistrée de la pièce, et rend l'état que la pièce aurait. Les contrôles de qualité déjà faits
  sont repris ; consentement, automatisation et décision humaine ne sont pas rejoués. Seule la décision motivée d'un
  agent change l'état : `decideQuoteDocument` accepte les corrections, rejoue les contrôles, ajoute la décision
  humaine, garde les valeurs corrigées et écrit chaque correction (valeur du modèle, valeur corrigée, modèle, schéma,
  auteur, date) dans `docai.correction`, matière du futur jeu d'évaluation. Un champ hors du type de pièce ou une
  valeur de plus de 200 caractères donne 400 sur `/corrections/{champ}`, sans rien enregistrer.
- **Audit par échantillonnage.** La politique porte un `auditRate` (0 à 1, 0 par défaut ; 2 à 5 % visés en
  production). Une validation automatique est tirée si `hash(pieceId) mod 10 000 < taux × 10 000` : un tirage
  déterministe et rejouable. La pièce tirée ouvre une tâche `DOCUMENT_AUDIT` (7 jours) et entre dans la file d'audit.
  `POST .../audit` (`auditQuoteDocument`, risque `high`, sous `If-Match`) confirme ou infirme avec un motif. Une
  infirmation avant l'émission refuse la pièce (contrôle humain en échec, consigne « Refusée à l'audit ») ; après
  l'émission, le contrat et la pièce restent intacts et l'audit porte `afterIssue`, à traiter par la gestion des
  contrats. Journal chaîné : `document.audited`.
- **Console `mfe-docai-review`.** Sixième microfrontend, sous `/revue-pieces`, proposé au souscripteur et à
  l'administrateur (pas au courtier). La file a deux onglets, « À vérifier » et « Audit » (`?file=audit`), avec le
  badge « En retard ». La page d'une pièce montre l'image et, par-dessus, un calque SVG des zones à l'échelle de
  l'image ; survoler ou saisir un champ surligne sa zone. Elle montre aussi les champs corrigeables avec leur
  confiance (signalée sous 0,8), les contrôles, la vérification des contrôles rejoués, puis la décision ou l'audit
  motivés. Une décision concurrente (412) est signalée avec un bouton de rechargement. Les tâches de revue et d'audit
  de la corbeille y mènent.

## Conséquences

- L'agent décide une pièce l'image sous les yeux et corrige une lecture fautive sans contourner les règles : une
  correction ne valide rien d'elle-même.
- Chaque correction et chaque audit deviennent des données d'évaluation datées et rattachées au modèle et au schéma.
- Le taux de fausses acceptations se mesure en production, sans dépendre d'un échantillon choisi à la main.
- Le tirage dépend de l'identifiant de la pièce : il ne se manipule pas en renvoyant la même pièce, mais un taux très
  faible peut ne tirer aucune pièce sur un petit volume.
- Les données de développement auditent toutes les validations automatiques (`auditRate` 1, revue en 72 heures) pour
  que le parcours de bout en bout passe par les deux files ; le spécimen de carte grise porte un VIN mal lu (un O pour
  un 0) que l'agent corrige dans la console.
- Reportés :
  - jeu d'évaluation `docai-evals` et mesures en intégration continue (exactitude par champ, part automatique,
    fausses acceptations), recalibration des seuils ;
  - export des corrections pour l'annotation ;
  - cellule centrale de revue inter-agences (§3.2) ;
  - revue des photos du véhicule ;
  - traitement, par la gestion des contrats, d'une infirmation d'audit après l'émission (phase 3).

## Options écartées

| Option | Raison |
|---|---|
| Servir le fichier déposé par le client | Contenu non maîtrisé (type déclaré par le client, métadonnées) ; les zones sont en pixels de l'image normalisée, pas de l'original. |
| Correction qui valide directement la pièce | Contournerait « le modèle lit, les règles décident » ; la correction rejoue les contrôles et la décision reste motivée. |
| Tirage aléatoire à chaque validation | Non rejouable ; le hachage de l'identifiant donne le même tirage à chaque relecture de la politique. |
| Revue dans la page de souscription | Mélange la vente et la vérification, sans place pour l'image et les zones ; la console sert aussi une cellule centrale. |
| Infirmation après émission qui résilie le contrat | Hors du périmètre de la revue ; un acte de gestion du contrat, avec ses propres règles (phase 3). |
