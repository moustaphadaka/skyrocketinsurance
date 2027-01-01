# ADR-0005 — Packs juridictionnels datés

- **Statut** : acceptée
- **Date** : 2026-12-19
- **Décideurs** : Direction Technique, Direction Juridique, actuariat, architecte
- **Plan directeur** : §4.3, §4.5 (contrôles n°4 et n°5), §5.8, §8.2, §11.1 à §11.3, §14, annexe B

## Contexte

Une quittance ne se limite pas à la prime nette d'un produit. Elle porte un coût de police, des taxes et des
contributions par catégorie fiscale, et un arrondi propre à la devise : en GNF, le total est arrondi à la
centaine (décision n°21). La RC automobile ne peut pas descendre sous un tarif minimum réglementé (R3).

Ces règles appartiennent au pays, pas au produit. Elles changent à des dates fixées par les textes, et un
contrat doit pouvoir être recalculé avec les règles en vigueur à sa date. Le produit, lui, est une donnée
versionnée et figée à la publication (ADR-0003) : il ne peut pas recopier ces valeurs sans devenir faux au
prochain changement de taux. Enfin, aucun taux, frais ou tarif minimum guinéen n'est encore validé par la
Direction Juridique (§11.3 : « aucun taux n'est présumé ») : la plateforme doit fonctionner avec des valeurs
fictives sans jamais les laisser atteindre la production.

## Décision

- **Un pack est un fichier JSON versionné du dépôt** : `jurisdiction-packs/<JURIDICTION>/<version>.json`
  (juridiction `^[A-Z]{2}$`, version `^[0-9]{4}\.[0-9]{1,3}$`, nom et contenu concordants). Il porte son
  identité (régime juridique, devise, langues, libellé, remarque), l'arrondi des quittances, les catégories
  fiscales, les taxes (taux décimal dans [0, 1], catégories, coût de police inclus ou non), les barèmes du coût
  de police par branche (tranches croissantes, dernière tranche ouverte) et les tables de tarif minimum RC par
  branche, au format des tables de décision de l'ADR-0004 (`UNIQUE` ou `FIRST`) dont les entrées sont des
  variables tarifaires des produits.
- **Un pack publié est immuable** : toute modification est une nouvelle version, d'`effectiveFrom` plus
  tardive. Deux packs d'une même juridiction ne partagent ni version ni date d'effet.
- **Sélection par date** : le pack en vigueur à une date est celui dont l'`effectiveFrom` est la plus grande
  inférieure ou égale à cette date. La date de référence d'une version de produit est son début de
  commercialisation, à défaut la date du jour ; une simulation peut en fournir une autre (`date`).
- **Chargement au démarrage, en mémoire** (module `referential`, `JurisdictionPacks`) : chaque fichier est
  validé et toutes les fautes sont listées avec le fichier et le pointeur JSON ; un pack invalide empêche le
  démarrage. `GET /api/v1/jurisdiction-packs/{jurisdiction}?date=` expose le pack en vigueur (404 sinon).
- **Emplacements par environnement** (`skyrocket.jurisdiction-packs.locations`, motifs Spring) :
  `classpath*:jurisdiction-packs/*/*.json` par défaut (racine du dépôt copiée par Maven) ; le profil `dev`
  les remplace par `jurisdiction-packs-dev/` et les tests d'intégration par `jurisdiction-packs-test/`. Le
  pack GN 2026.1 de production ne porte que l'identité connue et des listes vides ; les packs de
  développement et de test portent des valeurs fictives, dites fictives dans leur remarque.
- **Le produit référence, le pack chiffre** : une garantie porte une catégorie fiscale ; la RC se termine par
  l'étape `{"type": "FLOOR", "source": "JURISDICTION_PACK"}` (`premium = max(premium, minimum du pack)`).
  La quittance (une seule, au comptant) en découle : coût de police du barème de la branche, chaque taxe sur
  l'assiette de ses catégories (plus le coût de police si inclus), arrondie à la devise, arrondi du total hors
  assiette des taxes, prime TTC.
- **Deux contrôles bloquants** : `REGULATORY_FLOOR` (§4.5 n°4, chaque RC finit par le plancher du pack et le
  pack en fixe un pour la branche) et `TAXES_AND_FEES` (§4.5 n°5, pack en vigueur, même devise, barème de la
  branche, catégories fiscales connues). Un jeu de test peut attendre la prime TTC (`expected.invoiceTotal`).

## Conséquences

- Les valeurs réelles (taux des taxes et contributions, coût de police, tarif minimum RC et catégories
  d'usage) restent à collecter et à faire valider par la Direction Juridique avant le premier contrat. Tant
  que le pack de production est vide, `REGULATORY_FLOOR` et `TAXES_AND_FEES` échouent hors du profil `dev` :
  aucun produit ne peut être soumis en production avec des valeurs présumées.
- Changer un taux est une revue de code et un déploiement, tracés par Git. Une opération datée à partir de
  la date d'effet du nouveau pack (simulation datée aujourd'hui, devis demain) l'applique aux versions de
  produit existantes, sans nouvelle version de produit ; les contrôles et les jeux de tests d'une version
  restent évalués à sa date de référence (début de commercialisation).
- La clé du cache de tarification inclut la version du pack (et la date quand aucun pack n'est en vigueur) :
  un nouveau pack ne réutilise jamais un résultat calculé avec l'ancien.
- La liste des branches à RC obligatoire reste dans le code (`ProductChecks.MOTOR_LINES`) ; elle passera
  dans le pack avec le Sénégal et la Côte d'Ivoire.
- Reporté : circuit de gouvernance des packs en base (soumission, visa juridique, publication), table
  `referential.jurisdiction_pack` et écran d'édition ; ressource MCP `jurisdiction://` ; étapes
  `AJUSTEMENT`, `DUREE`, `FRACTIONNEMENT` et échéancier ; frais Carte Brune. Le signal pour passer en base est
  le premier pack qu'un métier doit modifier sans déploiement, ou le premier client SaaS qui apporte le sien.
- Le point d'accès au pack est public, comme le catalogue : un pack est une règle publique du pays. Un pack
  non encore en vigueur y est lisible dès son déploiement.
- Le pack porte aussi, facultativement, la procédure de non-paiement du pays (`nonPayment` : délais de la mise en
  demeure, de la suspension et de la résiliation, entiers ≥ 1 ; 3F, voir
  [ADR-0048](0048-relances-non-paiement.md)). Le contrat suit celle du pack de son prix figé. Seul le pack de
  développement GN la porte (10, 30 et 10 jours, art. 13 du Code CIMA) : sans validation de la Direction Juridique,
  un contrat de production n'a que les relances.
- Le pack porte aussi, facultativement, les plafonds de commission du pays (`commissionCaps` : taux maximal par
  catégorie fiscale ; 3G, voir [ADR-0050](0050-commissions.md)). Le contrôle n°9 y borne le barème d'une version, et
  le calcul ramène au plafond du pack du prix un taux qui le dépasse. Seul le pack de développement GN porte des
  plafonds, fictifs (AUTO_RC 10 %, AUTO_DOMMAGES 20 %, MRH 25 %).

## Options écartées

| Option | Raison |
|---|---|
| Taux, frais et minimums saisis dans chaque produit | Recopiés dans chaque version figée : un changement de taux obligerait à republier tous les produits, avec un risque d'oubli. |
| Packs en base dès l'incrément 1C, avec écran et circuit de visa | Un circuit de plus à construire avant d'avoir une seule valeur validée ; la revue de code en tient lieu tant que les packs changent rarement. |
| Valeurs plausibles dans le pack de production « en attendant » | Contraire au §11.3 : une valeur présumée finirait sur une quittance réelle. |
| Pack choisi à la date de création du produit | Les règles applicables sont celles de la date de l'opération (prise d'effet, simulation), pas celle de la conception. |

## Références

- Packs : `jurisdiction-packs/` (production), `backend/core-platform/src/main/resources/jurisdiction-packs-dev/`,
  `backend/core-platform/src/test/resources/jurisdiction-packs-test/`
- `backend/core-platform/src/main/java/com/skyrocket/core/referential/` (`JurisdictionPack`, `JurisdictionPacks`,
  `JurisdictionPackController`) ; `…/product/studio/pricing/` (`PricingContext`, `PricingEngine`, `Invoice`) ;
  `…/product/studio/checks/ProductChecks`
- Contrats : `contracts/openapi/platform.yaml` (`JurisdictionPack`), `contracts/openapi/product-studio.yaml`
  (`Invoice`, `PackReference`, `SimulationRequest.date`)
- Tests : `JurisdictionPackReaderTest`, `JurisdictionPacksTest`, `JurisdictionPackApiTest`, `PricingEngineTest`,
  `PricingTestsTest`, `ProductChecksTest`, `ProductPricingApiTest` ; parcours `frontend/scripts/e2e-product-circuit.mjs`
