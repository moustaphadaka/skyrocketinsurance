# ADR-0029 — Devis de référence en Excel et tests de propriétés

- **Statut** : acceptée
- **Date** : 2026-12-24
- **Décideurs** : Direction Technique, actuariat, architecte
- **Plan directeur** : §4.3 (moteur de tarification, « Tests et simulations »), §4.6 (produits de référence),
  ADR-0025 (tables de décision en Excel)

## Contexte

Le critère de sortie de la phase 1 exige que les trois produits réels retrouvent 100 % des devis de référence
de l'actuariat. Ces devis arrivent en tableur : une ligne par devis, les caractéristiques du risque et les primes
attendues. Jusqu'ici, chaque jeu de test se saisissait champ par champ dans l'éditeur, ce qui ne tient pas pour
des dizaines de devis et oblige à recopier ce que l'actuaire a déjà écrit.

Le §4.3 demande aussi des tests de propriétés : des règles que le tarif doit respecter quelles que soient les
valeurs exactes, par exemple « la prime ne diminue pas quand la puissance augmente ». Un jeu de test ponctuel ne
les vérifie pas : une erreur dans une ligne de table peut faire baisser la prime d'une tranche sans casser aucun
devis de référence.

## Décision

- **Le classeur comme format d'échange avec l'actuaire.** `GET …/pricing/tests/workbook` exporte les jeux de
  tests d'une version à tout statut : une feuille « Devis » (« Quotes » en anglais) d'une ligne par jeu (code,
  libellés, formule, options séparées par des virgules, une colonne par variable, une prime attendue par
  garantie, total, TTC, tolérance) et une feuille « Variables » qui documente chaque colonne (type, valeurs
  admises, bornes). Les en-têtes sont reconnus sans tenir compte des accents ni de la casse ; l'actuaire peut
  réordonner les colonnes.
- **Remplacement complet des jeux de tests.** `PUT …/pricing/tests/workbook`, sous `If-Match`, remplace tous les
  jeux de tests du brouillon par ceux du classeur. Il n'y a pas de fusion ligne à ligne : le classeur est la
  référence, comme le classeur d'une table de décision (ADR-0025). Un classeur incomplet est refusé en entier
  (400 `VALIDATION_FAILED`), avec une erreur par cellule en cause au pointeur `/workbook/{feuille}/{cellule}` :
  formule ou option inconnue, valeur hors de la liste ou des bornes, nombre mal écrit, colonne obligatoire
  absente. Le nombre de jeux importés est journalisé avec la source `XLSX`.
- **Propriétés monotones dans le contrôle `TESTS`.** `pricing.properties` décrit des propriétés : un jeu de test
  de base, une variable numérique, des valeurs croissantes, la prime contrôlée (`TOTAL` ou une garantie) et le
  sens attendu (`NON_DECREASING`, `NON_INCREASING`). Le moteur tarife le jeu de base pour chaque valeur et compare
  les primes consécutives ; chaque paire en défaut est un constat qui nomme les deux valeurs et les deux primes.
  Une propriété mal décrite (jeu ou variable inconnus, valeurs hors des bornes ou mal ordonnées, garantie non
  tarifée) est un constat de la propriété, pas une erreur de compilation : le modèle reste simulable. Dans les
  deux cas, le contrôle `TESTS` échoue et la version ne peut pas être soumise.
- **Atelier.** L'onglet Tests exporte et importe le classeur des devis de référence et affiche le bilan des
  propriétés ; l'éditeur de tarification les saisit. L'import attend que l'éditeur de tarification soit fermé,
  dont l'enregistrement réécrirait les jeux importés.

## Conséquences

- Les devis de l'actuariat entrent dans l'atelier sans ressaisie ; un écart se lit dans l'onglet Tests, cellule
  par cellule à l'import, garantie par garantie au bilan.
- Une propriété coûte une tarification par valeur à chaque calcul des résultats de tests : 50 valeurs au plus par
  propriété et 20 propriétés au plus par modèle.
- La configuration des trois produits réels reste bloquée : l'outillage est livré, les notes techniques et les
  devis de référence ne le sont pas.
- Reportés : propriétés d'autres formes (convexité, bornes d'une prime, comparaison de deux formules),
  génération aléatoire de valeurs, import des devis avec leur date de prise d'effet (les jeux de tests sont joués
  à la date de référence de la version).

## Options écartées

| Option | Raison |
|---|---|
| Fusion ligne à ligne du classeur avec les jeux existants | Ambiguë quand un code change ou disparaît ; l'actuaire tient la liste complète, le classeur la remplace. |
| Format CSV | Perd les types, les listes de valeurs documentées et la seconde feuille ; l'actuariat travaille sous Excel. |
| Propriété mal décrite rejetée comme erreur de compilation (`PRICING`) | Rendrait tout le modèle non simulable pour une erreur de test ; le contrôle `TESTS` bloque déjà la soumission. |
| Propriétés écrites en CEL libre | Plus expressif mais illisible pour la DT et sans message d'écart compréhensible ; la forme monotone couvre le besoin du §4.3. |
