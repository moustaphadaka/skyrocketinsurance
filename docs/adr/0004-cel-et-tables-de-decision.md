# ADR-0004 — CEL pour les expressions et tables de décision inspirées de DMN

- **Statut** : acceptée
- **Date** : 2026-12-19
- **Décideurs** : Direction Technique, actuariat, architecte
- **Plan directeur** : §4.2, §4.3, §4.5, §9.6

## Contexte

Chaque version de produit porte son modèle tarifaire : des variables saisies au devis (puissance fiscale,
usage, valeur vénale…), des barèmes et des étapes de calcul par garantie. Il est écrit par le concepteur de
produits (DT), relu par la Direction Juridique et l'assureur porteur, puis figé à la publication. Trois
exigences en découlent : une erreur de modèle doit apparaître pendant la conception, pas pendant la vente ; un
calcul doit être reproductible et explicable ligne à ligne ; le modèle doit rester lisible par un actuaire et
produisible ou explicable par un agent IA. Il faut aussi prouver, avant la soumission, que le modèle retrouve
les primes de la note technique (jeux de tests) et que chaque ligne de barème est exercée.

## Décision

- **Expressions en CEL** (Common Expression Language), avec l'implémentation Java officielle `dev.cel:cel`.
  Les variables tarifaires sont typées : `NUMBER` en `double`, `TEXT` en `string` (liste de valeurs
  facultative), `BOOLEAN` en `bool`. Une étape `FORMULA` est une expression de type `double` ; la condition
  d'un coefficient est une expression de type `bool`. Chaque expression est compilée dans l'environnement de
  son étape : variables tarifaires et valeurs déjà calculées par les étapes précédentes de la même garantie
  (`into`), dont `premium`. Les mots réservés de CEL ne peuvent pas servir de noms.
- **Tables de décision réduites, inspirées de DMN** : une colonne par variable d'entrée, une condition par
  cellule en syntaxe de tests unaires simplifiée — `-` (toute valeur), valeur (`ESSENCE`, `7`, `true`), liste
  (`ESSENCE, DIESEL`), comparaison (`< 5`, `<= 5`, `> 5`, `>= 5`), intervalle (`[1..8[`, `]1..8]`…) — et un
  résultat décimal. Politiques : `UNIQUE` (exactement une ligne applicable, sinon échec qui nomme les lignes),
  `FIRST` (première ligne), `SUM` (somme des lignes) ; valeur par défaut facultative.
- **Étapes par garantie**, exécutées dans l'ordre : `TABLE` (table, `into`), `FORMULA` (expression, `into`),
  `COEFFICIENTS` (multiplie `premium` par chaque facteur dont la condition est vraie), `FLOOR`
  (`premium = max(premium, minimum)`). La prime d'une garantie est la valeur de `premium` après la dernière
  étape. Les codes d'étape sont en anglais dans l'API (§9) ; l'écran les affiche en français.
- **Compilation à l'enregistrement, contrôles à la soumission** : la forme du modèle (types, champs, tailles,
  décimaux) est validée au `PUT …/definition` (400) ; son sens (référence inconnue, cellule illisible,
  expression qui ne compile pas, test en échec, ligne ou facteur jamais atteint) est enregistré et signalé par
  les contrôles `PRICING` et `TESTS`, avec un pointeur JSON, qui doivent être au vert pour soumettre.
- **Arrondi par garantie** au nombre de décimales de la devise (GNF, XOF : 0 ; USD, EUR : 2), demi vers le
  haut ; le total est la somme des primes arrondies. Une prime négative, infinie ou non numérique est un échec
  motivé (422 `PRICING_FAILED` avec le pointeur de l'étape), jamais une erreur 500.
- **Trace** : chaque étape rend sa valeur (six décimales au plus), les lignes de table retenues et les
  facteurs appliqués ; le simulateur l'affiche et l'API l'expose.
- **Cache par empreinte** : le modèle compilé et le résultat des jeux de tests sont gardés en mémoire
  (256 entrées, éviction LRU) sous la clé (empreinte de la définition, devise). Une définition publiée étant
  immuable, la clé ne peut pas désigner deux contenus.

## Conséquences

- Les erreurs de modèle sont vues dans l'atelier, champ par champ, avant toute soumission ; une version
  soumise est toujours exécutable et ses jeux de tests passent.
- L'arithmétique de CEL est en `double` : les primes intermédiaires peuvent porter des écarts de l'ordre de
  1e-9, absorbés par l'arrondi à la devise. CEL ne convertit pas implicitement les entiers : l'arithmétique
  exige des décimaux (`base * 2.0`, pas `base * 2`) et le constat de compilation le dit ; les comparaisons
  mixtes entier/décimal sont admises. Une arithmétique décimale exacte (taxes, frais) sera réexaminée avec les
  étapes de quittance.
- Les étapes `AJUSTEMENT`, `DUREE`, `FRACTIONNEMENT`, `FRAIS`, `TAXES` et `ARRONDI` de quittance (§4.3), la
  politique `PRIORITY` de DMN, l'import et l'export Excel des tables, les tests de propriétés, la
  non-régression entre versions et la simulation d'impact sont reportés à l'incrément 1C (pack Guinée v0).
  L'API refuse aujourd'hui `PRIORITY` (400).
- Le cache est local à chaque instance : un redémarrage le vide, sans effet sur les résultats. Le signal pour
  revoir la capacité est le temps de calcul des contrôles sur le tableau de bord (objectif < 150 ms par
  tarification, §4.3).

## Options écartées

| Option | Raison |
|---|---|
| DMN complet et FEEL (moteur Camunda, Drools) | Lourd à embarquer, syntaxe FEEL peu connue ; un export DMN pourra être ajouté si un partenaire l'exige. |
| Script généraliste (JavaScript, Groovy, SpEL) | Turing-complet, effets de bord possibles, erreurs découvertes à l'exécution seulement. |
| Formules saisies dans un tableur importé tel quel | Le classeur devient le programme : ni compilation, ni trace, ni contrôle de couverture dans la plateforme. |
| Arithmétique décimale maison (`BigDecimal`) avec un petit langage propre | Un langage de plus à spécifier, outiller et expliquer aux agents IA ; CEL est standard et documenté. |

## Références

- `backend/core-platform/src/main/java/com/skyrocket/core/product/studio/pricing/` (`PricingCompiler`,
  `CellCondition`, `CompiledTable`, `PricingEngine`, `PricingTests`, `PricingCache`)
- Contrat : `contracts/openapi/product-studio.yaml` (`PricingModel`, `…/test-results`, `…/simulations`)
- Tests : `PricingCompilerTest`, `CellConditionTest`, `PricingEngineTest`, `PricingTestsTest`,
  `PricingCacheTest`, `ProductChecksTest`, `ProductPricingApiTest`, `DevSeedTest` ; parcours `frontend/scripts/e2e-product-circuit.mjs`
- Spécification de CEL : https://github.com/google/cel-spec
