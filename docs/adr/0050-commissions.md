# ADR-0050 — Commissions des intermédiaires : barème du produit, plafonds du pack, acquisition et bordereau

- **Statut** : acceptée
- **Date** : 2027-01-01
- **Décideurs** : Direction Technique, architecte, Direction Commerciale, finance, Direction Juridique
- **Plan directeur** : §5.8 (commissions calculées à l'émission, acquises selon la règle de la convention, reprises
  en cas d'annulation, bordereaux mensuels), §3.3 (convention de distribution), §3.6 n°4 (double validation d'un
  barème), §4 (composant « Commissions », rubrique « Distribution » de la fiche garantie), §4.5 n°9 (plafonds de la
  juridiction), R8 ; ADR-0005 (pack), ADR-0028 (organisation et délégations), ADR-0045 (quittancement), ADR-0046
  (avenants), ADR-0047 (renouvellements), ADR-0049 (au nom de)

## Contexte

Jusqu'à la 3F, un contrat vendu par un agent général ou un courtier ne disait rien de ce que l'assureur lui devait.
Le barème, le moment où la commission est acquise et les reprises se suivaient hors de la plateforme, sur tableur.
Aucun bordereau ne pouvait être remis à l'intermédiaire. Les plafonds de commission éventuels de la juridiction (R8)
n'étaient contrôlés nulle part.

## Décision

- **Barème dans le produit.** Chaque garantie de la définition porte `commissions`, une liste de taux par canal :
  `AGENCY`, `POINT_OF_SALE`, `GENERAL_AGENT`, `BROKER`. Un taux est un pourcentage de la prime nette, texte décimal à
  deux décimales au plus, de 0 à 100. Un canal figure au plus une fois par garantie. Le barème se saisit dans
  l'éditeur de garantie de l'atelier et passe par le circuit de validation de la version (ADR-0010), comme le reste
  du produit. Le canal d'une vente est la nature de l'organisation du vendeur. Le siège (`HEAD_OFFICE`) et une
  direction (`DIRECTION`) vendent en direct : pas de commission.
- **Plafonds du pack.** Le pack juridictionnel (ADR-0005) gagne un bloc facultatif
  `commissionCaps: [{ categories, maxPercent }]`, par catégorie fiscale. Une catégorie figure au plus dans un plafond
  et doit être déclarée dans `taxCategories`. Le pack de dev GN 2026.1 porte des plafonds fictifs : AUTO_RC 10 %,
  AUTO_DOMMAGES 20 %, MRH 25 % ⚠️. Sans plafond, une catégorie n'est pas plafonnée.
  - Le contrôle n°9 (`COMMISSIONS`) borne chaque taux à 0–100 et au plafond de la catégorie de sa garantie, dans le
    pack en vigueur à la date de référence de la version.
  - Au calcul, un taux au-dessus du plafond du pack du prix est ramené au plafond (R8 : un pack qui baisse après la
    publication bloque le dépassement sans republier le produit).
- **Règle d'acquisition dans la convention.** La délégation `ORGANIZATION` d'un intermédiaire (ADR-0028) peut porter
  `commission.acquisition` : `ISSUANCE` (à l'émission) ou `COLLECTION` (à l'encaissement). Elle est proposée et
  approuvée avec la délégation, sous double validation et avec le recours « au nom de » (ADR-0049). La règle qui
  s'applique est celle de la délégation en vigueur à la date de l'acte. Sans délégation ou sans règle : `COLLECTION`.
- **Rattachement à l'émission.** L'émission rattache le contrat à l'organisation de l'auteur du devis
  (`billing.commission_assignment`). Le devis d'un courtier transmis à un agent reste au courtier. Ce rattachement ne
  change plus : avenants et renouvellements restent à l'intermédiaire d'origine.
- **Une ligne par quittance** (`billing.commission_line`), calculée par `CommissionRules` (Java pur) :
  - taux effectif = Σ (prime de la garantie × taux plafonné pour le canal) / Σ primes, à 4 décimales HALF_UP ; une
    garantie absente du barème compte pour 0 % ;
  - montant = prime nette de la quittance × taux effectif / 100, à la précision de la devise (GNF : 0 décimale),
    HALF_UP ;
  - pas de ligne pour un taux nul.
  - Les lignes naissent à l'émission (échéancier du contrat), à l'avenant (quittance de prime complémentaire ou de
    ristourne), au renouvellement (échéances du nouveau terme) et à chaque quittance de remboursement.
