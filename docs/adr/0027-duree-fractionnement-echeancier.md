# ADR-0027 — Remises bornées, court terme, fractionnement et échéancier dans le modèle tarifaire

- **Statut** : acceptée
- **Date** : 2026-12-20
- **Décideurs** : Direction Technique, Direction Technique Assurance, architecte
- **Plan directeur** : §4.3 (étapes `AJUSTEMENT`, `DUREE`, `FRACTIONNEMENT`), §2.4 (contrats de courte durée), §4.1
  (fractionnements autorisés), §4.5 n°1 (tarif minimum RC après les remises), ADR-0004, ADR-0005

## Contexte

Le §4.3 enchaîne les étapes de calcul : tables, coefficients, **remises et majorations bornées**, planchers,
**durée** (court terme ou prorata), **fractionnement**, puis frais, taxes et arrondi. Les incréments 1B et 1C
ont livré les tables, formules, coefficients, planchers, frais, taxes et arrondi. Il manquait trois étapes, sans
lesquelles le tarif auto guinéen ne s'écrit pas : la remise commerciale, le tarif de court terme (contrats de 1, 3
ou 6 mois, très répandus, en particulier pour les motos, §2.4) et le paiement fractionné avec son échéancier.

Le tarif minimum RC doit rester appliqué après les remises (§4.5 n°1) ; le court terme, lui, réduit une prime
annuelle déjà planchée. Le fractionnement majore la prime et la répartit en échéances, mais la quittance reste
unique : l'échéancier en est un découpage, dont la somme doit tomber juste.

## Décision

- **Ajustement (`ADJUSTMENT`).** Une étape lit une variable `NUMBER` bornée (minimum au moins −100) et applique
  `prime × (1 + v / 100)`. Elle doit précéder les planchers : le contrôle `PRICING` signale un ajustement placé
  après un plancher. La borne de la variable tient lieu, pour l'instant, de délégation (voir Conséquences).
- **Durée (`term`) et court terme (`DURATION`).**
  - `pricing.term.variable` désigne une variable `NUMBER` bornée entre 1 et 12 : la durée du contrat en mois,
    entière à la simulation (sinon 400 `INVALID_VALUE`). Sans durée déclarée, le contrat dure 12 mois.
  - Une étape `DURATION` multiplie la prime par le résultat d'une table de court terme lue avec la durée, ou, sans
    table, par le prorata durée / 12. Elle vient **après le dernier plancher**, une seule fois par garantie ; le
    tarif minimum RC du pack peut donc être suivi d'une étape de durée, et de nulle autre.
- **Fractionnement (`instalments`).**
  - `pricing.instalments` désigne une variable `TEXT` et, pour chacune de ses valeurs proposées, une option :
    période en mois (1, 2, 3, 4, 6 ou 12, diviseurs de l'année) et majoration en pourcentage (0 à 100). Le
    contrôle `PRICING` exige une liste de valeurs et une option par valeur : aucune valeur offerte au devis ne
    peut rester sans période ni majoration.
  - La majoration de l'option choisie s'applique à la prime de chaque garantie, tracée comme une étape
    `INSTALMENT` après les étapes du modèle (coefficient 1 + majoration / 100), même à 0 %.
  - Une période au moins égale à la durée donne une seule échéance ; une période plus courte doit diviser la
    durée (sinon 400 `INCOMPATIBLE` sur la variable de fractionnement, message qui nomme période et durée).
- **Échéancier.** La simulation rend `termMonths` et `schedule`, vide sans quittance. Pour n échéances, chaque
  échéance après la première reçoit la part n-ième de la prime nette et des taxes, arrondie à la précision de la
  devise, puis son montant suit la règle d'arrondi du pack (centaine en GNF) ; la première porte le coût de police
  et tous les restes, de sorte que **la somme des échéances est exactement la prime TTC**. L'échéance k est
  exigible à la date d'effet plus (k − 1) périodes, `plusMonths` ramenant au dernier jour d'un mois plus court.
- **Trace.** Les étapes `ADJUSTMENT`, `DURATION` et `INSTALMENT` portent leur coefficient ; une durée sans table
  porte la source `PRORATA`. Les lignes d'une table de court terme comptent dans la couverture des jeux de tests.
- **Atelier.** L'onglet Tarification montre la variable de durée et les options de fractionnement ; le simulateur
  affiche les coefficients dans la trace et l'échéancier ; l'éditeur propose les deux nouvelles étapes, la
  variable de durée et les options. Renommer une variable renomme ses usages dans la durée, le fractionnement et
  les ajustements.

## Conséquences

- Le contrat `product-studio` gagne `PricingModel.term`, `PricingModel.instalments`, `PricingStep.variable`, les
  types `ADJUSTMENT` et `DURATION`, la trace `INSTALMENT` avec `coefficient` et `SimulationResult.termMonths` et
  `schedule` (`ScheduleInstalment`). Un modèle sans durée ni fractionnement se calcule comme avant, avec une
  échéance unique.
- Une option semestrielle choisie pour un contrat de 3 mois est acceptée : elle donne une seule échéance et sa
  majoration est facturée. Refuser ce cas aurait rendu l'option annuelle (paiement comptant) impossible pour
  tout contrat de court terme.
- La borne de la remise est celle du produit ; la borne par délégation (§4.3, profil de l'intermédiaire) viendra
  avec les délégations (incrément 1G) et la souscription.
- Reportés : frais Carte Brune (phase 5, avec l'extension CEDEAO), échéances sur une durée supérieure à 12 mois,
  coût de police réparti sur les échéances, relances et prélèvements des échéances (phase 3, encaissements).

## Options écartées

| Option | Raison |
|---|---|
| Fractionnement comme étape de chaque garantie | La majoration et l'échéancier valent pour tout le contrat ; une option par garantie permettrait des choix incohérents. |
| Échéances égales, écart d'arrondi sur la dernière | Le coût de police est dû à la souscription ; porter les restes sur la première échéance garde les suivantes rondes et égales. |
| Durée en jours | Le marché vend des contrats de 1, 3, 6 et 12 mois ; les jours viendront avec les avenants et résiliations, au prorata exact. |
| Plancher après le court terme | Un contrat de 1 mois serait porté au tarif minimum annuel ; le §4.3 place la durée après les planchers. |
