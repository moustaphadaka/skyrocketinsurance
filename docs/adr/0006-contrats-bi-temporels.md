# ADR-0006 — Contrats bi-temporels et transactions immuables

- **Statut** : acceptée
- **Date** : 2026-12-29
- **Décideurs** : Direction Technique, architecte, souscription, direction juridique
- **Plan directeur** : décision n°7 (§2), §5.6 (gestion du contrat), §5.10 (sinistres : couverture à la date du
  sinistre), §10 (contrats bi-temporels) ; ADR-0038 (émission du contrat), ADR-0039 (attestation), ADR-0028
  (délégations), ADR-0009 (HAL-FORMS), ADR-0010 (ETag)

## Contexte

Un contrat émis vit : il est suspendu quand le véhicule est immobilisé, remis en vigueur, résilié à la vente du
véhicule ou pour non-paiement. Chaque acte change l'état du contrat à partir d'une date d'effet, qui n'est pas la date
à laquelle on l'enregistre. Le gestionnaire de sinistres doit pourtant répondre, de façon exacte et prouvable, à
« le contrat couvrait-il le jour du sinistre, tel qu'on le savait le jour de la déclaration ? » : une résiliation
saisie après coup ne doit pas réécrire ce que l'on savait avant.

Jusqu'à 3A, le contrat portait une seule colonne d'état, écrasée à chaque changement : elle disait l'état du jour,
rien de son histoire.

## Décision

- **Le contrat est une suite de transactions immuables** (`policy.transaction`) : affaire nouvelle, suspension,
  remise en vigueur, résiliation ; annulation et duplicata (3B), avenants tarifés (3D), renouvellement et
  non-renouvellement (3E), voir les amendements. Chaque
  transaction est numérotée par contrat et porte sa date d'effet, son instant d'enregistrement, son auteur, son motif,
  sa note, sa ristourne et le dernier jour couvert qu'elle laisse. La table est en ajout seul (droits `select, insert`).
- **L'état du contrat vit dans des versions bi-temporelles** (`policy.version`) : un état (IN_FORCE, SUSPENDED,
  CANCELLED) sur une période de dates d'effet (`valid`, `daterange`), tel que connu sur une période d'enregistrement
  (`recorded`, `tstzrange`). Une transaction clôt les versions courantes qu'elle change (borne haute de `recorded`)
  et enregistre les nouvelles ; rien ne s'efface. Une contrainte d'exclusion GiST interdit deux versions qui se
  chevauchent à la fois en effet et en enregistrement (`WITHOUT OVERLAPS`, citée au §10, ne porte que sur une
  période). EXPIRED et « pas encore commencé » se calculent, ils ne sont pas stockés ; la colonne `policy.status`
  disparaît et l'état du jour se lit dans les versions courantes.
- **Une frise pure calcule les transitions** (`PolicyTimeline`) : depuis les segments courants, elle refuse une
  transition impossible (409 INVALID_STATE_TRANSITION) et produit les segments suivants. La date d'effet va
  d'aujourd'hui (ou du début de la garantie) au dernier jour couvert ; une date hors bornes est refusée en 400.
- **Chaque acte est complet et atomique** : transaction, versions, avenant PDF (conditions de l'acte), journal
  d'audit, événement de domaine (`PolicySuspended`, `PolicyReinstated`, `PolicyCancelled`) et attestation dans la
  même transaction de base. La suspension et la résiliation annulent les attestations à minuit UTC de la date d'effet
  (une annulation programmée compte comme annulée, une annulation plus tardive est avancée) ; la remise en vigueur
  délivre une attestation nouvelle, de la date d'effet au dernier jour couvert, à la plaque de la précédente.
- **Remise en vigueur avec report** : sur demande, le terme est reporté du nombre de jours suspendus.
- **Ristourne** : prime nette × jours non courus ÷ jours du terme (du début au dernier jour couvert courant, jours
  suspendus compris) ; nulle pour le non-paiement. La résiliation se simule d'abord (ristourne, instant d'annulation
  de l'attestation, état après), sans rien enregistrer ; le remboursement effectif relève du quittancement (3C).
- **Droits** : agent souscripteur et administrateur du locataire. Les motifs de l'assureur (non-paiement, après
  sinistre, aggravation refusée, prime impayée) demandent en outre le pouvoir de résilier de la délégation
  (403 DELEGATION_EXCEEDED sinon). Le courtier lit le contrat, son historique et sa couverture, sans le gérer.
