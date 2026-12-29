# ADR-0046 — Avenants tarifés : re-tarification de la version du contrat, prime au prorata

- **Statut** : acceptée
- **Date** : 2026-12-29
- **Décideurs** : Direction Technique, architecte, actuariat, souscription, gestion, finance
- **Plan directeur** : §5.6 (transaction « Avenant » : prime complémentaire ou ristourne, nouvelles conditions,
  nouvelle attestation si nécessaire, simulation avant validation), §5.8 (quittance, arrondi, décision n°21), §10
  (modèle bi-temporel), §3.4 (droits) ; ADR-0006 (frise du contrat), ADR-0045 (quittancement), ADR-0033
  (questionnaire), ADR-0032 (règles de souscription), ADR-0039 (attestation)

## Contexte

Après la 3C, un contrat émis se suspendait, se remettait en vigueur, se résiliait ou s'annulait, mais son risque ne
changeait plus : changer de véhicule, déclarer une nouvelle puissance fiscale ou passer de « Tiers » à « Tous risques »
demandait de résilier puis de souscrire à nouveau. Le contrat n'avait pas non plus de risque courant distinct de celui
du devis converti, figé à l'émission (ADR-0038).

## Décision

- **Transaction `ENDORSEMENT` sur la frise de l'ADR-0006.** Motifs : `VEHICLE_CHANGE`, `RISK_CHANGE`, `PLAN_CHANGE`,
  `COVERAGE_CHANGE`. L'avenant change la formule, les garanties optionnelles ou les réponses aux questions
  **contractuelles** du questionnaire (ADR-0033) ; une question non contractuelle (remise, fractionnement) est refusée
  (400 `NOT_ALLOWED` sur `/answers/<code>`) ⚠️, un avenant qui ne change rien aussi (400 `NO_CHANGE`). Les réponses
  des questions masquées par le changement sont retirées et les questions obligatoires restent exigées, comme au devis.
- **Date d'effet** d'aujourd'hui (ou du début de la garantie s'il est futur) au dernier jour couvert, contrat
  `IN_FORCE` à cette date ; aucune transaction datée (avenant, suspension, résiliation) ne prend plus effet avant le
  dernier avenant (409 `INVALID_STATE_TRANSITION`) ⚠️ : le risque courant vaut à partir de cette date. Pas d'avenant
  rétroactif.
- **Re-tarification sur la version du contrat.** `ProductOffers.reprice` tarifie la version d'origine, qu'elle soit
  encore publiée, suspendue ou retirée du catalogue (jamais un brouillon : 409 `PRODUCT_NOT_SELLABLE`), à la date
  d'effet d'origine du contrat : même barème, même pack ; seule la saisie change. Une règle d'exclusion ou de renvoi
  déclenchée refuse l'avenant (409 `UNDERWRITING_RULE`, avec les messages des règles) ⚠️ ; un avertissement est rendu
  dans la simulation.
