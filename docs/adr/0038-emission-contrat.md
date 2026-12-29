# ADR-0038 — Émission du contrat, conditions particulières et quittance

- **Statut** : acceptée
- **Date** : 2026-12-24
- **Décideurs** : Direction Technique, souscription, finance, conformité, architecte
- **Plan directeur** : §5.4 (émission), §8.2 (modules `policy`, `billing`, `document`), ADR-0034 (acceptation et
  dossier de preuve), ADR-0036 et ADR-0037 (paiement)

## Contexte

Un devis accepté, contrôlé et payé (ADR-0034 à ADR-0037) n'est encore qu'un devis : le client n'a ni numéro de
contrat, ni conditions particulières, ni quittance. Le plan directeur (§5.4) fait de l'émission l'acte qui convertit
le devis payé en contrat, établit ses documents et fixe sa période de garantie. Le §8.2 attribue le contrat au module
`policy`, les quittances à `billing` et les documents générés à un module `document`.

La règle de prise d'effet guinéenne n'est pas encore confirmée. Le code CIMA (Sénégal, Côte d'Ivoire) interdit toute
garantie avant le paiement de la prime. L'attestation à QR code et sa vérification publique sont l'objet de
l'incrément suivant (2J).

## Décision

- **Émission depuis le devis.** `POST /api/v1/quotes/{id}/bind`, sous `If-Match` du devis et `Idempotency-Key`,
  convertit un devis `READY_TO_BIND` en contrat (`201`, `Location` du contrat). Elle exige un paiement confirmé de la
  première échéance (`409 PAYMENT_REQUIRED` sinon) et est réservée à l'agent et à l'administrateur ; le courtier lit
  le contrat mais ne l'émet pas. Le devis passe `BOUND` et garde la référence du contrat (numéro, date, auteur) ; il
  ne change plus.
- **Frontière des modules.** L'opération appartient au module `policy`, mais le verrou, la version et l'état du
  devis restent dans `quote` : `QuoteService.bind` verrouille la ligne (`for update`) et appelle une fonction fournie
  par `policy` qui émet le contrat dans la même transaction. Aucun module ne dépend de `policy` ; deux émissions
  simultanées se sérialisent sur le verrou.
- **Contrat.** Numéro `POL-année-numéro` (compteur par locataire et par année). Le contrat recopie le devis figé :
  client, produit et version, formule, options, saisie, prime. Prise d'effet au plus tard de la date d'effet à
  00:00 UTC et de la confirmation du paiement ; dernier jour couvert la veille de l'anniversaire de la durée. L'état
  `IN_FORCE` devient `EXPIRED` à la lecture, passé le dernier jour couvert.
- **Quittance.** `billing` émet une quittance `QUI-année-numéro`, payée, pour la première échéance seulement : le
  montant, les taxes et l'arrondi viennent du prix figé (ligne 1 de l'échéancier, ou la quittance entière sans
  fractionnement), et l'émission est refusée si le paiement confirmé n'a pas exactement ce montant et cette devise.
- **Documents.** Le module `document` rend des PDF (PDFBox, police standard) et les stocke en base, immuables, avec
  leur taille et leur empreinte SHA-256 vérifiées par contrainte. L'émission produit les conditions particulières et
  la quittance, dans la langue préférée du client, à la marque du distributeur, et ajoute au dossier de preuve du
  devis l'étape `POLICY_ISSUED` avec l'empreinte de chaque document.
- **Traçabilité.** Journal chaîné : `policy.issued` (devis, paiement, quittance, période, prime).
- **API et écrans.** Contrat `policy.yaml` : `bindQuote` (risque `high`), `listPolicies` (curseur, par client ou par
  devis), `getPolicy` (quittances et documents, `ETag`) et `getPolicyDocument` (PDF en pièce jointe). La souscription
  affiche le panneau « Émission » sur un devis prêt à émettre et payé, avec confirmation, puis la page du contrat
  (période, prime, quittances, documents à télécharger) ; la liste « Contrats » et la section « Contrats » de la fiche
  client ; le devis converti renvoie à son contrat.

## Conséquences

- Aucun contrat sans prime encaissée : la garantie ne peut pas commencer avant la confirmation du paiement.
- Les documents remis au client sont rattachés au dossier de preuve par leur empreinte : un PDF modifié se détecte.
- Le devis converti est figé ; toute modification du contrat passe par un avenant (fait en phase 3, voir
  [ADR-0046](0046-avenants-tarifes.md)).
- Reportés :
  - attestation à QR code et vérification publique (2J) ;
  - quittancement des échéances suivantes (fait en phase 3, voir [ADR-0045](0045-quittancement.md)) et relances ;
  - avenants, résiliation, renouvellement (phase 3) ;
  - envoi des documents au client par SMS, WhatsApp ou courriel ;
  - PDF/A et police embarquée (caractères hors WinAnsi) ;
  - stockage objet des documents si leur volume l'exige ;
  - règle de prise d'effet guinéenne confirmée par le pack juridictionnel.

## Options écartées

| Option | Raison |
|---|---|
| Émission portée par le module `quote` | Le devis dépendrait du contrat, des quittances et des documents ; `policy` lit le devis, pas l'inverse. |
| Émission dès l'acceptation, paiement ensuite | Garantie sans prime encaissée, contraire au code CIMA et à la lecture prudente retenue pour la Guinée. |
| Documents générés à la lecture | Le document remis au client doit rester celui qui a été émis ; son empreinte est dans le dossier de preuve. |
| Quittances de toutes les échéances à l'émission | Les échéances suivantes ne sont ni dues ni payées ; leur quittancement relève de la gestion du contrat. |
| Fichiers PDF sur disque | Sans stockage objet en place, la base garde les octets sous isolation par locataire et contrôle d'empreinte. |
