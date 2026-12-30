# ADR-0047 — Renouvellements : proposition du terme suivant, acceptation par le paiement, tacite reconduction

- **Statut** : acceptée
- **Date** : 2026-12-30
- **Décideurs** : Direction Technique, architecte, actuariat, souscription, gestion, finance
- **Plan directeur** : §5.6 (transaction « Renouvellement » : nouvelle période, nouvelle quittance, remise commerciale
  revue ; « IN_FORCE → EXPIRED : terme atteint sans renouvellement »), §5.7 (proposition N jours avant l'échéance,
  politique de migration de version, tacite reconduction, contrat temporaire, portefeuille à renouveler), §4.2
  (paramètres de cycle de vie), §10 (modèle bi-temporel) ; ADR-0006 (frise du contrat), ADR-0045 (quittancement),
  ADR-0046 (avenants), ADR-0033 (questionnaire), ADR-0032 (règles de souscription), ADR-0044 (workflows Arazzo)

## Contexte

Après la 3D, un contrat se gérait pendant son terme (suspension, remise en vigueur, résiliation, annulation, avenant),
mais rien ne se passait à son échéance : le dernier jour couvert passé, il restait « En vigueur » sans période ni
quittance nouvelles, et l'agent n'avait aucune liste des contrats à renouveler. Un contrat annuel automobile se
renouvelle pourtant par tacite reconduction, et un contrat temporaire s'arrête faute de paiement.

## Décision

