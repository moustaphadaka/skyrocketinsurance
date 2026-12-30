# ADR-0048 — Relances et procédure de non-paiement : avis d'échéance, mise en demeure, suspension, résiliation

- **Statut** : acceptée
- **Date** : 2026-12-30
- **Décideurs** : Direction Technique, architecte, Direction Juridique, gestion, finance, relation client
- **Plan directeur** : §5.7 (relances multicanal J-30, J-7, J-1, J+1 paramétrables ; tacite reconduction impayée →
  procédure de non-paiement du pack), §5.8 (quittance, lettrage), §5.11 (notification « Échéance proche »), §11 (pack
  juridictionnel), §10 (actes datés, jamais rétroactifs) ; ADR-0005 (pack), ADR-0006 (frise du contrat), ADR-0041
  (messages), ADR-0045 (quittancement), ADR-0047 (renouvellements)

## Contexte

Après la 3E, une échéance émise attendait son paiement sans que personne n'en soit prévenu. Le client ne recevait
aucun avis avant la date, l'agent n'avait aucune liste des impayés, et un contrat dont la prime restait impayée
restait couvert indéfiniment, y compris un contrat annuel renouvelé par tacite reconduction (ADR-0047). L'article 13
du Code CIMA prévoit pourtant une mise en demeure, une suspension de la garantie trente jours après, puis la
résiliation dix jours plus tard.

## Décision

- **Relances.** Les décalages, en jours par rapport à la date d'échéance, viennent de la propriété
  `skyrocket.receivables.reminder-offsets` (défaut `-30,-7,-1,1`) ⚠️. Ils concernent les quittances `PREMIUM` émises
  (`ISSUED`) d'un contrat ni annulé ni résilié à la date de la passe.
  - Une passe envoie au plus une relance par échéance : la plus récente qui est due. Une relance manquée n'est pas
    rattrapée, et aucune relance n'est envoyée après une relance d'un décalage plus grand (`ReminderSchedule`,
    `billing`).
  - Chaque relance est tracée dans `billing.invoice_reminder` (une par échéance et par décalage), même si le client n'a
    pas de téléphone.
  - Avant l'échéance, le client reçoit l'avis `PREMIUM_DUE_SOON` ; après, `PREMIUM_OVERDUE`. Les échéances d'une
    proposition de renouvellement ouverte ne reçoivent que l'avis d'échéance, jamais de relance d'impayé.
  - Le premier décalage positif (J+1) ouvre aussi la tâche `PREMIUM_FOLLOW_UP` « Prime à relancer » dans la file
    `UNDERWRITER`, avec un délai de 48 h. Elle se ferme `PAID` au lettrage de l'échéance, ou `POLICY_ENDED` à la
    résiliation par la procédure.
  - Le message n'a pas de lien de paiement : le paiement depuis l'espace client n'est pas encore fait ⚠️.
- **Procédure de non-paiement du pack.** Le pack juridictionnel (ADR-0005) gagne un bloc facultatif `nonPayment` :
  `formalNoticeAfterDays`, `suspensionAfterDays` et `cancellationAfterDays`, entiers ≥ 1. Le pack de dev GN 2026.1
  porte 10, 30 et 10, les valeurs de l'art. 13 du Code CIMA, à faire valider par la Direction Juridique ⚠️. Le pack
  qui s'applique est celui du prix figé du contrat. Sans pack ou sans bloc, le contrat n'a que les relances. Aucun
  pack de production ne porte ce bloc avant cette validation.
- **Une procédure par contrat** (`policy.dunning`, une ligne par échéance), sur la plus ancienne échéance impayée de
  ses termes acquis (`DunningSteps`). Chaque étape est faite et datée **le jour de la passe**, jamais
  rétroactivement :
  1. **Mise en demeure** à `dueDate + formalNoticeAfterDays`. Elle produit l'avis de mise en demeure en PDF (document
     `FORMAL_NOTICE` du contrat, qui cite l'art. 13), le journal `policy.formal_notice`, et le message
     `FORMAL_NOTICE` au client avec la date de suspension.
  2. **Suspension** à `noticeOn + suspensionAfterDays` : transaction `SUSPENSION` de motif `UNPAID_PREMIUM`, faite
     par l'acteur technique `system:dunning` sans contrôle de délégation. L'attestation est annulée et le client reçoit
     `POLICY_SUSPENDED_UNPAID` avec la date de résiliation. Si le contrat n'est pas en vigueur ce jour-là, la
     suspension attend.
  3. **Résiliation** à `suspendedOn + cancellationAfterDays` : transaction `CANCELLATION` de motif `NON_PAYMENT`, sans
     ristourne. Le règlement de l'ADR-0045 annule les échéances suivantes. L'échéance impayée reste due (`ISSUED`) :
     c'est une créance de l'assureur, recouvrée hors de la plateforme au lot 1 ⚠️.
