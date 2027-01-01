# ADR-0045 — Quittancement : échéancier émis, encaissement des échéances, remboursements

- **Statut** : acceptée
- **Date** : 2026-12-29
- **Décideurs** : Direction Technique, architecte, finance, gestion
- **Plan directeur** : §5.8 (quittance et ses états, lettrage, arrondi, décision n°21), §5.4 (moyens de paiement,
  comptes marchands), §5.6 (ristourne de la résiliation, remboursement de l'annulation), §5.7 (échéances), §3.4
  (droits) ; ADR-0036 (paiements), ADR-0037 (caisse, virement, chèque), ADR-0038 (quittance de la première échéance),
  ADR-0006 (frise bi-temporelle du contrat)

## Contexte

Jusqu'ici (ADR-0038), l'émission d'un contrat ne produisait qu'une quittance : celle de la première échéance, payée
avant l'émission. Un contrat fractionné (semestriel, trimestriel, ADR-0027) n'avait donc aucune trace de ses
échéances suivantes, ni moyen de les encaisser. La résiliation (3A) et l'annulation (3B) calculaient une ristourne ou
un remboursement sans dire quelles échéances tombaient ni qui devait quoi à l'assuré, et rien n'enregistrait le
remboursement effectué.

## Décision

- **Le module `billing` reste seul maître des quittances.** Deux types (`PREMIUM`, avis de prime d'une échéance ;
  `REFUND`, quittance de remboursement) et quatre états : `ISSUED`, `PAID` (prime), `CANCELLED` (prime), `REFUNDED`
  (remboursement). Une série unique `QUI-année-numéro` pour les deux types ⚠️ (la finance pourra demander une série
  distincte pour les remboursements). « En retard » n'est pas un état : c'est une prime `ISSUED` dont la date
  d'échéance est passée (UTC), exposée par le booléen `overdue` des vues.
- **Échéancier émis à l'émission du contrat.** Toutes les échéances du prix figé sont émises ensemble : la première
  est payée (lettrée au paiement du devis, comme au 2I), les suivantes restent `ISSUED` jusqu'à leur paiement. Une
  prime porte son rang (`instalment`) et le nombre d'échéances (`instalments`) ; un remboursement n'en porte pas.
- **Une demande de paiement porte sur un devis ou sur une quittance** (`subjectType` `QUOTE` ou `INVOICE` ;
  exactement l'un de `quoteId` et `invoiceId`, sinon 400). Tous les moyens de l'ADR-0036 et de l'ADR-0037 servent :
  Orange Money, espèces en caisse ouverte (reçu de caisse), virement et chèque validés par un administrateur qui ne
  les a pas déclarés. La confirmation lettre la quittance dans la même transaction (le paiement règle toute la
  quittance : pas de lettrage partiel ⚠️) et publie `InvoicePaid` ; le module `policy` écoute l'événement, rend la
  quittance acquittée en PDF et la rattache au contrat.
- **Le règlement d'une résiliation ou d'une annulation est une fonction pure** (`InvoiceSettlement`) :
  - une résiliation annule les échéances non payées dont la date est au jour de la résiliation ou après ; une
    échéance antérieure impayée reste due (en retard). Le remboursement net vaut max(0, ristourne − prime nette des
    échéances annulées), porté en prime nette sans accessoires ni taxes ⚠️, arrondi selon le pack du prix figé ;
  - une annulation annule toutes les échéances non payées ; l'erreur d'émission rembourse, composante par
    composante, ce qui a été payé, diminué des remboursements déjà accordés (ristourne d'avenant ou de résiliation,
    ajouté avec l'[ADR-0046](0046-avenants-tarifes.md)) ; la nullité ne rembourse rien ;
  - un montant nul ne produit aucune quittance de remboursement. Les simulations de résiliation et d'annulation
    annoncent le remboursement dû (`refundDue`) et le nombre d'échéances annulées (`cancelledInvoices`).
- **Le remboursement effectif est enregistré, pas exécuté.** La quittance `REFUND` crée une tâche pour
  l'administrateur, qui enregistre le remboursement fait hors de la plateforme (virement, chèque ou transfert
  Orange Money, avec la référence de l'opération ; jamais en espèces, faute de sorties de caisse ⚠️) sous `If-Match`
  de la quittance et clé d'idempotence (`recordInvoiceRefund`) : la quittance passe à `REFUNDED` avec son PDF.
- **API et écrans.** `getPolicyInvoice` (lecture, avec la proposition de paiement et les gabarits HAL-FORMS
  `requestPayment` et `recordInvoiceRefund` selon les droits) ; la page Contrat liste les quittances avec leur état
  (payée, à payer le…, en retard, annulée, à rembourser, remboursée), encaisse une échéance par le panneau de
  paiement du devis et enregistre le remboursement ; l'espace client montre « Échéance 2/4 à payer avant le … ».
- **Workflows Arazzo** (`quittancement.arazzo.yaml`, ADR-0044) : `encaisserEcheance` (agent ou administrateur,
  risque `high`) et `rembourserAssure` (administrateur, `high`), joués par `e2e:arazzo` sur un contrat trimestriel :
  deuxième échéance encaissée par virement validé, résiliation qui annule les échéances 3 et 4 et émet le
  remboursement simulé, remboursement enregistré.
- **Données de développement.** Auto Particulier Guinée 0.1 propose le fractionnement annuel, semestriel (+3 %) et
  trimestriel (+5 %) par une question obligatoire des conditions de vente : le moteur tarifaire et le contrôle n°8
  demandent une valeur pour chaque variable, les parcours répondent donc « Annuel ».

## Conséquences

- Un contrat fractionné a toutes ses échéances visibles dès l'émission, et chacune s'encaisse avec les moyens et
  contrôles déjà en place (caisse, double validation des virements et chèques).
- Résiliation et annulation disent exactement quelles échéances tombent et ce que l'assureur doit rendre ; la dette
  d'une échéance passée impayée reste due au lieu d'être effacée.
- L'avenant tarifé (3D) émet ses quittances de prime complémentaire ou de ristourne sur ce même socle (voir
  [ADR-0046](0046-avenants-tarifes.md)).
- Le renouvellement (3E) émet les échéances du terme suivant avec sa proposition : ce sont des quittances `PREMIUM`
  ordinaires, numérotées par terme (`term`), et le lettrage de la première accepte la proposition et renouvelle le
  contrat (voir [ADR-0047](0047-renouvellements.md)). La résiliation et l'annulation ne règlent que les échéances
  des termes jusqu'au terme courant ; une proposition retirée ou refusée annule ses échéances non payées.
- Les échéances émises sont relancées (J-30, J-7, J-1, J+1) et la plus ancienne échéance impayée d'un contrat suit
  la procédure de non-paiement du pack : mise en demeure, suspension, résiliation (3F, voir
  [ADR-0048](0048-relances-non-paiement.md)). La résiliation pour non-paiement règle les échéances comme une
  résiliation de l'agent, sans ristourne : les échéances suivantes sont annulées et l'échéance impayée reste due. Le
  lettrage d'une échéance en procédure la clôt, et remet en vigueur le lendemain un contrat suspendu par elle.
- Hors périmètre de cet incrément : paiement depuis l'espace client, lettrage partiel et compensation,
  reversements, écritures Odoo. Les commissions sont venues avec la 3G ([ADR-0050](0050-commissions.md)) : une ligne
  par quittance, acquise au paiement de l'échéance ou à son émission, annulée ou reprise avec elle.
