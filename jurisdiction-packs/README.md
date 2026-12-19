# Packs juridictionnels

Configuration d'amorçage versionnée des juridictions (plan directeur §11 et §14, ADR-0005) : un fichier JSON par
version de pack, rangé sous `<JURIDICTION>/<version>.json` (par exemple `GN/2026.1.json`). Le backend les lit au
démarrage (`skyrocket.jurisdiction-packs.locations`) et refuse de démarrer si l'un d'eux est invalide.

## Règles

- **Un pack publié ne change plus.** Toute modification (taux, barème, tarif minimum) est une nouvelle version,
  avec une date d'effet (`effectiveFrom`) plus tardive. Deux versions d'une même juridiction n'ont jamais la même
  date d'effet.
- Le pack **en vigueur** à une date est celui de plus grande `effectiveFrom` inférieure ou égale à cette date.
- La Direction Juridique répond du contenu légal, la Direction Technique des tarifs réglementés (§11.2) : leur
  visa est donné dans la revue de la pull request qui ajoute la version.
- **Aucun taux n'est présumé** (§11.3) : une valeur inconnue reste absente (liste vide), et les contrôles des
  produits qui en ont besoin (§4.5 n°4 et n°5) restent en échec jusqu'à sa saisie.

## Contenu d'un pack

| Champ | Contenu |
|---|---|
| `jurisdiction`, `version`, `effectiveFrom` | Code pays ISO, version `AAAA.N`, date d'effet |
| `label`, `remark` | Libellés `{fr, en}` ; remarque facultative |
| `legalRegime`, `currency`, `languages` | Régime juridique, devise, langues des documents |
| `invoiceRounding` | Arrondi du total de chaque quittance (`increment`, `mode` : `HALF_UP`, `UP`, `DOWN`), facultatif |
| `taxCategories` | Catégories fiscales connues : la catégorie de chaque garantie doit en faire partie |
| `taxes` | Taxes et contributions : `rate` dans [0, 1], `categories` taxées, `includeFees` si le coût de police entre dans l'assiette |
| `policyFees` | Barèmes du coût de police par branche : tranches de prime nette (`upTo` inclus), la dernière sans borne |
| `motorLiabilityMinimums` | Tarif minimum de la responsabilité civile par branche : table de décision (`UNIQUE` ou `FIRST`) dont les entrées sont des variables tarifaires des produits |

Montants et taux sont des chaînes décimales (`"5000"`, `"0.10"`).

## Fichiers

- `GN/2026.1.json` : pack Guinée v0. Identité seulement (régime, GNF, arrondi à la centaine de la décision n°21,
  français et anglais) ; taxes, coût de police et tarif minimum RC restent à collecter ⚠️.

Les packs aux valeurs **fictives** du développement local et des tests vivent dans le backend
(`core-platform/src/main/resources/jurisdiction-packs-dev/`, `core-platform/src/test/resources/jurisdiction-packs-test/`).