- **API** (`contracts/openapi/policy.yaml`) : `listPolicyTransactions`, `getPolicyCoverage` (état à la date `on`,
  tel que connu à l'instant `asOf`), `simulatePolicyCancellation`, `cancelPolicy`, `suspendPolicy`,
  `reinstatePolicy` ; les actions exigent `If-Match` (428 sans, 412 périmé) et une clé d'idempotence. Le contrat
  annonce ses actions possibles dans `_templates` (HAL-FORMS) ; l'écran ne montre que celles-là.
- **Concurrence** : la version du contrat est incrémentée sous condition avant de lire la frise ; la seconde action
  concurrente attend, puis reçoit 412. La contrainte d'exclusion reste le filet.
- **Reprise** : la migration crée, pour chaque contrat émis avant elle, la transaction d'affaire nouvelle (enregistrée
  à l'instant d'émission) et sa version en vigueur.

Vérifications : `PolicyTimelineTest` (frise), `PolicyLedgerTest` (exclusion, lecture « telle que connue »),
`PolicyLifecycleTest` et `PolicyLifecycleApiTest` (actes, droits, ETag, erreurs), les tests de l'écran Contrat, et le
workflow Arazzo `gestion-contrat.arazzo.yaml` joué de bout en bout par `pnpm e2e:arazzo` (suspension, remise en
vigueur avec report, simulation puis résiliation, attestation REVOKED sur la page publique, couverture du jour
IN_FORCE telle que connue avant la résiliation).

## Amendement 3B — annulation et duplicata (2026-12-29)