- **Une proposition par terme** (`policy.renewal`, migration `V2026_12_29_2300__renouvellements.sql`). Le terme
  courant est numéroté (`term`, 1 à l'émission) et daté (`termStartsOn`). La proposition porte le terme suivant
  (`term + 1`), sa période, sa version, son risque, son prix, ses changements et son état : `PROPOSED`, `ACCEPTED`,
  `DECLINED`, `LAPSED`, `WITHDRAWN`. Il y a au plus une proposition ouverte par contrat.
- **Fenêtre de proposition.** Elle va de `endsOn − noticeDays` au dernier jour couvert `endsOn`, inclus.
  `noticeDays` est la propriété `skyrocket.renewals.notice-days` : 30 par défaut, 400 en dev pour qu'un contrat émis
  le jour même se renouvelle dans les parcours ⚠️. Le contrat doit être `IN_FORCE` à son dernier jour couvert.
- **Période et mode.** La période suivante commence le lendemain du dernier jour couvert et dure le terme du nouveau
  prix. Un terme de 12 mois se renouvelle par **tacite reconduction** (`TACIT`), tout autre terme est **temporaire**
  (`TEMPORARY`) ⚠️.
- **Version.** Le renouvellement se fait sur la version du contrat tant qu'elle est publiée, sinon sur la version
  publiée la plus récente du produit ⚠️ (politique « maintenir la version d'origine tant qu'elle est en vente »).
  Le prix est calculé à la date de la nouvelle période, avec le pack en vigueur à cette date. Une règle d'exclusion ou
  de renvoi refuse le renouvellement (409 `UNDERWRITING_RULE`), comme l'avenant.
- **Seules les conditions de vente changent.** Une réponse se revoit si la question est non contractuelle (remise,
  fractionnement) ou si le contrat n'y a pas répondu (question ajoutée par une nouvelle version). Une réponse
  contractuelle différente est refusée (400 `NOT_ALLOWED`, « modifiez le contrat par avenant ») ⚠️. La formule et les
  garanties ne changent pas.
- **Les échéances du terme suivant sont émises avec la proposition.** Ce sont des quittances `PREMIUM` ordinaires de
  l'ADR-0045, numérotées par terme (`term`), payables à partir du début de la nouvelle période. Préparer de nouveau une
  proposition ouverte la remplace : ses échéances non payées sont annulées.
- **Le paiement de la première échéance du terme accepte la proposition et renouvelle le contrat**, quel que soit le
  mode, une seule fois. Le renouvellement enregistre :
  - la transaction `RENEWAL`, datée du début de la nouvelle période, sur la frise de l'ADR-0006 (`PolicyTimeline.renew`) ;
  - le nouvel en-tête du contrat (terme, période, version, risque et prix) ;
  - les conditions particulières de renouvellement ;
  - l'attestation de la nouvelle période, « Pas encore en vigueur » jusqu'à son début ; l'attestation en cours reste
    valide jusqu'à l'échéance ;
  - le journal `policy.renewed` et l'événement `PolicyRenewed`.

  L'en-tête passe au nouveau terme dès l'acceptation, même avant son début ; le renouvellement suivant se décide une
  fois ce terme commencé. Aucun acte daté ne prend effet avant le dernier renouvellement, comme avant le dernier
  avenant (ADR-0046). Les calculs de terme (ristourne, prorata, date de re-tarification) partent de `termStartsOn` ;
  l'annulation part toujours du début d'origine.
- **Échéance atteinte.** La tâche planifiée `RenewalSweep` passe une fois par jour sur chaque locataire
  (`skyrocket.renewals.sweep.cron`, 00:20 UTC). Elle est activée par `skyrocket.renewals.sweep.enabled` : désactivée
  par défaut, à activer par environnement comme l'interrogation des paiements, activée en dev. Elle :
  - prépare une proposition pour les contrats en vigueur dans la fenêtre ;
  - le lendemain du dernier jour couvert, renouvelle par tacite reconduction un contrat dont la proposition est
    restée ouverte, même impayée ⚠️ ;
  - fait expirer une proposition temporaire (`LAPSED`, échéances annulées, contrat `EXPIRED`).

  Un échec sur un contrat n'arrête pas les autres. Relancer la tâche ne change rien de plus.
- **Non-renouvellement.** Le motif est `INSURED_REQUEST` ou `INSURER_DECISION`. La décision de l'assureur demande le
  pouvoir de résilier de la délégation. Le non-renouvellement est possible jusqu'au dernier jour couvert, même avant
  l'ouverture de la fenêtre. Il enregistre la transaction `NON_RENEWAL`, datée du lendemain de l'échéance et sans
  changer la frise, avec un avis de non-renouvellement (PDF). La proposition ouverte passe `DECLINED` et ses échéances
  sont annulées. Plus aucune proposition n'est possible pour ce terme.
- **Gestion pendant une proposition.** Un avenant, une suspension ou une résiliation retirent la proposition ouverte
  (`WITHDRAWN`, échéances annulées) ⚠️. L'agent la prépare de nouveau sur le risque courant.
- **API** (`contracts/openapi/policy.yaml`) :

  | Opération | Requête | Risque |
  |---|---|---|
  | `simulatePolicyRenewal` | `POST /policies/{id}/renewal-simulations` | lecture |
  | `preparePolicyRenewal` | `POST /policies/{id}/renewals`, sous `If-Match` ; rend la proposition et l'ETag du contrat | `low` |
  | `getPolicyRenewal` | `GET /policies/{id}/renewal` ; 404 sans proposition | lecture |
  | `declinePolicyRenewal` | `POST /policies/{id}/non-renewal`, sous `If-Match` | `high` |
  | `listRenewals` | `GET /renewals`, portefeuille « À renouveler » | lecture |

  Le portefeuille liste les contrats en vigueur dans la fenêtre et les propositions ouvertes. Il trie par jours
  restants, puis par prime du terme décroissante ⚠️, avec un curseur.

  Les gabarits HAL-FORMS `preparePolicyRenewal` (dans la fenêtre) et `declinePolicyRenewal` sont donnés aux
  souscripteurs et administrateurs, jamais au courtier. Le contrat expose aussi `term`, `termStartsOn` et le résumé
  `renewal`, et ses quittances leur `term`. L'espace client donne le terme et sa date de début.
- **Écrans** (`mfe-subscription`). La page du contrat a une section « Renouvellement » :
  - elle dit l'ouverture de la fenêtre ou l'état de la proposition (terme, période, mode, prime TTC du terme) ;
  - « Préparer le renouvellement » montre les seules conditions de vente du questionnaire, préremplies, et une
    simulation : terme, période, mode, version, primes TTC du terme actuel et du terme proposé, conditions revues ;
  - puis « Proposer le renouvellement » ;
  - « Ne pas renouveler » demande un motif.

  Les quittances du terme suivant se lisent « Renouvellement — échéance 1 sur 4 », et le portefeuille « À
  renouveler » a son entrée dans la navigation. Dans l'espace client, l'échéance se lit « Renouvellement — prime à
  payer avant le … », la période est celle du terme en cours et le client voit depuis quand il est assuré.
- **Workflows Arazzo** (`renouvellement.arazzo.yaml`, ADR-0044 ; souscripteur ou administrateur) :
  - `renouvelerContrat` (risque `low`) : simulation, lecture du contrat, proposition sous l'ETag lu ;
  - `nePasRenouveler` (risque `high`) : lecture, non-renouvellement, lecture de la proposition refusée.

  Dans `e2e:arazzo`, un contrat annuel est renouvelé avec une remise de 5 % : l'échéance du terme 2 est payée par
  virement validé, puis on contrôle le terme 2, la transaction `RENEWAL` et la nouvelle attestation. Le contrat
  trimestriel n'est pas renouvelé, puis il est résilié. Dans `e2e:subscription`, la proposition est préparée depuis
  l'écran.

## Conséquences

- Le contrat suit son échéance : l'agent voit ce qui arrive à terme, propose le terme suivant en quelques secondes,
  et le paiement de la première échéance suffit à renouveler, sans nouvelle souscription ni nouveau devis.
- L'en-tête du contrat porte désormais la **période courante la plus récente**. Une lecture « à une date » de la
  couverture passe par la frise, déjà bi-temporelle (ADR-0006). Les documents et l'attestation du terme précédent
  restent consultables.
- Le prix du terme suivant est un nouveau prix : la remise revue, le pack ou la version de renouvellement peuvent le
  changer. La simulation montre l'avant et l'après.
- Un contrat annuel impayé à l'échéance est renouvelé par tacite reconduction, ses échéances restant dues ⚠️ : la
  procédure de non-paiement du pack (mise en demeure, suspension, résiliation) viendra avec les relances.
- ⚠️ À valider avec l'actuariat, la souscription, la gestion et la finance :
  - le délai de proposition par propriété (et non par produit) ;
  - le mode déduit de la durée du terme ;
  - le renouvellement tacite impayé ;
  - le retrait de la proposition par un acte de gestion ;
  - l'absence de préavis de non-renouvellement ;
  - le tri du portefeuille ;
  - la politique de migration de version.
- Hors périmètre de cet incrément :
  - avis d'échéance et relances (J-30, J-7, J-1, J+1), notification de l'assuré ;
  - procédure de non-paiement ;
  - paramètres de cycle de vie du produit dans l'atelier (délai de proposition, politique de migration, préavis) ;
  - délai de grâce et renouvellement après l'échéance ;
  - bonus-malus ;
  - contrôle des pièces expirées ;
  - renouvellement demandé par le courtier ou depuis l'espace client ;
  - changement de formule ou de garanties au renouvellement (avenant d'abord).

## Options écartées

| Option | Raison |
|---|---|
| Nouveau contrat à chaque échéance | Le numéro, l'historique, les sinistres à venir et l'ancienneté du client se perdraient ; la frise de l'ADR-0006 porte déjà des périodes successives. |
| Renouveler à la préparation, sans attendre le paiement | Un contrat temporaire serait couvert sans prime ; le paiement de la première échéance est le consentement de l'assuré, et la tacite reconduction couvre le contrat annuel. |
| Re-tarifer sur la version en vente le jour du renouvellement, toujours | Le contrat changerait de barème et de garanties dès qu'une version sort ; la version d'origine est gardée tant qu'elle est en vente (§5.7). |
| Revoir aussi le risque au renouvellement | Le risque se déclare par avenant, contrôlé et tracé (ADR-0046) ; au renouvellement, seules les conditions de vente se négocient. |
| Risque `medium` pour la proposition | Le vocabulaire `x-agent-risk` ne connaît que `read`, `low`, `high` et `critical`. Une proposition ne couvre rien tant qu'elle n'est pas payée et se remplace librement : `low`. Le non-renouvellement met fin au contrat : `high`. |

## Références

- Migrations :
  - `backend/core-platform/src/main/resources/db/migration/policy/V2026_12_29_2300__renouvellements.sql` ;
  - `db/migration/billing/V2026_12_29_2305__quittances_terme.sql`.
- `backend/core-platform/src/main/java/com/skyrocket/core/policy/` :
  - termes et changements : `RenewalTerms`, `RenewalChanges` ;
  - proposition et acceptation : `PolicyRenewals`, `RenewalPayments` ;
  - tâche planifiée : `RenewalSweep` ;
  - contrat : `PolicyTimeline`, `PolicyController`.
- `backend/core-platform/src/main/java/com/skyrocket/core/product/ProductOffers.java` (`renewalVersion`).
- Contrats : `contracts/openapi/policy.yaml`, `contracts/openapi/portal.yaml`, `contracts/arazzo/renouvellement.arazzo.yaml`.
- Écrans :
  - `frontend/apps/mfe-subscription/src/policies/RenewalSection.tsx`, `RenewalsPage.tsx` ;
  - `frontend/apps/mfe-customer-portal/src/ContractPage.tsx`.