- **Cycle d'une ligne.**
  - Sous `COLLECTION`, la ligne naît `PENDING` et devient `ACQUIRED` au paiement de sa quittance. Une quittance déjà
    payée à la création de la ligne donne une ligne `ACQUIRED`. Une échéance annulée non payée passe la ligne en
    `CANCELLED`.
  - Sous `ISSUANCE`, la ligne naît `ACQUIRED`. Si son échéance est ensuite annulée non payée, une reprise négative,
    `ACQUIRED`, la compense (`reverses` désigne la ligne reprise ; une seule reprise par ligne).
  - Une quittance de remboursement (résiliation, annulation, ristourne d'avenant) donne une reprise négative,
    `ACQUIRED` à son émission, quelle que soit la règle.
  - `acquiredOn`, la date UTC d'acquisition, place la ligne dans le bordereau d'un mois.
  - Chaque création de lignes publie `CommissionComputed` (une par ligne) et écrit `commission.computed` au journal
    du contrat ; l'acquisition et l'annulation écrivent `commission.acquired` et `commission.cancelled`.
- **API.**
  - `getPolicyCommissions` (`GET /policies/{id}/commissions`, `policy.yaml`, risque `read`) : les lignes du contrat.
    L'administrateur les voit toutes ; un agent ou un courtier, celles de son organisation (liste vide sinon).
  - `getCommissionStatement` (`GET /commission-statements?period=AAAA-MM&organization=CODE`, `billing.yaml`, risque
    `read`) : le bordereau du mois, c'est-à-dire les lignes acquises dans le mois, reprises comprises, par date puis
    numéro de quittance, et leur total par devise. Le mois courant UTC par défaut ; 400 sous `/period` pour un mois
    mal formé.
    - Un agent ou un courtier lit le bordereau de son organisation : 403 pour une autre organisation ou sans
      organisation intermédiaire.
    - L'administrateur choisit l'organisation : 400 sous `/organization` sans elle, 404 pour une organisation
      intermédiaire inconnue.
  - Le pack (`platform.yaml`) expose `commissionCaps`. La définition (`product-studio.yaml`) porte le barème, et la
    délégation (`organization.yaml`) la règle.
- **Écrans.**
  - Atelier : barème par canal dans l'éditeur de garantie, constat n°9 dans les contrôles.
  - Administration : règle d'acquisition dans le formulaire de délégation d'une organisation.
  - Souscription :
    - section « Commissions » de la page Contrat (quittance, intermédiaire et canal, assiette, taux, commission,
      règle, état) ;
    - page « Commissions » (`/souscription/commissions`) : bordereau du mois, reprises en négatif, total, mois
      précédent ou suivant, choix de l'organisation pour l'administrateur, impression.
- **Parcours.** Dans `e2e:subscription`, le contrat émis par l'agent de l'Agence générale de Kaloum (règle
  `ISSUANCE` dans les données de dev) montre sa commission « Acquise le … », et la page « Commissions » de l'agent
  montre le bordereau du mois avec le numéro du contrat et un total non nul.

## Conséquences

- Le barème vit avec le produit : il est versionné, contrôlé et validé comme le tarif, et le prix figé d'un contrat
  garde le pack de sa souscription pour le plafond.
- L'intermédiaire sait à tout moment ce qui lui est acquis et ce qui attend un encaissement. Le bordereau du mois se
  remet imprimé. Une annulation ou un remboursement se reprend sans écriture manuelle.
- Une ligne est une photographie : changer le barème ou la règle ne modifie pas les lignes déjà créées, seulement
  celles des actes suivants.
- ⚠️ À valider avec la Direction Commerciale, la finance et la Direction Juridique :
  - les plafonds réels de chaque juridiction ;
  - la règle par défaut `COLLECTION` sans convention ;
  - l'assiette (prime nette, hors coût de police et taxes) ;
  - le rattachement définitif à l'auteur du devis.
- Hors périmètre de cet incrément :
  - taux négociés par intermédiaire (barème du produit seul) et commissions dégressives ;
  - mandat d'encaissement de l'intermédiaire et délais de reversement de la convention ;
  - reversements, compte courant de l'intermédiaire et lettrage des commissions payées ;
  - export comptable vers Odoo et retenues fiscales.

## Options écartées

| Option | Raison |
|---|---|
| Barème dans la convention de chaque intermédiaire | Le plan directeur place le barème par canal et par garantie dans la fiche garantie (§4) ; un barème par convention multiplierait les validations et ne serait pas contrôlé au plafond au moment de la publication. Les taux négociés viendront en surcouche. |
| Une ligne par contrat, recalculée | Une ligne par quittance suit exactement l'encaissement et l'annulation de chaque échéance, et ne change plus une fois créée. |
| Corriger une ligne acquise en place | Une reprise négative garde la trace de ce qui a été acquis puis repris, et le bordereau d'un mois clos ne change pas. |
| Rattacher à l'agent qui émet | Le devis d'un courtier transmis à un agent (ADR-0035) resterait sans commission pour le courtier qui a apporté l'affaire. |
| Bordereau par date d'émission | L'intermédiaire est payé de ce qui lui est acquis : la date d'acquisition range la ligne dans le mois où elle est due. |

## Références

- Migrations :
  - `backend/core-platform/src/main/resources/db/migration/org/V2027_01_01_1000__regle_commission.sql` ;
  - `db/migration/billing/V2027_01_01_1020__commissions.sql` ;
  - `db/dev-seed/V2027_01_01_1010__commissions_dev.sql` (barème et règles de démonstration) ;
  - `jurisdiction-packs-dev/GN/2026.1.json` (plafonds fictifs).
- `backend/core-platform/src/main/java/com/skyrocket/core/` :
  - `billing/` : `CommissionRules`, `Commissions`, `CommissionStatements`, `CommissionController` ;
  - `org/Intermediaries` ;
  - `product/studio/checks/CommissionChecks` ;
  - `policy/` : `PolicyService`, `PolicyLifecycle`, `PolicyRenewals`.
- Écrans : `frontend/apps/mfe-subscription/src/policies/CommissionsSection.tsx`, `CommissionsPage.tsx`.
- Plan : `docs/superpowers/plans/2027-01-01-phase-3g-commissions.md`.
