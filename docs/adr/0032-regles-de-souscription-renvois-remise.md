# ADR-0032 — Règles de souscription dans le modèle tarifaire, renvoi arbitré par tâche et remise bornée par délégation

- **Statut** : acceptée
- **Date** : 2026-12-24
- **Décideurs** : Direction Technique, Direction Juridique, souscription, direction commerciale, architecte
- **Plan directeur** : §4.2 (règles de souscription), §3.6.3 (renvoi au souscripteur et délégation), §3.5
  (délégations, « puis-je ? »), §5.1 (étape « devis »), ADR-0004 (modèle tarifaire et CEL), ADR-0016 (tâches),
  ADR-0027 (ajustement), ADR-0028 (délégations), ADR-0031 (devis)

## Contexte

Un devis ne se résume pas à un prix. Certains risques sont hors de la cible du produit (un véhicule trop
puissant), d'autres demandent l'avis d'un souscripteur plus haut placé (une valeur assurée élevée), d'autres
encore méritent seulement un conseil (pas d'antivol sur un véhicule de valeur). Ces décisions sont celles du
concepteur du produit et du porteur du risque : elles doivent suivre la version du produit, passer par le même
circuit de validation que le tarif et se vérifier avant la publication.

De son côté, l'intermédiaire accorde parfois une remise commerciale. Sa marge de manœuvre est celle de sa
délégation (§3.5) : un agent général à 10 %, le siège davantage, dans la limite de la convention du porteur. Un
renvoi doit arriver à quelqu'un qui a le niveau pour l'arbitrer, et la décision doit rester traçable.

## Décision

- **Règles dans le modèle tarifaire.** Le modèle tarifaire d'une version porte une liste `rules` : un code
  unique, un effet, une condition CEL booléenne sur les variables tarifaires et `plan` (code de la formule
  demandée), un message bilingue et, pour un renvoi, un niveau de 1 à 3. Les règles sont compilées avec le
  modèle (code en double, condition invalide ou non booléenne, niveau absent ou superflu : constats du
  contrôle PRICING) et évaluées à chaque tarification après le calcul des primes ; le résultat de la
  simulation et le prix de vente listent les règles déclenchées. Elles changent avec la version, sous le même
  circuit de validation et la même empreinte.
- **Trois effets au P0.** `EXCLUSION` refuse le devis (état `DECLINED`) : l'intermédiaire peut corriger la
  saisie et tarifer de nouveau. `REFERRAL` met le devis en attente (`REFERRED`) au niveau le plus élevé demandé
  par les renvois déclenchés. `WARNING` s'affiche sans bloquer. Une exclusion l'emporte sur un renvoi.
- **Renvoi par tâche et « puis-je ? ».** Un renvoi ouvre une tâche `QUOTE_REFERRAL` de 24 h dans la file
  `UNDERWRITER`, liée au devis. Accorder ou refuser (`POST …/referral-approval`, `…/referral-rejection`, sous
  `If-Match`) demande l'action `ARBITRATE_REFERRAL` au niveau du renvoi : la délégation propre (utilisateur ou
  organisation) et la convention du porteur doivent toutes deux l'atteindre, sinon 403 `DELEGATION_EXCEEDED`
  avec la raison (`ACCESS_DENIED` pour un rôle qui n'arbitre pas). Le lien d'action n'est offert qu'à qui peut
  arbitrer. L'accord rend le devis tarifé et émettable ; le refus exige un motif et rend le devis refusé
  définitivement. Le renvoi accordé (niveau, arbitre, instant, commentaire) reste sur le devis, sa
  re-tarification et son émission ; une nouvelle saisie l'efface et ferme la tâche (`WITHDRAWN`), l'abandon
  aussi (`CANCELLED`). Le créateur du devis peut arbitrer si sa délégation le permet (§3.6.3 lu à la lettre :
  le niveau fait foi, pas la personne).
- **Remise par variable d'ajustement et délégation.** Une remise est une variable numérique lue par une étape
  `ADJUSTMENT` ; l'offre de vente la signale (`adjustment`). À la tarification, une valeur négative demande
  `GRANT_DISCOUNT` sur sa valeur absolue : au-delà de la délégation, 400 `DISCOUNT_ABOVE_DELEGATION` sous
  `/inputs/<variable>`, avec la raison, et rien n'est enregistré. La remise n'est vérifiée qu'à la
  tarification.
- **Émission sans réévaluation des règles.** Une version publiée ne change plus : ses règles non plus.
  L'émission re-tarifie pour la TTC (ADR-0031) et fige le nouvel instantané, règles comprises, sans redemander
  d'arbitrage ni revérifier la remise.
- **Journal et écrans.** `quote.referred`, `quote.declined`, `quote.referral_approved` et
  `quote.referral_rejected` notent les règles, le niveau et le commentaire. L'atelier montre, édite et simule
  les règles ; la souscription montre les règles déclenchées, l'état du renvoi et, à l'arbitre habilité, la
  décision ; la corbeille affiche la tâche de renvoi.

## Conséquences

- Les décisions d'acceptation suivent le produit : elles se testent dans le simulateur, se valident avec le
  tarif et ne dépendent pas d'un paramétrage à côté.
- Personne n'accorde plus que sa délégation, ni en remise ni en arbitrage, et chaque refus dit pourquoi.
- La file `UNDERWRITER` est commune : un souscripteur de niveau insuffisant voit la tâche mais n'a pas
  l'action ; le routage par niveau viendra avec les files par organisation.
- Données de démonstration : Auto Particulier Guinée 0.1 a une remise de −25 à 0 % et trois règles ; un
  utilisateur `souscripteur` au siège arbitre les renvois de niveau 2.
- Reportés : accord avec ajustements imposés (surprime, franchise), pièces exigées par une règle, cotation
  manuelle, questionnaire dynamique (incrément suivant), files par niveau ou par organisation, double regard
  sur un renvoi.

## Options écartées

| Option | Raison |
|---|---|
| Règles dans un référentiel séparé du produit | Elles échapperaient au circuit de validation et à l'empreinte de la version ; deux versions ne pourraient pas avoir des règles différentes. |
| Moteur de règles dédié (DMN, Drools) | Un second langage à côté de CEL, déjà compilé et contrôlé avec le modèle tarifaire. |
| Remise comme champ propre du devis | Ne passerait pas par le moteur : ni trace, ni jeux de tests, ni plancher appliqué après. |
| Réévaluer les règles et la remise à l'émission | La version publiée ne change pas ; un second arbitrage du même devis n'apporterait rien. |
| Interdire au créateur d'arbitrer son propre devis | §3.6.3 fonde l'arbitrage sur le niveau de délégation ; le double regard reste possible plus tard. |
| Tâche affectée directement à un arbitre désigné | Il faudrait choisir une personne ; la file laisse le premier souscripteur habilité la prendre. |