- **Le paiement arrête la procédure.** Le lettrage la clôt (`PAID`). Si elle avait suspendu le contrat, il est remis
  en vigueur le lendemain du paiement (ou de la suspension, si elle est postérieure), sans report du terme ⚠️, avec
  une transaction `REINSTATEMENT` et une nouvelle attestation. La remise en vigueur passe sous un point de reprise :
  son échec ne fait pas échouer le paiement, et la passe suivante la reprend. La procédure se clôt `POLICY_ENDED` si
  l'échéance est annulée ou si le contrat est résilié, annulé ou échu. Une remise en vigueur à la main ne l'arrête
  pas.
- **Tâche planifiée.** `ReceivablesSweep` passe chaque jour sur chaque locataire, après les renouvellements
  (`skyrocket.receivables.sweep.cron`, 00:40 UTC). Elle est activée par `skyrocket.receivables.sweep.enabled`,
  désactivée par défaut et activée en dev. Chaque échéance a sa transaction : les relances d'abord, puis la
  procédure. Un échec est journalisé et compté, sans arrêter la passe, et une deuxième passe le même jour ne fait rien
  de plus. En dev seulement (`skyrocket.receivables.dev-sweep=true`), `POST /dev/receivables/sweep?on=…&policyId=…`
  joue la passe d'un jour donné, pour un contrat ou pour le locataire (rôle `TENANT_ADMIN`), et rend le bilan.
- **API** (`contracts/openapi/policy.yaml`) :
  - la quittance d'un contrat gagne `reminders` (`offsetDays`, `remindedOn`) et `dunning` (étape `FORMAL_NOTICE`,
    `SUSPENDED`, `CANCELLED` ou `CLOSED`, dates faites et prévues, issue `PAID` ou `POLICY_ENDED`), et le lien
    `formalNotice` vers l'avis ;
  - `listReceivables` (`GET /receivables`, risque `read`, `UNDERWRITER` ou `TENANT_ADMIN`) donne le portefeuille
    « Impayés » : échéances passées des contrats en vigueur ou suspendus aujourd'hui, avec leur étape (`OVERDUE`,
    `FORMAL_NOTICE`, `SUSPENDED`) et la prochaine étape datée, triées par retard puis montant décroissants, avec un
    curseur ;
  - le pack (`platform.yaml`) expose `nonPayment` ; l'espace client (`portal.yaml`) donne `formalNoticeOn` et
    `suspensionOn` de l'échéance en procédure ; `task.yaml` gagne `PREMIUM_FOLLOW_UP` (et `REFUND_PAYMENT`, qui y
    manquait).
- **Écrans.**
  - `mfe-subscription` : la page « Impayés » (`/souscription/impayes`) a son entrée dans la navigation à côté de « À
    renouveler ». Dans les quittances du contrat, chaque échéance dit ses relances (« Relancée le … (J-30) ») et
    l'étape de sa procédure avec la suite prévue ; le bouton « Avis de mise en demeure » télécharge le PDF.
  - Espace client : l'échéance mise en demeure dit « votre garantie sera suspendue le … sans paiement », puis, une
    fois la date atteinte et le contrat suspendu, comment la rétablir.
  - Corbeille : la tâche d'appel a son libellé, et son issue « Contrat terminé ».