- **Annulation** (transaction `ANNULMENT`, état `VOID`) : le contrat est effacé depuis son début. La frise le remplace
  par une seule version VOID, de la date de début sans fin ; un contrat annulé est VOID à toute date (la couverture le
  dit avant toute autre période) et n'admet plus aucun acte (aucun gabarit, 409 INVALID_STATE_TRANSITION). Deux
  motifs : **ISSUANCE_ERROR** (erreur d'émission), seulement avant la prise d'effet, rembourse la prime TTC ;
  **NULLITY** (fausse déclaration intentionnelle de l'assuré), motif de l'assureur qui demande le pouvoir de résilier,
  ne rembourse rien. Une annulation peut suivre une résiliation (contrat résilié puis reconnu nul).
- L'annulation se simule d'abord (`simulatePolicyAnnulment` : remboursement, instant d'annulation de l'attestation,
  état après), puis `annulPolicy` sous `If-Match`. L'acte est complet comme les autres : transaction à la date de
  début, version VOID, avenant d'annulation (« Remboursement de la prime »), audit `policy.annulled`, événement
  `PolicyAnnulled`. Les attestations sont annulées **tout de suite**, pas à minuit UTC : le contrat n'a jamais couvert.
  Le remboursement effectif relève du quittancement (3C), comme la ristourne.
- **Duplicata** (transaction `DUPLICATE`) : `issuePolicyDuplicate` délivre un duplicata des conditions particulières
  ou de l'attestation, perdues (LOST), volées (STOLEN) ou détériorées (DAMAGED) : même contenu marqué « Duplicata »
  avec la date et le motif ; l'attestation garde son numéro et son QR code, et la vérification publique ne change pas.
  Le duplicata ne change pas l'état : pas de version nouvelle, pas d'`If-Match`, pas de frais ; il est numéroté dans
  l'historique (auteur, motif, document dupliqué `duplicateOf`) et répond 201 avec l'adresse de son PDF. Refusé (409)
  pour un contrat annulé et pour une attestation annulée ou expirée ; risque agent `low`.
- Vérifications : `PolicyTimelineTest`, `PolicyLedgerTest` (VOID, `duplicate_of`), `PolicyAnnulmentTest`,
  `PolicyLifecycleApiTest`, `PortalApiTest`, les tests de l'écran Contrat et de l'espace client, et les workflows
  `annulerContrat` et `delivrerDuplicata` joués par `pnpm e2e:arazzo` (duplicata des conditions particulières d'un
  contrat résilié ; contrat à J+5 annulé pour erreur d'émission : prime TTC remboursée, attestation REVOKED, couverture
  VOID à sa date d'effet).
- ⚠️ À valider avec la direction juridique et la finance : l'erreur d'émission limitée à l'avant-prise d'effet, le
  remboursement TTC (taxes comprises) et l'absence de remboursement pour la nullité ; le signal de réouverture serait
  une règle du pack ou une instruction de la direction juridique qui en dispose autrement.

## Amendement 3D — avenants tarifés (2026-12-29)

- **Avenant** (transaction `ENDORSEMENT`, voir [ADR-0046](0046-avenants-tarifes.md)) : le risque du contrat change à
  une date d'effet (formule, garanties optionnelles, réponses contractuelles), sans changer l'état de la frise ; le
  contrat doit être `IN_FORCE` à cette date. L'en-tête du contrat porte désormais le risque courant (formule, garanties,
  réponses, variables, prix), et `policy.endorsement` garde l'avant et l'après de chaque avenant.
- **Ordre des dates** : aucune transaction datée (avenant, suspension, résiliation) ne prend effet avant le dernier
  avenant (409 `INVALID_STATE_TRANSITION`) ⚠️, car le risque courant vaut à partir de cette date. Une résiliation qui
  suit un avenant calcule sa ristourne sur le nouveau prix.
- L'avenant est simulé (`simulatePolicyEndorsement`) puis enregistré sous `If-Match` (`endorsePolicy`) ; il produit un
  avenant PDF, une entrée d'audit `policy.endorsed`, l'événement `PolicyEndorsed` et, si l'immatriculation change,
  une nouvelle attestation (l'ancienne est annulée à minuit UTC de la date d'effet).
- Vérifications : `EndorsementChangesTest`, `EndorsementPremiumTest`, `PolicyEndorsementPersistenceTest`,
  `PolicyEndorsementTest`, `PolicyEndorsementApiTest`, les tests de l'écran Contrat, et le workflow `modifierContrat` joué par
  `pnpm e2e:arazzo`.

## Amendement 3E — renouvellements (2026-12-30)

- **Renouvellement** (transaction `RENEWAL`, voir [ADR-0047](0047-renouvellements.md)) : datée du début du terme
  suivant, elle ajoute à la frise la période en vigueur suivante (`PolicyTimeline.renew`) et porte le nouveau dernier
  jour couvert. Elle est enregistrée quand la première échéance du terme proposé est payée, ou par la tâche planifiée
  à l'échéance (tacite reconduction). L'en-tête du contrat porte alors le terme courant (`term`, `termStartsOn`), la
  période, la version, le risque et le prix du nouveau terme.
- **Non-renouvellement** (transaction `NON_RENEWAL`) : datée du lendemain du dernier jour couvert, elle ne change pas
  la frise ; le contrat se lit `EXPIRED` après son terme.
- **Ordre des dates** : la règle de l'amendement 3D s'étend au renouvellement : aucune transaction datée ne prend effet
  avant le dernier avenant ou renouvellement. La résiliation, l'avenant et la date d'effet possible partent du début du
  terme courant (`termStartsOn`) ; l'annulation part toujours du début d'origine.
- Vérifications : `RenewalTermsTest`, `RenewalChangesTest`, `PolicyTimelineTest`, `PolicyRenewalPersistenceTest`,
  `PolicyRenewalTest`, `PolicyRenewalAcceptanceTest`,
  `RenewalSweepTest`, `PolicyRenewalApiTest`, les tests de l'écran Contrat, et les workflows `renouvelerContrat` et
  `nePasRenouveler` joués par `pnpm e2e:arazzo`.

## Conséquences

- La question du sinistre a une réponse exacte : `getPolicyCoverage?on=<jour du sinistre>&asOf=<déclaration>`.
- Chaque acte laisse une trace lisible (historique et avenants) et prouvable (journal d'audit chaîné, qui porte l'empreinte SHA-256 de chaque avenant).
- Lire l'état d'un contrat coûte une sous-requête sur les versions courantes (index partiel `version_current`) ; les
  listes de contrats la paient par ligne.
- L'annulation et le duplicata (3B), l'avenant tarifé (3D) puis le renouvellement (3E) se sont ajoutés comme de
  nouveaux types de transaction sur la même frise, sans changer le modèle des versions.
- Le dénominateur de la ristourne, la résiliation rétroactive et la procédure de non-paiement (mise en demeure,
  suspension automatique, préavis du pack) sont à valider avec la direction juridique et la finance ⚠️ ; le signal de
  réouverture serait une règle du pack qui impose un autre calcul ou une date d'effet passée.

## Options écartées

| Option | Raison |
|---|---|
| Une colonne d'état écrasée et un journal d'événements à côté | L'état « tel que connu à telle date » se reconstruirait en rejouant le journal, sans contrainte en base contre les chevauchements. |
| `WITHOUT OVERLAPS` de PostgreSQL 18 | Ne porte que sur une période : les versions closes doivent coexister avec les courantes sur la même période d'effet. |
| Event sourcing complet du contrat | Coût de reconstruction et d'outillage hors de proportion avec quatre types de transaction au P0. |
| Montrer à l'écran l'heure locale d'annulation de l'attestation | L'attestation s'annule à minuit UTC ; l'afficher en heure locale ferait croire à un autre instant. |

## Références

- `backend/core-platform/src/main/resources/db/migration/policy/V2026_12_29_1500__transactions_versions.sql`,
  `V2026_12_29_1700__annulation_duplicata.sql`
- `backend/core-platform/src/main/java/com/skyrocket/core/policy/` (`PolicyTimeline`, `PolicyLedger`,
  `PolicyLifecycle`, `PolicyController`)
- `contracts/openapi/policy.yaml`, `contracts/arazzo/gestion-contrat.arazzo.yaml`
- `frontend/apps/mfe-subscription/src/policies/PolicyManagement.tsx`, `AnnulmentForms.tsx`
- `frontend/scripts/e2e-arazzo.mjs`