- **Prime au prorata** (`EndorsementPremium`, Java pur) : (nouveau − ancien) par composante (prime nette, taxes) ×
  jours restants ÷ jours du terme, bornes incluses, chaque composante au franc près (`HALF_UP`), sans coût de police
  d'avenant ⚠️ ; total arrondi selon le pack du prix figé (centaine en GNF, décision n°21), l'écart sur la ligne
  d'arrondi. Un total positif émet une quittance `PREMIUM` de prime complémentaire, sans rang d'échéance, rattachée à
  l'avenant (`endorsement` = numéro de la transaction), due à la date d'effet et payée en une fois par les moyens de
  l'ADR-0045 ; un total négatif, une quittance `REFUND` d'origine `ENDORSEMENT` (ristourne de |total|, composante par
  composante, soldée par l'administrateur comme les autres remboursements) ; un total nul, aucune quittance. Les
  échéances déjà émises d'un contrat fractionné ne changent pas ⚠️. Une annulation pour erreur d'émission rembourse
  ce qui a été payé diminué des ristournes déjà accordées, pour qu'aucune ne soit remboursée deux fois.
- **Risque courant dans l'en-tête du contrat.** Formule, garanties, réponses, variables et prix sont remplacés par
  ceux de l'avenant ; la table `policy.endorsement` garde l'avant et l'après de chaque avenant. Une résiliation
  ultérieure calcule sa ristourne sur le nouveau prix ; la prime complémentaire due avant la résiliation reste due,
  celle due à sa date ou après est annulée et déduite.
- **Documents.** L'avenant PDF liste le motif, la date d'effet, chaque réponse changée (libellé de la question, avant →
  après), la formule et les garanties si elles changent, les primes annuelles avant et après et la différence au
  prorata. Pas de nouvelles conditions particulières ⚠️ : les conditions d'origine et leurs avenants forment le
  contrat. Une nouvelle attestation n'est délivrée que si l'immatriculation change : l'ancienne est annulée à minuit
  UTC de la date d'effet, la nouvelle couvre de la date d'effet au terme (ADR-0039).
- **Toujours simulé avant d'être confirmé.** `simulatePolicyEndorsement` (lecture) rend les changements, les formules
  et garanties avant et après, les primes annuelles, l'écart au prorata, les avertissements et `newAttestation` ;
  `endorsePolicy` (risque agent `high`) enregistre sous `If-Match` et clé d'idempotence et rend le contrat relu.
  Souscripteur (`UNDERWRITER`) et administrateur ; le courtier lit seulement. Gabarit HAL-FORMS `endorsePolicy` quand
  l'acte est possible ; audit `policy.endorsed`, événement `PolicyEndorsed`.
- **Écrans.** « Modifier le contrat » sur la page Contrat : date, motif, formule, garanties et questions
  contractuelles préremplies ; la simulation montre la déclaration modifiée, la prime complémentaire ou la ristourne
  et l'attestation ; sur 412, le contrat est relu et l'avenant est à simuler de nouveau. L'historique montre chaque
  avenant avec ses changements et sa prime ; les quittances se nomment « Prime complémentaire — avenant n°2 » ou
  « Ristourne — avenant n°3 », dans l'application et dans l'espace client.
- **Workflow Arazzo** `modifierContrat` (`gestion-contrat.arazzo.yaml`, ADR-0044 ; souscripteur ou administrateur,
  risque `high`) : simulation, lecture du contrat, avenant sous l'ETag lu. `e2e:arazzo` le joue sur le contrat
  trimestriel (7 → 9 CV : prime complémentaire émise, échéances 3 et 4 inchangées, encaissée par virement validé,
  puis résiliation) ; `e2e:subscription` change l'immatriculation depuis l'écran (nouvelle attestation à la
  nouvelle plaque).

## Conséquences

- Un contrat suit son risque sans être résilié : changement de véhicule, de puissance, de formule ou de garanties en
  quelques secondes, au tarif du jour de la souscription, avec la quittance qui en découle.
- Le prix courant d'un contrat n'est plus celui du devis converti : toute lecture du prix (résiliation, couverture,
  documents) passe par l'en-tête du contrat.
- Les échéances déjà émises restent au prix d'origine : un contrat trimestriel modifié porte une prime
  complémentaire unique au lieu d'échéances recalculées ⚠️ ; la finance peut demander un rééchelonnement.
- ⚠️ À valider avec l'actuariat, la souscription et la finance : les questions non contractuelles exclues de
  l'avenant, l'absence de coût d'avenant (le pack pourra en fixer un), le refus des avenants qui déclenchent un renvoi
  (au lieu d'un renvoi à un souscripteur habilité), l'ordre des dates imposé par le dernier avenant et l'absence de
  nouvelles conditions particulières.
- Hors périmètre de cet incrément : avenant rétroactif ; avenant demandé par le courtier ou depuis l'espace client ;
  renvoi d'un avenant à un souscripteur habilité ; coût d'avenant du pack ; nouvelles conditions particulières ;
  changement de client ou de produit ; ajout d'un véhicule de flotte ; risque « à une date » (la couverture reste un
  état) ; rééchelonnement des échéances.

## Options écartées

| Option | Raison |
|---|---|
| Re-tarifer sur la version du produit en vente le jour de l'avenant | Le contrat changerait de barème et de garanties sans l'accord de l'assuré ; le changement de version relève du renouvellement. |
| Recalculer les échéances restantes d'un contrat fractionné | Des quittances déjà émises, parfois payées ou en cours de paiement, changeraient de montant ; une prime complémentaire unique laisse l'échéancier intact. |
| Prime négative à la place d'une ristourne | Une quittance de prime ne se « paie » pas en négatif : le remboursement suit le circuit de l'ADR-0045 (tâche, enregistrement sous `If-Match`). |
| Réémettre les conditions particulières à chaque avenant | Les conditions d'origine sont celles que le client a acceptées (ADR-0034) ; l'avenant les complète sans les remplacer, et l'historique garde l'un et l'autre. |

## Références

- `backend/core-platform/src/main/resources/db/migration/policy/V2026_12_29_2100__avenants.sql`,
  `db/migration/billing/V2026_12_29_2105__quittances_avenant.sql`
- `backend/core-platform/src/main/java/com/skyrocket/core/policy/` (`EndorsementReason`, `EndorsementChanges`,
  `EndorsementPremium`, `PolicyLifecycle`, `PolicyController`)
- `backend/core-platform/src/main/java/com/skyrocket/core/product/ProductOffers.java` (`reprice`)
- `contracts/openapi/policy.yaml` (`simulatePolicyEndorsement`, `endorsePolicy`),
  `contracts/arazzo/gestion-contrat.arazzo.yaml` (`modifierContrat`)
- `frontend/apps/mfe-subscription/src/policies/EndorsementForm.tsx`, `PolicyManagement.tsx`
- `frontend/scripts/e2e-arazzo.mjs`, `frontend/scripts/e2e-subscription.mjs`
