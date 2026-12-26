# ADR-0037 — Caisse agence, virement et chèque

- **Statut** : acceptée
- **Date** : 2026-12-24
- **Décideurs** : Direction Technique, finance, souscription, distribution, conformité, architecte
- **Plan directeur** : décision n°19 (moyens de paiement), §5.4 (paiement, caisse, double validation), ADR-0016
  (corbeille de tâches), ADR-0028 (double validation), ADR-0036 (demande de paiement Orange Money)

## Contexte

Orange Money ne couvre pas tous les clients (ADR-0036). Le plan directeur (§5.4) prévoit aussi les espèces, le
virement et le chèque, encaissés hors ligne. En agence, l'agent reçoit les espèces dans une caisse qu'il ouvre le
matin et clôture le soir ; le montant compté peut différer du montant attendu, et cet écart doit être justifié puis
validé par quelqu'un d'autre que le caissier. Un virement ou un chèque se déclare quand le client l'annonce ou le
remet, mais l'argent n'est acquis qu'une fois vu sur le relevé bancaire : là encore, la confirmation revient à une
autre personne que le déclarant.

Il n'existe ni rôle Finance ni rôle superviseur d'agence, ni import de relevés bancaires, ni émission de documents.

## Décision

- **Moyens hors ligne dans le même module.** `CASH`, `BANK_TRANSFER` et `CHEQUE` rejoignent `ORANGE_MONEY` dans la
  table des demandes de paiement : un seul historique par devis, la même règle « une demande active, rien après une
  demande confirmée », le même montant venu du devis figé. Une demande hors ligne n'a ni téléphone ni échéance ; elle
  porte le nom du payeur s'il n'est pas le client, la référence du virement ou le numéro du chèque, la banque
  émettrice du chèque, le reçu et la session de caisse des espèces, et le valideur.
- **Compte bancaire.** Un compte `BANK` du locataire (`merchant_account`) reçoit les espèces déposées, les virements
  et les chèques. La proposition liste chaque moyen offert avec son compte : Orange Money avec le compte marchand,
  les trois autres avec le compte bancaire. Sans compte pour un moyen, `409 MERCHANT_ACCOUNT_MISSING`.
- **Caisse.** Une session de caisse par caissier ouverte à la fois (`cash_session`, index unique partiel), avec son
  fonds. Encaisser des espèces exige une caisse ouverte (`409 CASH_SESSION_REQUIRED`) et reste sous un plafond par
  session (`409 CASH_CEILING_EXCEEDED`, 20 000 000 GNF par défaut, `skyrocket.payments.cash.ceiling`) ; la demande
  naît confirmée avec un reçu `REC-année-numéro` (compteur par locataire et par année). Un reçu ne s'annule pas : une
  erreur se porte en écart à la clôture.
- **Clôture et approbation.** Le caissier, et lui seul, clôture avec le montant compté ; le serveur calcule l'écart
  (compté − fonds − espèces encaissées), jamais lu dans la requête ; une justification est obligatoire si l'écart
  n'est pas nul ; le bordereau de dépôt est facultatif. La clôture ouvre une tâche `CASH_CLOSING` (file
  `TENANT_ADMIN`, 24 heures, caissier exclu) ; un administrateur qui n'est pas le caissier approuve, ce qui termine la
  tâche. Le montant attendu se lit en direct tant que la caisse est ouverte et se fige à la clôture.
- **Double validation des virements et chèques.** La déclaration laisse la demande en attente, sans échéance, et
  ouvre une tâche `PAYMENT_VALIDATION` (file `TENANT_ADMIN`, 72 heures, déclarant exclu). Un administrateur qui n'est
  pas le déclarant confirme la réception (référence du relevé facultative, à défaut la référence déclarée sert de
  transaction) ou rejette avec un motif ; la tâche se termine. La confirmation est refusée si le devis est déjà payé
  par une autre demande. Le superviseur du §5.4 est, à ce lot, l'administrateur du locataire.
- **Concurrence.** Chaque demande de paiement d'un devis prend un verrou consultatif PostgreSQL par devis
  (`pg_advisory_xact_lock`) : deux encaissements simultanés, nés confirmés, ne paient pas deux fois.
- **Traçabilité.** Journal chaîné : `cash.opened`, `cash.closed`, `cash.approved`, et pour les paiements
  `payment.requested`, `payment.confirmed` (avec le valideur), `payment.failed`, `payment.cancelled`.
- **API et écrans.** Contrat `billing.yaml` : `requestPayment` accepte les quatre moyens ; `confirmPaymentRequest` et
  `rejectPaymentRequest` (sous `If-Match`, risque `high`) ; `listCashSessions` (curseur), `createCashSession`,
  `getCashSession` (avec ses reçus), `closeCashSession` et `approveCashSession` (sous `If-Match`, risque `high`). La
  souscription propose le choix du moyen et ses champs, affiche le reçu, la déclaration en attente et, pour
  l'administrateur qui n'a pas déclaré, « Confirmer la réception » et « Rejeter » ; la page « Caisse » ouvre, liste
  les reçus, clôture et, pour l'administrateur, liste les caisses à valider et les approuve ; la corbeille nomme
  « Paiement à valider » et « Clôture de caisse ».

## Conséquences

- L'agence encaisse tous les clients, y compris sans portefeuille mobile ; chaque franc reçu en espèces a un reçu et
  appartient à une caisse dont l'écart est justifié et approuvé.
- Personne ne confirme seul son propre encaissement hors ligne : le caissier n'approuve pas sa clôture, le déclarant
  ne confirme pas son chèque.
- Reportés :
  - import des relevés bancaires et rapprochement automatique des virements et chèques ;
  - annulation d'un reçu et remboursement en espèces ;
  - impression du reçu (avec l'émission des documents) ;
  - dépôt bancaire des espèces rapproché du bordereau ;
  - plafond par agent ou par agence, et caisse partagée par plusieurs agents ;
  - carte bancaire et prélèvement ;
  - prise d'effet d'un paiement par chèque selon le pack juridictionnel (encaissement effectif) ;
  - rôles Finance et superviseur d'agence distincts de l'administrateur.

## Options écartées

| Option | Raison |
|---|---|
| Une table par moyen de paiement | Disperserait l'historique d'un devis et dupliquerait la règle « une demande active » ; les colonnes propres aux moyens sont facultatives et bornées par des contraintes. |
| Écart de caisse saisi par le caissier | L'écart doit résulter du compté et des reçus ; le serveur le calcule et ne le lit jamais. |
| Confirmation du chèque par le déclarant | Contraire à la double validation du §5.4 ; l'argent n'est acquis qu'une fois vu par un second valideur. |
| Annulation d'un reçu d'espèces | Ouvrirait une fraude simple (encaisser, annuler, garder) sans contrôle ; l'écart justifié et approuvé couvre l'erreur. |
| Contrainte d'unicité sur les demandes confirmées | Casserait la détection du double paiement Orange Money (ADR-0036) ; le verrou par devis empêche le doublon hors ligne. |
