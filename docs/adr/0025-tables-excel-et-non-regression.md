# ADR-0025 — Tables de décision en Excel et non-régression entre versions

- **Statut** : acceptée
- **Date** : 2026-12-19
- **Décideurs** : Direction Technique, actuariat, architecte
- **Plan directeur** : §4.3 (tables de décision, import et export Excel), §4.4 (tests et simulations),
  §15.2 (phase 1), ADR-0004, ADR-0005, ADR-0010

## Contexte

Les actuaires construisent et relisent leurs barèmes dans un tableur. Saisir une table de plusieurs centaines de
lignes cellule par cellule dans l'atelier n'est pas réaliste, et une table recopiée à la main finit par différer de
la note technique. Le §4.3 demande donc l'import et l'export Excel des tables de décision.

Un classeur reçu d'un poste de travail est une entrée hostile. C'est une archive ZIP qui peut se décompresser en
gigaoctets. Ses cellules sont typées par Excel : nombres binaires, dates, formules, cellules vides au milieu d'une
ligne. Il peut aussi venir d'une autre table, ou d'une autre version du même produit.

Une nouvelle version de produit change souvent quelques lignes d'une table. Avant de la soumettre, le concepteur
doit voir ce que le changement fait aux primes : quels cas montent ou baissent, et de combien. Les jeux de tests
d'une version (ADR-0004) disent si elle est conforme à ses propres attentes, pas en quoi elle diffère de la version
publiée.

## Décision

- **La table est une ressource, le classeur une de ses représentations.**
  - `GET /api/v1/product-studio/products/{code}/versions/{version}/pricing/tables/{table}` exporte la table avec
    le type `application/vnd.openxmlformats-officedocument.spreadsheetml.sheet`. L'export est possible à tout
    statut de la version.
  - `PUT` sur la même ressource, avec ce type, remplace la table du brouillon.
  - Le `PUT` demande `If-Match` (ADR-0010) et le droit de modifier la définition. Il produit une nouvelle
    révision de la définition, journalisée comme toute modification (`DEFINITION_UPDATED`, source `XLSX`).
  - L'API n'a pas de point d'accès d'« import » distinct, ni de tâche asynchrone.
- **Deux feuilles, lues par position.**
  - La première feuille porte la table, nommée d'après son code. La ligne 1 donne les noms des entrées, puis
    l'en-tête du résultat. Chaque ligne suivante donne une règle : les conditions en texte, le résultat en nombre.
  - La seconde feuille, « Propriétés », porte le code de la table (B1), la politique de résultat (B2) et le
    résultat par défaut (B3).
  - Les feuilles sont lues par leur rang, pas par leur nom : un classeur renommé ou traduit reste lisible.
  - Sans seconde feuille, seules les entrées et les lignes sont remplacées.
  - Un code de table différent de celui de l'URL est refusé (400, `/workbook/1/B1`), avec un message qui nomme les
    deux tables.
- **Les cellules Excel sont ramenées au format des tables (ADR-0004).**
  - Une formule vaut sa dernière valeur calculée, et un nombre est écrit sans zéros inutiles.
  - Un résultat en texte accepte la virgule décimale et les espaces de milliers.
  - Une cellule au format date est refusée.
  - Les lignes vides sont ignorées.
  - Chaque faute est rendue en RFC 9457 avec un pointeur `/workbook/{feuille}/{cellule}` et un message bilingue
    qui nomme la feuille et la cellule (« Feuille « RC_BASE », cellule B3 : … »).
  - Les règles de la table s'appliquent telles quelles : 8 entrées et 1 000 lignes au plus, identifiants uniques,
    longueur des conditions.
- **Limites contre les classeurs hostiles.**
  - Le corps est refusé au-delà de 1 Mio, avant toute lecture.
  - Le classeur est refusé s'il dépasse 4 Mio une fois décompressé. Une lecture en flux, arrêtée dès la limite
    franchie, le vérifie avant qu'Apache POI ne le lise. POI lit chaque partie XML en DOM, pour 15 à 20 fois sa
    taille en mémoire : sans cette limite, un classeur de 500 Kio qui se décompresse en 34 Mio épuisait un tas
    de 512 Mio. Une table de 1 000 lignes occupe moins de 1 Mio décompressée.
  - Le contrôle du taux de compression d'Apache POI reste actif, avec 64 Mio au plus par entrée : une bombe ZIP
    est refusée sans être décompressée.
  - Le classeur est lu en mémoire par Apache POI (`poi-ooxml`), sans fichier temporaire.
- **La non-régression compare deux versions d'un même produit, sans rien enregistrer.**
  - Elle est servie par `GET …/versions/{version}/regression?against={référence}`.
  - L'ensemble des cas est l'union des jeux de tests des deux versions, rapprochés par code.
  - Les deux modèles sont tarifés **à la date de référence de la version comparée** : même date, même pack
    juridictionnel. Un écart vient donc du produit, jamais d'un changement de taux.
  - Chaque cas reçoit un statut parmi « inchangé », « en hausse », « en baisse », « modifié » (même total,
    répartition différente) et « non comparable », avec sa raison.
  - Chaque cas porte aussi l'écart de prime totale, l'écart relatif (4 décimales, absent si la référence vaut 0)
    et l'écart de prime TTC.
  - Un résumé donne les nombres par statut et les plus fortes hausse et baisse.
  - L'atelier l'affiche dans l'onglet Comparaison. La version de référence proposée par défaut est la version
    publiée.

## Conséquences

- L'aller-retour est sans perte : exporter une table puis la réimporter telle quelle ne change aucune règle. Le
  parcours de bout en bout le vérifie.
- Une table extrême (des milliers de conditions longues, toutes différentes) peut dépasser 4 Mio décompressée :
  elle s'exporte, mais ne se réimporte pas.
- Un classeur ne peut pas créer une table : la table doit d'abord exister dans la définition. Les variables, les
  étapes et les jeux de tests restent saisis dans l'atelier.
- L'import passe par la vue de lecture de l'onglet Tarification. L'éditeur ouvert garde son état non enregistré,
  qu'un import écraserait.
- La comparaison est calculée à chaque demande : son coût croît avec le nombre de jeux de tests (deux tarifications
  par cas), borné par le cache de tarification.
- Reporté :
  - simulation d'impact sur un portefeuille, qui attend les contrats de la phase 2 ;
  - commentaire obligatoire de la Direction Technique au-delà d'un seuil d'écart, qui reste à fixer ;
  - tests de propriétés du moteur ;
  - export de la définition complète en un seul classeur.

## Options écartées

| Option | Raison |
|---|---|
| `POST /imports` avec une tâche asynchrone | Une table tient en 1 Mio et se lit en quelques millisecondes ; une opération longue ajouterait un état et un suivi sans bénéfice. |
| CSV au lieu de XLSX | Séparateur et encodage dépendent du poste (virgule décimale en français), et les actuaires travaillent dans Excel. |
| Feuilles identifiées par leur nom | Un classeur exporté en anglais, ou renommé par l'utilisateur, deviendrait illisible. |
| Comparaison de chaque version à sa propre date | Un changement de pack entre les deux dates apparaîtrait comme un écart du produit. |
| Rapports de non-régression enregistrés | Un rapport calculé à la demande ne peut pas être périmé ; la trace de la décision est le visa, journalisé. |
