# ADR-0036 — Demande de paiement Orange Money du devis prêt à émettre

- **Statut** : acceptée
- **Date** : 2026-12-24
- **Décideurs** : Direction Technique, finance, souscription, distribution, conformité, architecte
- **Plan directeur** : décision n°8 (comptes marchands), décision n°12 (mobile money d'abord), décision n°19
  (moyens de paiement), §5.1 (étape 10 « Encaisser »), §5.4 (paiement et prise d'effet), ADR-0016 (corbeille de
  tâches), ADR-0034 (acceptation), ADR-0035 (transmission et `READY_TO_BIND`)

## Contexte

Un devis accepté, puis pris en charge par un agent (ADR-0035), doit être payé avant l'émission : dans la zone CIMA,
la garantie commence au plus tôt au paiement confirmé (§5.4). En Guinée, Orange Money porte l'essentiel des comptes
de monnaie mobile (décision n°12). Le client paie sur son téléphone ; l'opérateur confirme par une notification, qui
peut arriver en retard, deux fois, ou jamais. Le paiement est dirigé vers le compte marchand de l'assureur, ou du
distributeur quand il agrège (décision n°8).

Le contrat marchand avec Orange Money Guinée (ou un agrégateur), son API exacte et ses identifiants n'existent pas
encore ; le rôle Finance, la caisse et le rapprochement bancaire non plus.

## Décision

- **Contrôle final.** L'agent qui travaille seul passe le devis accepté à `READY_TO_BIND` par un contrôle final
  (`completeQuoteFinalCheck`), comme la prise en charge d'un dossier transmis : le paiement se demande sur un devis
  `READY_TO_BIND`, et seulement là.
- **Module `billing` (« Encaissement »).** Une demande de paiement porte une référence unique `PAI-` suivie de dix
  caractères Crockford, le devis, le moyen (`ORANGE_MONEY`), le prestataire, le montant et la devise, l'échéance
  n/N, le téléphone du payeur (normalisé E.164), le compte marchand, et sa trace (créée, notifiée, confirmée avec la
  transaction de l'opérateur, refusée avec le motif, annulée, expirée, dernière interrogation). États : `CREATED`,
  `PENDING`, `CONFIRMED`, `FAILED`, `EXPIRED`, `CANCELLED` (§5.4) ; une seule demande active par devis (index unique
  partiel) ; aucune après une demande confirmée.
- **Montant.** Le montant vient du devis figé, jamais de la requête : la première échéance de l'échéancier, sinon la
  prime totale. Le téléphone proposé est celui du client ; l'agent peut le changer (un proche paie).
- **Compte marchand.** Un compte par locataire et par moyen (`merchant_account` : titulaire `INSURER` ou
  `DISTRIBUTOR`, nom, code). Sans compte, pas de proposition et `409 MERCHANT_ACCOUNT_MISSING`.
- **Passerelle.** Port `MobileMoneyGateway` (demander, interroger, annuler, lire une notification) ; un simulateur en
  développement et en tests, une passerelle « indisponible » par défaut en production tant que l'adaptateur réel
  n'existe pas. Un refus de l'opérateur à la demande rend la demande `FAILED` et `503 PAYMENT_UNAVAILABLE`.
- **Notifications signées.** `POST /webhooks/payments/{prestataire}`, sans jeton ni locataire : la signature
  HMAC-SHA256 de l'horodatage et du corps (`Skyrocket-Timestamp`, `Skyrocket-Signature: v1=…`), comparée en temps
  constant, avec une tolérance de cinq minutes, est seule juge ; sinon 401 et rien ne change. Le locataire se
  retrouve par la référence (table `payment_lookup`, hors RLS, sans donnée personnelle) ; une notification sans
  demande connue est gardée comme orpheline. Chaque fait reçu est unique par (prestataire, identifiant) : une
  notification rejouée ne confirme qu'une fois. La demande est verrouillée (`select … for update`) le temps de
  l'appliquer : notification et interrogation simultanées ne confirment qu'une fois.
- **Interrogation de secours.** Un planificateur interroge l'opérateur sur les demandes ouvertes deux minutes après
  leur création, puis chaque minute ; une demande échue est annulée chez l'opérateur et passe `EXPIRED` (quinze
  minutes par défaut). L'agent peut aussi « Vérifier le statut ».
- **Anomalies.** L'argent reçu n'est jamais perdu de vue : une confirmation après l'échéance ou l'annulation
  (`LATE_CONFIRMATION`), un second paiement du même devis (`DOUBLE_PAYMENT`) ou un montant ou une devise différents
  (`AMOUNT_MISMATCH`, sans confirmer) marquent la demande et ouvrent une tâche `PAYMENT_ANOMALY` dans la file
  `TENANT_ADMIN` (72 heures), terminée à la main après remboursement ou régularisation. Chaque transition est
  journalisée (`payment.requested`, `payment.confirmed`, `payment.failed`, `payment.cancelled`, `payment.expired`,
  `payment.anomaly`).
- **Droits.** Demander, annuler, vérifier : agent souscripteur ou administrateur du locataire ; lire : aussi le
  courtier. Un devis d'un autre locataire n'existe pas (404).
- **API et écrans.** Contrat `billing.yaml` : `getQuotePaymentRequests` (demandes du devis et proposition),
  `requestPayment` (risque `high`), `getPaymentRequest`, `cancelPaymentRequest` (sous `If-Match`),
  `checkPaymentRequest`. La souscription montre le panneau « Paiement » (proposition, téléphone du payeur, attente
  relue toutes les 3 s, issue, anomalie, demandes précédentes) ; la corbeille nomme « Anomalie de paiement ». En
  développement, `GET /dev/payments` et `POST /dev/payments/{référence}/confirmation|failure` jouent le client.

## Conséquences

- L'agent suit le paiement sans quitter le devis ; le courtier voit qu'il est confirmé. L'émission (incrément
  suivant) pourra exiger une demande confirmée et dater la prise d'effet de sa confirmation.
- Le simulateur suit le protocole réel (notification signée, interrogation, annulation) : l'adaptateur Orange Money
  ne remplacera que la passerelle.
- Reportés :
  - adaptateur Orange Money Guinée réel (contrat marchand, API, identifiants, liste d'adresses de l'opérateur) ;
  - caisse agence, virement et chèque (incrément suivant) ; carte bancaire, prélèvement, autres portefeuilles ;
  - remboursements par le même canal, rapprochement quotidien automatique, traitement des orphelines ;
  - reversements à l'assureur et bordereaux quand le distributeur agrège ; mandat d'encaissement du courtier ;
  - rôle Finance (les anomalies vont à l'administrateur du locataire) et écran des comptes marchands.

## Options écartées

| Option | Raison |
|---|---|
| Notification authentifiée par jeton OAuth du locataire | L'opérateur ne détient aucun jeton de la plateforme ; la signature par secret partagé et la référence suffisent et n'exposent rien. |
| Confirmation par la seule notification | Une notification perdue laisserait le client payé sans contrat ; l'interrogation de secours est exigée par le §5.4. |
| Montant saisi dans la demande | Ouvrirait la porte à un encaissement différent du prix accepté ; le montant suit le devis figé. |
| Rejet silencieux d'une confirmation tardive ou en double | L'argent du client serait reçu sans trace exploitable ; la tâche de régularisation garantit son traitement. |
| Demande de paiement dès l'acceptation | Le paiement précéderait la décision de souscription de l'agent ; `READY_TO_BIND` est le point où la vente est décidée. |