- **Parcours.** Dans `e2e:arazzo`, un cinquième contrat, trimestriel, reste impayé, et l'administrateur joue la passe
  par la route de dev à des dates futures :
  - J-30 : relance et avis au client ;
  - J+1 : relance et tâche « Prime à relancer » de l'agent ;
  - J+10 : mise en demeure et avis PDF ;
  - trente jours plus tard : garantie suspendue (`UNPAID_PREMIUM`) ;
  - dix jours encore : contrat résilié (`NON_PAYMENT`), échéances 3 et 4 annulées, tâche fermée.

## Conséquences

- Le client est prévenu avant chaque échéance et après un retard. L'agent voit les impayés du jour et l'étape de
  chacun, et rappelle le client à J+1. La garantie d'un contrat impayé s'arrête au terme de la procédure du pack, sans
  geste manuel ni oubli.
- Les actes de la procédure sont des transactions ordinaires de la frise (ADR-0006) : historique, attestation,
  couverture à une date et lecture « telle que connue » s'appliquent sans cas particulier.
- Une juridiction sans bloc `nonPayment` garde les relances seules : la procédure s'ouvre pays par pays, une fois les
  délais validés.
- Le portefeuille « Impayés » se lit à la date du jour : une passe jouée à une date future en dev produit des étapes
  datées dans le futur, que le portefeuille du jour ne montre pas.
- ⚠️ À valider avec la Direction Juridique, la gestion, la finance et la relation client :
  - les délais du pack et le texte de l'avis de mise en demeure ;
  - la remise en vigueur le lendemain du paiement, sans report du terme ;
  - les décalages de relance par propriété (et non par produit) ;
  - l'absence de lien de paiement dans les messages ;
  - la créance laissée due après la résiliation.
- Hors périmètre de cet incrément :
  - paiement depuis l'espace client et lien de paiement ;
  - lettre recommandée (l'avis PDF est remis par l'agent) et appel automatisé ;
  - paramètres des relances dans l'atelier ; délai de grâce ; lettrage partiel ; recouvrement contentieux ;
  - procédure d'un devis ou d'une quittance de remboursement.

## Options écartées

| Option | Raison |
|---|---|
| Délais de la procédure dans le produit | Ils viennent de la loi du pays (art. 13 du Code CIMA, adapté par juridiction) : le pack juridictionnel est l'endroit des règles réglementaires (ADR-0005), et le prix figé du contrat garde le pack de sa souscription. |
| Rattraper toutes les relances manquées | Une passe manquée enverrait d'un coup plusieurs messages contradictoires (« à payer le… », « reste impayée ») : seule la plus récente due part. |
| Suspension et résiliation datées à l'échéance théorique | Un acte rétroactif contredirait la frise bi-temporelle et ce que l'assuré a lu (§10) ; l'acte est daté du jour de la passe. |
| Une procédure par échéance | Plusieurs mises en demeure et suspensions pour un même contrat ; une seule procédure, sur la plus ancienne échéance, porte la garantie du contrat. |
| Annuler l'échéance impayée à la résiliation | La prime de la période couverte reste due à l'assureur ; l'effacer cacherait la créance. |

## Références

- Migrations :
  - `backend/core-platform/src/main/resources/db/migration/billing/V2026_12_30_1000__relances.sql` ;
  - `db/migration/policy/V2026_12_30_1005__non_paiement.sql` ;
  - `db/migration/task/V2026_12_30_1010__relance_prime.sql`.
- `backend/core-platform/src/main/java/com/skyrocket/core/` :
  - règles : `billing/ReminderSchedule`, `policy/DunningSteps` ;
  - relances et procédure : `policy/PolicyReceivables`, `policy/ReceivablesSweep`, `policy/FormalNotices`,
    `policy/PolicyLifecycle` ;
  - portefeuille : `policy/ReceivablesPortfolio`, `policy/PolicyRepository` (`receivables`) ;
  - pack : `referential/JurisdictionPack` ; messages : `notification/internal/ClientNotifications`.
- Pack de dev : `backend/core-platform/src/main/resources/jurisdiction-packs-dev/GN/2026.1.json`.
- Contrats : `contracts/openapi/policy.yaml`, `portal.yaml`, `platform.yaml`, `task.yaml`.
- Écrans :
  - `frontend/apps/mfe-subscription/src/policies/ReceivablesPage.tsx`, `InvoicesSection.tsx` ;
  - `frontend/apps/mfe-customer-portal/src/ContractPage.tsx`.
