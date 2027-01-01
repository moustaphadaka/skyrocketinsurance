# État d'avancement de l'implémentation

- **Date** : 1er janvier 2027
- **Référence** : [plan directeur](PLAN-DIRECTEUR.md), version 0.37, feuille de route du §15.2
- **Dernier incrément** : 3G, commissions des intermédiaires (ADR-0050), sur la branche
  `claude/suite-plan-directeur` ; les incréments jusqu'à la validation « au nom de » sont fusionnés dans `main`
  (pull requests #10 à #15)

## En bref

- **Phase 0, partie technique** : terminée à environ 85 %.
  - Il manque le déploiement en recette : aucun environnement n'existe encore.
  - Il manque aussi quelques briques reportées (voir plus bas).
- **Phase 1, usine à produits** : environ 90 %.
  - Le cœur de l'usine à produits fonctionne de bout en bout : définition, tarification CEL, tables de décision
    avec Excel, jeux de tests, simulation, prime TTC, non-régression, circuit de visas, audit chaîné.
  - Le modèle tarifaire couvre toutes les étapes du §4.3 hors frais Carte Brune : remises bornées, court terme,
    fractionnement, avec un échéancier dont la somme est exactement la prime TTC.
  - Les référentiels communs (découpage administratif, usages, genres et marques de véhicules, pièces, fêtes)
    sont servis par API et tenus par classeur Excel dans un nouveau microfrontend d'administration.
  - L'organisation du locataire est en place : entités légales, arbre d'organisations, marque, utilisateurs
    gérés dans Keycloak, délégations datées à double validation, convention de délégation et vérification
    « puis-je ? » au plus restrictif.
  - La corbeille de tâches relie les circuits humains : la revue juridique, le visa du porteur, la publication,
    les corrections et l'approbation d'une délégation y apparaissent pour la bonne file, avec leur échéance,
    sans jamais être proposées à l'auteur de ce qu'il faut viser.
  - L'outillage des devis de référence est livré (1I) : les jeux de tests s'échangent avec l'actuaire par
    classeur Excel, et des tests de propriétés vérifient que la prime évolue dans le bon sens.
  - Il reste la configuration des trois produits réels, qui attend les notes techniques et les devis de
    référence de l'actuariat : c'est un travail de saisie dans l'atelier, plus un incrément de code.
- **Phase 2, souscription** : livrables techniques terminés, environ 100 % ; ses critères de sortie restent à
  démontrer en recette.
  - « Clients et KYC » est livré (2A) : recherche tolérante aux fautes et à la phonétique, alerte de doublon
    avant création, consentements tracés, niveau de KYC calculé, dans un nouveau microfrontend de souscription.
  - « Devis et révisions » est livré (2B) : devis établi depuis la fiche du client sur un produit publié,
    tarifé avec le pack en vigueur, comparaison des formules, prix figé et re-vérifié à l'émission, validité
    de 30 jours, révisions R2, R3… qui remplacent la précédente, liste et historique des devis.
  - « Règles de souscription » est livré (2C) : exclusions, renvois et avertissements décrits dans le modèle
    tarifaire du produit, renvoi arbitré depuis la corbeille par un souscripteur dont la délégation atteint le
    niveau demandé, remise refusée au-delà de la délégation de l'intermédiaire.
  - « Questionnaire dynamique » est livré (2D) : le produit décrit ses questions par étape (besoin, risque,
    conditions de vente), certaines posées selon une réponse précédente ; le devis se déclare par ces réponses,
    et l'émission archive la déclaration avec le libellé exact de chaque question et sa portée contractuelle.
  - « Acceptation par code et dossier de preuve » est livré (2E) : le client reçoit un code à usage unique par
    SMS ou WhatsApp et le dicte à l'agent ; le devis passe « Accepté ». Un dossier de preuve chaîné et cacheté
    garde les documents présentés (empreintes), l'envoi du code et le consentement, avec l'heure, le poste et
    l'adresse IP ; toute retouche se voit à la lecture.
  - « Transmission courtier → agent » est livré (2F) : le courtier transmet le devis accepté à la corbeille des
    agents souscripteurs avec un message ; l'agent demande des compléments, prend le dossier en charge (« Prêt à
    émettre ») ou le refuse avec un motif ; chaque échange est tracé et le courtier suit son dossier.
  - « Paiements » est livré (2G, 2H) : sur le devis prêt à émettre, l'agent demande le paiement Orange Money au
    téléphone du client, vers le compte marchand du locataire ; les notifications signées de l'opérateur et une
    interrogation de secours confirment le paiement une seule fois ; une confirmation tardive, en double ou d'un
    autre montant ouvre une tâche de régularisation. L'agent seul passe le devis accepté au « prêt à émettre »
    par un contrôle final. Le simulateur tient lieu d'Orange Money jusqu'au contrat marchand. En agence, l'agent
    encaisse aussi des espèces dans sa caisse (reçu immédiat, plafond par session), clôture avec un écart
    justifié qu'un autre administrateur approuve ; un virement ou un chèque se déclare et n'est acquis qu'une fois
    confirmé (ou rejeté avec un motif) par un administrateur qui ne l'a pas déclaré.
  - « Émission » est livrée (2I, 2J) : sur le devis prêt à émettre et payé, l'agent émet le contrat après
    confirmation ; le contrat `POL-…` prend effet au plus tôt à la confirmation du paiement, la quittance payée
    `QUI-…` reprend la première échéance, et les conditions particulières, la quittance et l'attestation
    d'assurance sont rendues en PDF dans la langue du client, stockées avec leur empreinte et versées au dossier de
    preuve. Le courtier lit le contrat et télécharge ses documents. L'attestation `ATT-…` porte la plaque déclarée
    et un QR code signé : sa page de vérification s'ouvre sans compte et ne montre que l'état, la plaque, la période
    et l'assureur ; l'administrateur l'annule avec un motif, et la page affiche aussitôt « annulée ».
  - « Pièces du dossier » est livrée en première version (2K) : l'agent dépose la pièce d'identité, le permis et la
    carte grise exigés par la politique du produit ; un modèle multimodal lit chaque pièce (Claude par le SDK
    officiel, ou des spécimens en développement) et des règles versionnées décident : « Validée », « Refusée » avec
    une consigne claire, ou « À vérifier » par un agent, qui décide avec un motif. L'émission attend que toutes les
    pièces obligatoires soient validées. La console de revue (2L) donne au souscripteur la file des pièces à
    vérifier, triée par échéance avec les retards signalés ; il voit l'image avec les zones des valeurs lues,
    corrige une lecture fautive et vérifie les contrôles rejoués avant de décider avec un motif. Une part des
    validations automatiques, fixée par la politique, est tirée pour un audit motivé, et chaque correction est
    gardée pour le futur jeu d'évaluation.
  - « SMS et WhatsApp » est livré (2M) : le code d'acceptation et les notifications de service (devis émis, pièce
    refusée, paiement confirmé, contrat émis avec le lien de vérification de l'attestation) partent par WhatsApp ou
    par SMS selon le canal préféré du client, dans sa langue, depuis une file d'envoi persistante avec reprises.
    Un WhatsApp non remis bascule en SMS. Les adaptateurs de l'API SMS d'Orange et de WhatsApp Business Cloud
    reçoivent leurs accusés signés. La fiche du client liste les messages envoyés et leur état.
  - « Espace client » est livré (2N) : à l'adresse de son assureur, le client se connecte avec son seul téléphone
    et un code reçu par SMS ou WhatsApp, sans mot de passe, et peut faire confiance à son appareil pour ne plus
    saisir de code. Il retrouve ses contrats, l'état de son attestation avec son lien de vérification, ses
    conditions particulières et quittances en PDF, et ses paiements. Le jeton du client est isolé de celui des
    collaborateurs : aucun des deux n'ouvre les routes de l'autre.
  - « Parcours mobile hors ligne » est livré (2O) : une fois le back-office ouvert en ligne, l'agent le rouvre sans
    réseau, saisit un devis pour un client récent et photographie ses pièces ; brouillons et pièces restent sur
    l'appareil dans un coffre chiffré par utilisateur, illisible hors de l'application. Au retour du réseau, le devis
    et ses pièces partent seuls, sans doublon ; un refus du serveur rend le brouillon « À corriger ». La page
    « Brouillons » montre ce qui reste à partir et ce qui est parti.
  - « Serveur MCP » est livré (2P) : un assistant IA (Claude, ou tout client MCP) se connecte pour un utilisateur
    par OAuth et agit avec ses droits, jamais plus. Il trouve un produit, retrouve ou crée un client, établit,
    tarife et compare un devis, et dit quelles pièces manquent. Émettre, encaisser ou émettre le contrat lui
    restent refusés par le cœur, quelle que soit la porte d'entrée : il renvoie alors à un utilisateur.
  - « Workflows Arazzo » est livré (2Q) : le parcours de souscription et la transmission du courtier sont décrits
    une fois, servis par le cœur et contrôlés contre les contrats. Ils sont exécutés de bout en bout en
    intégration continue, du devis au contrat émis, et l'assistant IA en reçoit deux prompts MCP qui lui disent
    quel outil prendre à chaque étape et ce qui revient à un utilisateur.
- **Phase 3, contrats et sinistres** : commencée (3A à 3G), environ 25 %.
  - « Suspension, remise en vigueur et résiliation » est livré (3A) : le contrat devient une suite de transactions
    immuables et de versions bi-temporelles. L'agent suspend le contrat (véhicule immobilisé, prime impayée), le
    remet en vigueur en reportant le terme s'il le veut, ou le résilie après avoir simulé la ristourne ; chaque acte
    produit un avenant PDF, annule ou délivre l'attestation à minuit UTC de la date d'effet et s'inscrit dans
    l'historique du contrat. Les motifs de l'assureur demandent le pouvoir de résilier. On sait dire si le contrat
    couvrait tel jour, tel qu'on le savait à tel instant. Le workflow Arazzo `gestion-contrat` est joué de bout en
    bout.
  - « Annulation et duplicata » est livré (3B) : un contrat émis par erreur, avant sa prise d'effet, s'annule depuis
    son début avec le remboursement de toute la prime TTC ; la nullité pour fausse déclaration intentionnelle
    l'annule sans remboursement et demande le pouvoir de résilier. L'annulation se simule d'abord ; l'attestation est
    annulée tout de suite et le contrat se lit « Annulé » à toute date, sans plus aucun acte possible. Les conditions
    particulières ou l'attestation perdues, volées ou détériorées se délivrent en duplicata gratuit, inscrit à
    l'historique ; l'attestation garde son numéro et son QR code.
  - « Quittancement » est livré en partie (3C) : un contrat payé en deux ou quatre fois a toutes ses quittances
    d'échéance dès l'émission ; l'agent encaisse chacune par Orange Money, en espèces à sa caisse, par virement ou
    chèque validés par un administrateur, et la quittance acquittée se télécharge. Une échéance impayée après sa
    date se lit « En retard ». Une résiliation annule les échéances suivantes, une annulation toutes celles qui
    restent dues ; le remboursement dû à l'assuré devient une quittance que l'administrateur solde avec la
    référence de son virement, de son chèque ou de son transfert. Le client voit « Échéance 2/4 à payer avant le … »
    dans son espace. Les relances sont venues avec la 3F et les commissions avec la 3G ; restent les reversements.
  - « Avenants tarifés » est livré (3D) : le souscripteur modifie un contrat en vigueur (nouveau véhicule, puissance,
    zone, antivol, formule ou garanties) depuis la page Contrat. Il simule d'abord : la déclaration modifiée, la
    prime annuelle avant et après, et l'écart au prorata des jours restants, retarifé au barème de la version du
    contrat. Il confirme ensuite : une prime complémentaire devient une quittance à encaisser comme une échéance,
    une baisse devient une ristourne à rembourser. Un changement d'immatriculation délivre une nouvelle attestation à
    la nouvelle plaque. L'historique montre chaque avenant et ce qu'il a changé. Restent l'avenant rétroactif et
    l'avenant demandé par le courtier ou le client.
  - « Renouvellements » est livré (3E) : dans les jours qui précèdent l'échéance, l'agent trouve le contrat au
    portefeuille « À renouveler », prépare la proposition du terme suivant depuis la page Contrat (seules les
    conditions de vente se revoient, la remise par exemple), la simule et la propose. Les échéances du nouveau terme
    sont émises aussitôt ; le paiement de la première renouvelle le contrat : nouvelle période, conditions
    particulières de renouvellement et attestation de la nouvelle période. À l'échéance, une tâche planifiée
    renouvelle un contrat annuel même impayé (tacite reconduction) et laisse expirer un contrat temporaire impayé.
    L'agent enregistre aussi un non-renouvellement, à la demande de l'assuré ou par décision de l'assureur. Le
    client voit « Renouvellement — prime à payer avant le … » dans son espace. Restent les paramètres de
    renouvellement du produit dans l'atelier.
  - « Relances et procédure de non-paiement » est livré (3F) : le client reçoit par WhatsApp ou SMS un avis avant
    chaque échéance (J-30, J-7, J-1) et une relance le lendemain d'un retard ; ce jour-là, l'agent trouve la tâche
    « Prime à relancer » dans sa corbeille et l'échéance sur la page « Impayés », triée par retard. Si le pack du pays
    le prévoit (seul le pack de développement GN, en attendant la Direction Juridique), une tâche planifiée applique
    la procédure de non-paiement : mise en demeure avec son avis PDF, suspension de la garantie trente jours après,
    résiliation dix jours plus tard ; chaque quittance dit ses relances, l'étape de la procédure et la suite prévue,
    et le client lit dans son espace la date de suspension. Un paiement arrête tout, et remet en vigueur le
    lendemain un contrat suspendu par la procédure. Restent le lien et le paiement depuis l'espace client.
  - « Commissions des intermédiaires » est livré (3G) : la DT saisit dans l'atelier, pour chaque garantie, un taux
    de commission par canal (agence, point de vente, agent général, courtier), que le contrôle n°9 borne aux
    plafonds du pack du pays. L'administrateur choisit, dans la délégation de chaque intermédiaire, si sa commission
    est acquise à l'émission ou à l'encaissement, sous double validation. Chaque quittance d'un contrat vendu par un
    intermédiaire porte sa ligne de commission : la page Contrat montre l'assiette, le taux, le montant et l'état ;
    une échéance annulée ou un remboursement se reprend en négatif. La page « Commissions » donne à l'agent ou au
    courtier le bordereau du mois, avec son total, prêt à imprimer. Restent les taux négociés par intermédiaire, le
    mandat d'encaissement et les reversements.
- **Phases 4 à 6** : non commencées.
- **Ordre de grandeur global** :
  - environ **59 % du lot 1** du P0 ;
  - environ **45 % du P0 complet** (lots 1 et 2) ;
  - environ **27 %** du programme jusqu'à la phase 6.
  - Ce sont des pourcentages de durée de phase pondérée. La méthode et ses limites sont en fin de document.

Ce document ne suit que ce qui se code dans ce dépôt. Les livrables qui ne se codent pas ne sont pas suivis ici :
convention de délégation, avis juridiques, comptes Orange Money, recrutement, notes techniques actuarielles, ateliers
terrain, choix du datacenter. Ce sont pourtant des prérequis des phases suivantes.

## Livré, incrément par incrément

| Incrément | Pull request | Contenu | État |
|---|---|---|---|
| Plan directeur 0.1 à 0.3 | [#1](https://github.com/moustaphadaka/skyrocketinsurance/pull/1), [#2](https://github.com/moustaphadaka/skyrocketinsurance/pull/2) | Plan, décisions de la direction, logiciels de gestion | Fusionnée |
| Phase 0 — squelette | [#3](https://github.com/moustaphadaka/skyrocketinsurance/pull/3) | Monorepo Maven et pnpm/Nx ; contrats OpenAPI et règles Spectral ; PostgreSQL avec sécurité au niveau des lignes par locataire ; Keycloak ; catalogue de bout en bout (shell → microfrontend → API → base) ; découverte (`api-catalog`, `llms.txt`, OpenAPI) ; design system et i18n français-anglais ; intégration continue ; premières ADR | Fusionnée |
| 1A — circuit de validation | [#4](https://github.com/moustaphadaka/skyrocketinsurance/pull/4) | Définition d'une version de produit et ses contrôles ; circuit DT → DJ → assureur porteur → Administration ; actions HAL-FORMS ; `Idempotency-Key`, `ETag` et `If-Match` ; journal d'audit chaîné ; atelier du Product Studio | Fusionnée |
| 1B — modèle tarifaire | [#5](https://github.com/moustaphadaka/skyrocketinsurance/pull/5) | Variables, tables de décision, étapes de calcul et expressions CEL ; jeux de tests et couverture exigés pour soumettre ; simulation avec trace ; éditeur du modèle | Fusionnée |
| 1C — pack Guinée v0 et prime TTC | [#6](https://github.com/moustaphadaka/skyrocketinsurance/pull/6) | Packs juridictionnels datés ; quittance au comptant (coût de police, taxes, arrondi GNF) ; tarif minimum RC du pack ; contrôles n°4 et n°5 ; simulation datée | Fusionnée |
| 1D — Excel et non-régression | branche `claude/phase-1d-excel-non-regression` | Export et import Excel d'une table de décision ; comparaison de deux versions cas par cas ; onglet Comparaison ; ADR-0025 | Fusionnée |
| 1E — référentiels communs | branche `claude/suite-plan-directeur` | Listes de codes par juridiction (schéma `referential`), contenu initial « à valider » ; API publique de lecture ; export et import Excel réservés à l'administration de la plateforme ; microfrontend `mfe-admin` ; ADR-0026 | Fusionnée |
| 1F — remises, court terme et fractionnement | branche `claude/suite-plan-directeur` | Étapes `ADJUSTMENT` et `DURATION` (table de court terme ou prorata), durée en mois, options de fractionnement avec majoration, échéancier de la simulation ; écrans et éditeur de l'atelier ; ADR-0027 | Fusionnée |
| 1G — organisation et délégations | branche `claude/suite-plan-directeur` | Entités légales, arbre d'organisations et marque (schéma `org`) ; utilisateurs, rôles et mot de passe temporaire par l'API d'administration de Keycloak ; délégations datées par utilisateur, organisation ou convention, à double validation ; convention de délégation ; « puis-je ? » au plus restrictif ; écrans d'administration ; ADR-0028 | Fusionnée |
| 1H — corbeille de tâches | branche `claude/suite-plan-directeur` | Module `task` (schéma `task`) : tâches du circuit de visas et des délégations ouvertes et fermées dans la transaction de la décision, files par rôle, exclusions de l'auteur (403 `SEPARATION_OF_DUTIES`), prise concurrente (409), délais configurables et retard calculé à la lecture, tâches libres ; contrat `task` ; microfrontend `mfe-tasks` et compteur « Tâches (n) » du shell ; ADR-0016 | Fusionnée |
| 1I — devis de référence (outillage) | branche `claude/suite-plan-directeur` | Export et import Excel des jeux de tests (remplacement complet, erreurs par cellule) ; tests de propriétés monotones dans le contrôle `TESTS` ; onglet Tests et éditeur des propriétés ; ADR-0029. Les trois produits réels restent à configurer : outillage livré, produits réels bloqués par l'actuariat | Fusionnée |
| 2A — clients et KYC | branche `claude/suite-plan-directeur` | Module `party` (schéma `party`) : personnes et organisations, téléphones en E.164, pièces uniques par locataire ; recherche par trigrammes et clés phonétiques avec les raisons de chaque correspondance ; doublons possibles signalés et reconnus explicitement (409 `PARTY_DUPLICATE_SUSPECTED`) ; consentements en ajout seul ; KYC calculé à la lecture ; contrat `party` ; microfrontend `mfe-subscription` (recherche, fiche, création, modification) ; ADR-0030 | Fusionnée |
| 2B — devis et révisions | branche `claude/suite-plan-directeur` | Port de vente `ProductOffers` (offre d'une version publiée, prix avec le pack en vigueur à la date d'effet) ; module `quote` (schéma `quote`) : numéro `DEV-<année>-<n>` par locataire et par année, une ligne par révision, instantané du prix figé, re-tarification à l'émission (409 `QUOTE_PRICE_CHANGED`), validité configurable et expiration calculée à la lecture ; contrat `quote` ; éditeur de devis, comparaison des formules, panneau du prix et de l'échéancier, liste et historique dans `mfe-subscription` ; ADR-0031 | Fusionnée |
| 2C — règles de souscription, renvois et remise bornée | branche `claude/suite-plan-directeur` | Règles du modèle tarifaire (exclusion, renvoi de niveau 1 à 3, avertissement ; condition CEL) compilées et évaluées à chaque tarification ; devis renvoyé ou refusé ; tâche de renvoi et arbitrage selon « puis-je ? » (403 `DELEGATION_EXCEEDED`) ; remise bornée par la délégation (400 `DISCOUNT_ABOVE_DELEGATION`) ; règles dans l'atelier (lecture, éditeur, simulateur) et dans la souscription (état du renvoi, arbitrage) ; ADR-0032 | Fusionnée |
| 2D — questionnaire dynamique | branche `claude/suite-plan-directeur` | Questionnaire dans la définition (étapes, questions typées, conditions structurées, liaison aux variables) et contrôle n°8 ; questionnaire dans l'offre ; devis déclaré par ses réponses (contrôle, réponses obligatoires avant la tarification) ; déclaration archivée à l'émission ; paquet `@skyrocket/questionnaire` ; atelier : onglet, aperçu mobile, éditeur ; souscription : saisie par questionnaire et déclaration ; ADR-0033 | Fusionnée |
| 2E — acceptation par code et dossier de preuve | branche `claude/suite-plan-directeur` | Code à usage unique par SMS ou WhatsApp (empreinte HMAC, 10 minutes, 5 essais, débit limité avec 429 et `Retry-After`) ; état `ACCEPTED` du devis ; module `evidence` : étapes chaînées par empreinte SHA-256 et cachetées Ed25519, intégrité recalculée à la lecture ; module `messaging` : port d'envoi et boîte de développement ; API et client front ; souscription : panneaux d'acceptation et de dossier de preuve ; ADR-0034 | Fusionnée |
| 2F — transmission du courtier vers l'agent | branche `claude/suite-plan-directeur` | États `TRANSFERRED` et `READY_TO_BIND` du devis ; trace de la transmission (mot du courtier, échanges de compléments, prise en charge ou refus motivé) ; tâches `QUOTE_TRANSFER` (corbeille des agents, 72 h) et `QUOTE_COMPLEMENT` (confiée au courtier) ; l'auteur ne traite pas son dossier ; API et client front ; souscription : panneau « Transmission », filtres et signal « Complément demandé » ; ADR-0035 | Fusionnée |
| 2G — paiement Orange Money | branche `claude/suite-plan-directeur` | Contrôle final du devis accepté (`READY_TO_BIND`) ; module `billing` (schéma `billing`) : demandes de paiement à référence `PAI-…`, montant tiré du devis figé, compte marchand par locataire, une demande active par devis ; port `MobileMoneyGateway` et simulateur ; notifications signées HMAC (horodatage, rejeu sans effet, locataire retrouvé par la référence), interrogation de secours et expiration ; verrou de ligne ; anomalies `PAYMENT_ANOMALY` (tardive, en double, montant différent) ; contrat `billing` et client front ; souscription : panneau « Paiement » ; ADR-0036 | Fusionnée |
| 2H — caisse agence, virement et chèque | branche `claude/suite-plan-directeur` | Moyens `CASH`, `BANK_TRANSFER` et `CHEQUE` dans les demandes de paiement ; compte bancaire du locataire et proposition par moyen ; sessions de caisse (fonds, une ouverte par caissier, plafond, reçus `REC-…`, clôture avec écart calculé et justifié, bordereau) ; tâches `CASH_CLOSING` et `PAYMENT_VALIDATION` ; approbation, confirmation et rejet par un administrateur qui n'est pas l'auteur ; verrou par devis ; contrat `billing` étendu et client front ; souscription : choix du moyen, reçu, validation, page « Caisse » ; ADR-0037 | Fusionnée |
| 2I — émission du contrat, conditions particulières et quittance | branche `claude/suite-plan-directeur` | État `BOUND` du devis et émission sous `If-Match` (paiement confirmé exigé, 409 `PAYMENT_REQUIRED`) ; module `policy` (schéma `policy`) : contrat `POL-…`, période de garantie, état du jour ; quittance payée `QUI-…` dans `billing` ; module `document` : PDF PDFBox stockés en base avec empreinte ; conditions particulières et quittance bilingues, à la marque du distributeur, empreintes au dossier de preuve ; contrat `policy.yaml` et client front ; souscription : panneau « Émission », page et liste des contrats, section de la fiche client ; ADR-0038 | Fusionnée |
| 2J — attestation à QR code et vérification publique | branche `claude/suite-plan-directeur` | Bloc QR code dans les PDF (ZXing, vectoriel) ; module `attestation` (schéma `attestation`) : attestation `ATT-…` délivrée à l'émission, plaque tirée de la réponse `immatriculation`, PDF bilingue au dossier de preuve ; adresse de vérification signée HMAC-SHA256 (404 sans la bonne signature) ; vérification publique sans jeton, JSON minimal ou page HTML autonome (no-store, noindex, CSP stricte), jamais le nom de l'assuré ; annulation par l'administrateur sous `If-Match` avec motif ; contrat `attestation.yaml` et client front ; souscription : section « Attestation d'assurance » de la page du contrat ; ADR-0039 | Fusionnée |
| 2K — pièces du dossier et IA documentaire v1 | branche `claude/suite-plan-directeur` | Module `docai` (schéma `docai`, RLS) : pièces rattachées au dossier du devis, dépôt multipart (JPEG, PNG, PDF, 10 Mo) sous verrou du dossier, remplacement par type ; file en base et worker planifié (bail, `SKIP LOCKED`, reprises exponentielles, revue après 5 échecs) ; qualité d'image, consentement au traitement automatisé, lecture par le port `DocumentUnderstandingPort` (adaptateur Claude par le SDK Java officiel, sortie contrainte par JSON Schema, repli serveur ; adaptateur de spécimens en dev) ; contrôles déterministes (validité, majorité, MRZ, rapprochement des noms avec dictionnaire de variantes, catégorie de permis, plaque, puissance, VIN, titulaire) et politique JSON versionnée (`BLOCKING`/`REVIEW`) ; consignes bilingues fixes ; tâche `DOCUMENT_REVIEW` et décision motivée d'un agent sous `If-Match` ; émission refusée sans les pièces (409 `DOCUMENTS_INCOMPLETE`) ; empreinte d'idempotence des envois multipart ; contrat `docai.yaml` et client front ; souscription : section « Pièces du dossier » ; ADR-0012 et ADR-0013 | Fusionnée |
| 2M — SMS et WhatsApp | branche `claude/suite-plan-directeur` | File d'envoi persistante (`messaging.message`, RLS) enfilée dans la transaction de l'appelant, premier envoi après la validation, répartiteur planifié (bail conditionnel, 5 essais exponentiels, disjoncteur par fournisseur) ; bascule SMS d'un WhatsApp en échec ; modèles versionnés bilingues (`templates.json`, code d'acceptation expurgé après l'envoi) ; adaptateurs API SMS d'Orange et WhatsApp Business Cloud, accusés signés (`/webhooks/messaging/...`) ; module `notification` : devis émis, pièce refusée, paiement confirmé, contrat émis, selon le canal préféré du client (`preferredChannel`) ; historique `listPartyMessages` (numéro masqué) ; souscription : canal préféré et « Messages envoyés » ; ADR-0041 | Fusionnée (#10, #11) |
| 2L — console de revue des pièces et audit par échantillonnage | branche `claude/suite-plan-directeur` | Zones des champs lus en pixels de l'image normalisée (schéma d'extraction 2026.2) ; image de revue servie en JPEG normalisé (`no-store`, `nosniff`, lecture journalisée) ; file `listDocumentReviews` (à vérifier, audit) triée par échéance, délai de revue par produit (`reviewDelay`, 72 h par défaut) ; corrections vérifiées sans effet (`checkQuoteDocument`) puis portées par la décision motivée, contrôles rejoués et table `docai.correction` ; audit par échantillonnage déterministe (`auditRate`), tâche `DOCUMENT_AUDIT` et `auditQuoteDocument` (infirmation avant émission = refus, après émission = tracée) ; microfrontend `mfe-docai-review` (`/revue-pieces`) : file à deux onglets, image et calque des zones, champs corrigeables, contrôles rejoués, décision et audit motivés, 412 signalé ; ADR-0040 | Fusionnée |
| 2N — espace client | branche `claude/suite-plan-directeur` | Annuaire public des locataires et marque (`getPortalBrand`) ; connexion par code à usage unique envoyé au téléphone de la fiche (réponse identique pour un numéro inconnu, envoi en arrière-plan, limites par numéro et par adresse, code et adresse gardés en HMAC) ; jeton du client HS256 sur une chaîne de sécurité propre à `/api/v1/portal/**`, refusé par le back-office (RS256 seul) ; appareil de confiance (90 jours, révocable) ; exemption Spectral `x-authentication-step` ; lectures `listPortalPolicies`, `getPortalPolicy`, `downloadPortalPolicyDocument` limitées aux fiches du téléphone ; application autonome `mfe-customer-portal` (marque du locataire, français et anglais, 106 Ko) ; ADR-0042 | Fusionné (#11) |
| 2O — parcours mobile hors ligne | branche `claude/suite-plan-directeur` | Coffre chiffré `@skyrocket/offline` (AES-GCM 256 non exportable par utilisateur, données associées) ; session hors ligne du shell (profil sans jeton, 7 jours) ; catalogue, offre et fiche client gardés ; brouillon de devis et pièces photographiées (JPEG 1600 px, PDF tel quel) ; `capturedOfflineAt` (5 min dans le futur, 30 jours au plus) ; synchronisation idempotente au retour du réseau (« À corriger », « Envoi partiel ») ; page « Brouillons » ; service worker du shell (page gardée, `/static/` cache d'abord, manifestes des distants réseau d'abord, `/api/` jamais gardé) ; parcours `e2e:offline` ; ADR-0043 | Fusionné (#11) |
| 2P — serveur MCP des agents IA | branche `claude/suite-plan-directeur` | Passerelle `agent-gateway` (port 8081, serveur MCP de Spring AI, HTTP « streamable », sessions MCP en mémoire, sans base ni secret) ; jeton Keycloak de l'utilisateur à l'audience `skyrocket-agent-gateway`, relayé tel quel au cœur ; métadonnées de ressource protégée (RFC 9728) et client public `skyrocket-mcp` (PKCE S256) ; limite des agents dans le cœur (`AgentAccessFilter` : `x-agent-risk` du contrat comparé au risque maximal du client, 403 `AGENT_ACTION_NOT_ALLOWED` avec la piste `ASK_A_HUMAN`, journal agent/utilisateur/outil/intention) ; 13 outils `read` et `low` (produits, clients, devis, formules, pièces, contrat, attestation) avec résumé en français, `structuredContent`, actions de l'agent et actions réservées à un utilisateur, idempotence et `If-Match` ; ressources `glossary://terms`, `catalog://products/{code}`, `jurisdiction://{country}/rules` ; `llms.txt` annonce le serveur ; parcours `e2e:mcp` avec le client MCP TypeScript officiel ; ADR-0011 | Fusionné (pull request #12) |
| 2Q — workflows Arazzo et prompts MCP | branche `claude/suite-plan-directeur` | Documents Arazzo 1.0.1 dans `contracts/arazzo` (`souscription-auto` : 7 workflows du devis au contrat ; `transmission-courtier` : 2) avec les extensions `x-skyrocket-actors`, `x-agent-risk` et `x-mcp-prompt` ; règles Spectral `spectral:arazzo` et 4 règles SkyRocket ; `tools/arazzo` : exécuteur (expressions, critères, `retry`, clé d'idempotence par étape, arrêt avec l'étape, le statut et le détail RFC 9457) et contrôle des documents contre les contrats (opérations, paramètres, risque) ; le cœur sert `GET /arazzo` et `GET /arazzo/{name}`, annoncés par le catalogue des APIs et `llms.txt` ; prompts MCP `souscrire_assurance_auto` et `comparer_formules` dérivés des workflows dans la passerelle ; parcours `e2e:arazzo` (agent, adm et courtier, du devis au contrat avec attestation, puis transmission) et prompts vérifiés par `e2e:mcp` ; ADR-0044 | Fusionné (pull request #12) |
| 3G — commissions des intermédiaires | branche `claude/suite-plan-directeur` | Plafonds `commissionCaps` du pack par catégorie fiscale (dev GN : AUTO_RC 10 %, AUTO_DOMMAGES 20 %, MRH 25 %) ; barème `commissions` par canal (`AGENCY`, `POINT_OF_SALE`, `GENERAL_AGENT`, `BROKER`) sur chaque garantie, contrôle n°9 `COMMISSIONS`, éditeur de garantie de l'atelier ; règle `commission.acquisition` (`ISSUANCE`, `COLLECTION` par défaut) dans la délégation `ORGANIZATION` d'un intermédiaire, formulaire de délégation de l'administration ; `CommissionRules` (taux effectif pondéré par les primes, taux ramené au plafond du pack du prix) ; rattachement du contrat à l'organisation de l'auteur du devis (`billing.commission_assignment`) ; une ligne par quittance (`billing.commission_line`, `PENDING`, `ACQUIRED`, `CANCELLED`, reprises négatives) à l'émission, à l'avenant, au renouvellement et au remboursement, acquise au paiement ou à l'émission selon la règle ; événement `CommissionComputed`, journal `commission.computed` ; API `getPolicyCommissions` et `getCommissionStatement` (bordereau du mois par date d'acquisition, total par devise) ; écrans : section « Commissions » de la page Contrat, page « Commissions » (mois, organisation pour l'administrateur, impression) ; parcours `e2e:subscription` : commission acquise à l'émission et bordereau du mois de l'agent ; ADR-0050, amendements des ADR-0005, ADR-0028, ADR-0035 et ADR-0045 | en cours |
| Validation « au nom de » (hors plan) | branche `claude/suite-plan-directeur` | Code personnel de l'administrateur (`org.admin_validation_code`, BCrypt d'un HMAC par `SKYROCKET_ADMIN_CODE_KEY`, 5 essais, réservés avant la comparaison, puis 15 minutes de blocage, remise à zéro par un autre administrateur) ; `AdminValidation.authorize` (rôle, motif de 10 à 500 caractères, code, `ON_BEHALF_NOT_NEEDED`) et tâche `INFORMATION_NOTICE` ; recours sur l'acceptation du devis au nom du client (étape `ADMIN_ON_BEHALF` du dossier de preuve, message `QUOTE_ACCEPTED_ON_BEHALF`), les renvois et transmissions, les visas juridique et du porteur et les corrections ou le rejet de l'atelier, les délégations, les paiements déclarés et les caisses à double validation (quatre yeux levés et tracés) ; champ `onBehalf` des actions, liens et gabarits `…OnBehalf`, `GET`/`PUT /me/validation-code` et `DELETE /users/{username}/validation-code` ; fenêtre partagée `OnBehalfDialog`, boutons « au nom de » de la souscription, de la caisse, de l'atelier et des délégations, page « Mon code de validation » et raccourci du shell ; ADR-0049 | fusionné (pull request #15) |
| 3F — relances et procédure de non-paiement | branche `claude/suite-plan-directeur` | Relances des échéances émises aux décalages `skyrocket.receivables.reminder-offsets` (`ReminderSchedule`, `billing.invoice_reminder`), avis `PREMIUM_DUE_SOON` et relance `PREMIUM_OVERDUE` (`PremiumReminderDue`, modèles bilingues WhatsApp et SMS) ; tâche `PREMIUM_FOLLOW_UP` « Prime à relancer » à J+1 ; bloc facultatif `nonPayment` du pack (dev GN : 10, 30 et 10 jours) ; procédure par contrat (`policy.dunning`, `DunningSteps`, `PolicyReceivables`) : mise en demeure (avis PDF `FORMAL_NOTICE`, `FormalNoticeIssued`), suspension `UNPAID_PREMIUM` (`PolicySuspendedForNonPayment`), résiliation `NON_PAYMENT` ; le paiement clôt la procédure et remet en vigueur le lendemain ; tâche planifiée `ReceivablesSweep` et route de dev `POST /dev/receivables/sweep` ; API : `reminders`, `dunning` et lien `formalNotice` des quittances du contrat, `listReceivables`, `nonPayment` du pack, dates de la procédure dans l'espace client ; écrans : relances et procédure des quittances, avis de mise en demeure, page « Impayés », issue « Contrat terminé » de la corbeille ; parcours `e2e:arazzo` d'un contrat impayé jusqu'à sa résiliation ; ADR-0048, amendements des ADR-0005 et ADR-0045 | fusionné (pull request #14) |
| 3E — renouvellements | branche `claude/suite-plan-directeur` | Terme numéroté et daté du contrat (`term`, `termStartsOn`) ; fenêtre de proposition (`skyrocket.renewals.notice-days`, 30 jours, 400 en dev), période suivante et mode (tacite reconduction pour un terme de 12 mois, sinon temporaire, `RenewalTerms`) ; seules les conditions de vente changent (`RenewalChanges`, 400 `NOT_ALLOWED` sur une réponse contractuelle) ; version de renouvellement (`ProductOffers.renewalVersion` : celle du contrat tant qu'elle est en vente) tarifée à la date du nouveau terme ; proposition par terme (`policy.renewal` : `PROPOSED`, `ACCEPTED`, `DECLINED`, `LAPSED`, `WITHDRAWN`) qui émet les échéances du terme suivant (`term` des quittances) ; le lettrage de la première accepte et renouvelle (transaction `RENEWAL`, `PolicyTimeline.renew`, conditions particulières du terme, attestation de la nouvelle période, `PolicyRenewed`) ; non-renouvellement (`NON_RENEWAL`, avis PDF) ; retrait de la proposition par un acte de gestion ; tâche planifiée `RenewalSweep` (tacite reconduction, expiration) ; API `simulatePolicyRenewal`, `preparePolicyRenewal`, `getPolicyRenewal`, `declinePolicyRenewal`, `listRenewals`, gabarits HAL-FORMS ; écran Contrat : section « Renouvellement » (simulation, proposition, non-renouvellement), quittances « Renouvellement — échéance n sur N », portefeuille « À renouveler » ; espace client : échéance de renouvellement, période du terme en cours ; workflows Arazzo `renouvelerContrat` et `nePasRenouveler` joués par `e2e:arazzo`, proposition préparée à l'écran dans `e2e:subscription` ; ADR-0047, amendements des ADR-0006 et ADR-0045 | T1 et T2 fusionnés (pull request #13), suite proposée dans la pull request #14 |
| 3D — avenants tarifés | branche `claude/suite-plan-directeur` | Transaction `ENDORSEMENT` (motifs véhicule, risque, formule, garanties) ; changements purs (`EndorsementChanges` : questions contractuelles seulement, 400 `NOT_ALLOWED` et `NO_CHANGE`) et prime au prorata par composante avec l'arrondi du pack (`EndorsementPremium`) ; re-tarification d'une version publiée, suspendue ou retirée (`ProductOffers.reprice`) ; risque courant dans l'en-tête du contrat, avant et après dans `policy.endorsement` ; quittance de prime complémentaire rattachée à l'avenant ou ristourne d'origine `ENDORSEMENT` ; aucune transaction datée avant le dernier avenant ; avenant PDF, nouvelle attestation si l'immatriculation change, audit et événement `PolicyEndorsed` ; API `simulatePolicyEndorsement` et `endorsePolicy` (sous `If-Match`), gabarit HAL-FORMS ; écran Contrat : « Modifier le contrat », simulation, confirmation, historique des changements, quittances d'avenant nommées, aussi dans l'espace client ; workflow Arazzo `modifierContrat` joué par `e2e:arazzo`, changement d'immatriculation à l'écran dans `e2e:subscription` ; ADR-0046, amendement de l'ADR-0006 | Fusionné (pull request #13) |
| 3C — quittancement | branche `claude/suite-plan-directeur` | Quittances `PREMIUM` et `REFUND` (états `ISSUED`, `PAID`, `CANCELLED`, `REFUNDED` ; « en retard » calculé) dans `billing` ; échéancier émis à l'émission du contrat, première échéance lettrée au paiement du devis ; demande de paiement sur un devis ou une quittance (`invoiceId`), tous les moyens (Orange Money, caisse, virement, chèque), lettrage à la confirmation, événement `InvoicePaid`, PDF de la quittance acquittée ; règlement pur des résiliations (échéances suivantes annulées, remboursement net de la ristourne) et des annulations (échéances restantes annulées, remboursement de ce qui a été payé) ; quittance de remboursement, tâche de l'administrateur, `recordInvoiceRefund` sous `If-Match` ; simulations avec `refundDue` et `cancelledInvoices` ; API `getPolicyInvoice` ; écran Contrat : quittances et leur état, encaissement d'une échéance, remboursement ; reçu de caisse d'une quittance ; espace client : échéances à payer et en retard ; workflows Arazzo `encaisserEcheance` et `rembourserAssure` joués par `e2e:arazzo` ; fractionnement d'Auto Particulier en données de dev ; ADR-0045 | T1 à T4 fusionnés (pull request #12), suite fusionnée (pull request #13) |
| 3B — annulation et duplicata | branche `claude/suite-plan-directeur` | Transactions `ANNULMENT` et `DUPLICATE` (colonne `duplicate_of`), état `VOID` ; frise : annulation depuis le début, VOID à toute date, plus aucun acte ; `PolicyLifecycle` : simulation puis annulation (erreur d'émission avant la prise d'effet, prime TTC remboursée ; nullité, sans remboursement, pouvoir de résilier), avenant, attestations annulées tout de suite, audit et événement `PolicyAnnulled` ; duplicata des conditions particulières ou de l'attestation (perdu, volé, détérioré), marqué « Duplicata » avec la date et le motif, même numéro et même QR code, sans frais ni `If-Match` ; API `simulatePolicyAnnulment`, `annulPolicy` (sous `If-Match`), `issuePolicyDuplicate` (201 et adresse du PDF), gabarits HAL-FORMS ; écran Contrat : « Annuler le contrat » après simulation, « Délivrer un duplicata », historique ; espace client : état Annulé, intitulés de l'avenant et des duplicatas ; workflows Arazzo `annulerContrat` et `delivrerDuplicata` joués par `e2e:arazzo` ; amendement de l'ADR-0006 | Fusionné (pull request #12) |
| 3A — suspension, remise en vigueur et résiliation | branche `claude/suite-plan-directeur` | Transactions immuables (`policy.transaction`, ajout seul) et versions bi-temporelles (`policy.version` : état sur `valid` daterange, tel que connu sur `recorded` tstzrange, exclusion GiST) ; colonne `policy.status` supprimée, état lu dans les versions ; reprise des contrats existants ; frise pure `PolicyTimeline` ; `PolicyLifecycle` : suspension, remise en vigueur (report du terme), simulation puis résiliation (ristourne au prorata, nulle pour non-paiement), avenant PDF, attestations annulées ou délivrées à minuit UTC, audit et événements, pouvoir de résilier pour les motifs de l'assureur ; API `listPolicyTransactions`, `getPolicyCoverage` (`on`, `asOf`), `simulatePolicyCancellation`, `cancelPolicy`, `suspendPolicy`, `reinstatePolicy` sous `If-Match`, gabarits HAL-FORMS ; écran Contrat : historique avec avenants, gestion par gabarits ; espace client : états Suspendu et Résilié ; workflow Arazzo `gestion-contrat` joué par `e2e:arazzo` ; ADR-0006 | Fusionné (pull request #12) |

Chaque incrément est vérifié par :

- les tests du backend (Testcontainers sur PostgreSQL 18) ;
- les tests du frontend et les budgets de taille ;
- des parcours de bout en bout dans Chromium sur la pile locale réelle. Au 2L, le parcours du produit compte
  23 étapes, de la création du produit à la comparaison de sa version suivante, questionnaire et corbeilles de
  `dt`, `dj` et `adm` comprises ; celui de l'organisation en compte 10 et celui de la souscription 57 (clients,
  devis déclaré par questionnaire, acceptation par code lu dans la boîte de développement et dossier de preuve,
  remise bornée et renvoi arbitré depuis la corbeille du souscripteur, puis devis du courtier accepté, transmis
  à la corbeille de l'agent, complément demandé et fourni d'une corbeille à l'autre, prise en charge, contrôle
  final, paiement refusé puis confirmé par le simulateur d'Orange Money et suivi par le courtier, chèque déclaré
  puis rejeté par un second valideur, caisse ouverte, encaissement en espèces avec reçu, clôture avec écart
  justifié approuvée depuis la corbeille de `adm`, pièces du dossier (identité expirée refusée, pièces valides
  validées, carte grise au nom de l'épouse au VIN mal lu ouverte depuis la corbeille dans la console de revue,
  VIN corrigé, contrôles rejoués et validation motivée, puis audit confirmé de la pièce d'identité validée
  automatiquement), émission du contrat du devis payé
  en espèces, téléchargement
  de ses conditions particulières en PDF, attestation à la plaque déclarée, vérification publique sans connexion,
  signature modifiée refusée, annulation par `adm` aussitôt visible sur la page publique, devis converti renvoyant
  au contrat, lecture du contrat par le courtier, messages au client sur sa fiche : code par SMS, devis émis par
  WhatsApp, puis contrat émis par SMS une fois le client passé au SMS).

## Phase par phase (§15.2)

### Phase 0 — Cadrage et fondations

| Livrable technique | État |
|---|---|
| Monorepo, intégration continue, environnements locaux, Keycloak | ✅ Livré |
| Squelette de bout en bout (shell → microfrontend → API → base) | ✅ Livré |
| Premières ADR, règles d'API et Spectral | ✅ Livré (23 ADR rédigées sur 33 à ce jour) |
| Amorce du design system | ✅ Livré |
| Squelette déployé en recette | ❌ Pas d'environnement de recette |

Briques techniques reportées :

- API de thème par locataire ;
- génération springdoc et contrôle de compatibilité oasdiff ;
- client généré par Orval ;
- validation de l'audience des jetons ;
- session du microfrontend servi seul.

### Phase 1 — Socle et usine à produits

| Livrable | État | Ce qui reste |
|---|---|---|
| Méta-modèle produit | ✅ Livré (1A) | — |
| Moteur de tarification CEL et tables de décision, import et export Excel | ✅ Livré (1B, 1D, 1F) | Frais Carte Brune (phase 5) ; borne des remises par délégation appliquée au devis (phase 2) |
| Tests et simulations | ✅ Livré (1B, 1C, 1D, 1I) | Simulation d'impact sur un portefeuille (attend les contrats de la phase 2) ; propriétés d'autres formes que la monotonie ; commentaire de la DT au-delà d'un seuil d'écart |
| Circuit DT → DJ → assureur porteur → Administration | ✅ Livré (1A) | — |
| Product Studio | ✅ Livré (1A à 1D, 1F) | — |
| Audit chaîné | ✅ Livré (1A) | Points de contrôle signés |
| Découverte des APIs (`api-catalog`, `llms.txt`, OpenAPI) | ✅ Livré (phase 0) | — |
| Pack Guinée v0 | 🟡 Structure livrée (1C) | Valeurs réelles (taxes, coût de police, tarif minimum RC) à collecter et à faire valider par la DJ |
| Locataires, marques, organisations, utilisateurs, rôles, délégations, convention de délégation | ✅ Livré (1G, 1H) | Notifications des propositions par courriel ou SMS (module `notification`, phase 2) ; délégations de sinistres par garantie, comptes d'encaissement, reversements et bordereaux de la convention (phase 3) ; thème de la marque appliqué au shell |
| Référentiels | ✅ Livré (1E) | Contenu officiel à faire valider par la DJ ; modèles de véhicules et zones de tarification à saisir ; référentiels du Sénégal et de la Côte d'Ivoire (phase 5) ; lien des variables de produit aux référentiels (phase 2) |
| Corbeille de tâches | ✅ Livré (1H) | Escalades et relances planifiées ; notifications ; réattribution par un responsable ; délais en heures ouvrées (§17.2 n°7) ; annulation d'une tâche devenue sans objet |

Critères de sortie de la phase 1 :

| Critère | État |
|---|---|
| Tarification par API en simulation | ✅ Atteint |
| Trois nouveaux produits (Auto, Deux et trois-roues, MRH) configurés selon leurs notes techniques, retrouvant 100 % des devis de référence | ❌ Bloqué : notes techniques et devis de référence non fournis. Les trois produits de démonstration ont des tarifs fictifs |
| Produits publiés en recette après les visas | 🟡 Le circuit fonctionne ; aucun environnement de recette |

**Reste pour clore la phase 1, en incréments de la taille des précédents :**

1. **1I — Produits réels** : outillage livré, produits réels bloqués par l'actuariat.
   - Livré : import des devis de référence par classeur Excel, tests de propriétés.
   - Reste : les trois produits configurés selon leurs notes techniques, leurs devis importés et 100 % au vert,
     puis la publication en recette.
   - Ce reste dépend de l'actuariat, de la DJ (valeurs du pack) et d'un environnement de recette.

### Phase 2 — Souscription de bout en bout

✅ Livrables techniques terminés (2A, 2B, 2C, 2D, 2E, 2F, 2G, 2H, 2I, 2J, 2K, 2L, 2M, 2N, 2O, 2P, 2Q) ; critères de
sortie à démontrer en recette. Elle réutilise directement :

- la tarification par API, avec la date de prise d'effet et le pack en vigueur ;
- l'idempotence et les ETag ;
- le journal d'audit ;
- l'i18n.

| Livrable | État | Ce qui reste |
|---|---|---|
| Clients et KYC | ✅ Livré (2A) | Fusion de fiches ; périmètre par organisation (un courtier ne voit que ses clients) ; plusieurs adresses ; liste des divisions administratives dans le formulaire ; phonétique adaptée aux langues de la région ; niveau « Vérifié » (avec l'IA documentaire) ; droits des personnes et rétention |
| Devis et révisions | ✅ Livré (2B) | Document PDF, lien de consultation, QR code et envoi au client (documents et notifications) ; date de début de commercialisation imposée à la date d'effet ; périmètre par organisation dans la liste ; filtre sur plusieurs états |
| Règles de souscription, renvois et remise bornée | ✅ Livré (2C) | Accord avec ajustements imposés (surprime, franchise) ; pièces exigées par une règle ; cotation manuelle ; files de renvoi par niveau ou par organisation ; double regard sur un renvoi |
| Acceptation par code à usage unique et dossier de preuve | ✅ Livré (2E) | Documents PDF/A et cachet X.509 PAdES ; stockage à verrouillage d'objets (Alfresco) ; géolocalisation consentie ; recette des fournisseurs SMS et WhatsApp réels (2M) ; acceptation depuis l'espace client ou par lien ; refus explicite du client ; signature qualifiée (P1) |
| Transmission courtier → agent | ✅ Livré (2F) | Choix d'un agent nommé et routage automatique (convention de distribution) ; transmission d'un agent à un confrère ; relance à mi-délai et escalade au superviseur ; périmètre par organisation ; pièces et mandat dans le dossier ; rémunération |
| Questionnaire dynamique | ✅ Livré (2D) | Types photo, géolocalisation et signature ; préremplissage depuis le client ou un devis précédent ; glisser-déposer dans l'éditeur ; questionnaire exigé pour publier ; bibliothèque de questionnaires ; recommandation de produit à l'étape « besoin » ; questionnaires des deux autres produits de démonstration |
| Paiements : Orange Money, caisse agence, virement et chèque | ✅ Livré (2G, 2H) | Adaptateur Orange Money réel (contrat marchand) ; import des relevés bancaires et rapprochement automatique ; annulation de reçu et remboursements ; impression du reçu (avec l'émission) ; dépôt bancaire rapproché ; plafond par agent ou agence ; rapprochement quotidien et traitement des orphelines ; reversements à l'assureur et bordereaux ; mandat d'encaissement du courtier ; rôles Finance et superviseur ; écran des comptes ; carte, prélèvement et autres portefeuilles |
| Émission : contrat, conditions particulières, quittance, attestation à QR code | ✅ Livré (2I, 2J) | Attestations papier numérotées et cartes brunes CEDEAO, plateforme nationale (phase 3) ; duplicata et annulation à la résiliation (phase 3) ; limitation de débit de la vérification publique et rotation de sa clé ; envoi des documents au client par SMS, WhatsApp ou courriel ; PDF/A, police embarquée et cachet ; stockage objet (Alfresco) ; règle de prise d'effet guinéenne confirmée par le pack ; impression du reçu de caisse |
| SMS et WhatsApp, notifications au client | ✅ Livré (2M) | Enrôlement chez Orange (accusés) et Meta (modèles approuvés) et recette avec de vrais comptes ; courriel et notifications push ; second fournisseur SMS ; notification « paiement demandé » et relances d'échéance ; validation des modèles par la Direction Juridique ; langues nationales ; préférences par type de notification et désinscription ; agent conversationnel WhatsApp (P1) ; liens vers l'espace client |
| Pièces, IA documentaire v1 et console de revue | ✅ Livré (2K, 2L) | Processus `docai-worker` séparé ; photos du véhicule ; classification par un modèle distinct ; authenticité et fraude (empreinte perceptuelle, réutilisation, retouches) ; antivirus, HEIC et PDF multipages ; stockage objet ; jeu d'évaluation `docai-evals` (≥ 60 % de décisions automatiques, < 1 % de faux acceptés), mesures en intégration continue et recalibration des seuils ; export des corrections pour l'annotation ; cellule centrale de revue inter-agences ; suite donnée à une infirmation d'audit après l'émission (phase 3) ; arrêt d'urgence par type de pièce ; politique de production validée par la souscription ; pièces dans l'espace client |
| Espace client | ✅ Livré (2N) | Déclaration de sinistre et paiement d'échéance (phases suivantes) ; acceptation du devis depuis l'espace client ; rotation du jeton d'appareil et liste des appareils de confiance ; nom de domaine par assureur ; pièces et messages dans l'espace client ; langues nationales |
| Parcours mobile hors ligne | ✅ Livré (2O) | Création d'un client hors ligne (dédoublonnage à la synchronisation) ; tarification indicative hors ligne ; Background Sync, onglet fermé ; verrou par code local ; effacement à distance d'un appareil perdu ; application native (P2) |
| Serveur MCP (outils `read` et `low`) | ✅ Livré (2P) | Outils `high` et `critical` avec approbation de l'humain mandant (P1) ; échange de jetons RFC 8693 ; enregistrement dynamique des clients MCP ; `explain_coverage`, `check_eligibility`, `create_document_upload_link` et la ressource des conditions générales ; registre des agents en base, arrêt d'urgence sans redémarrage et quotas par agent |
| Workflows Arazzo et prompts MCP | ✅ Livré (2Q) | Workflows `souscription-moto`, `souscription-mrh`, `renouvellement`, `declaration-sinistre` et `conception-produit`, et leurs prompts (avec les produits et les phases concernés) ; `goto`, workflows appelés en étape, JSONPath et XPath dans l'exécuteur ; dépôt des pièces dans un workflow ; exécution des workflows par un agent IA, avec approbation pour `high` et `critical` (P1) ; évaluation agentique (≥ 90 %) |

Aucun livrable technique restant. Critères de sortie du §15.2 à démontrer : souscription complète en recette, du
besoin au contrat émis ; paiement en bac à sable Orange Money ; IA documentaire à au moins 60 % de décisions
automatiques et moins de 1 % de faux acceptés sur le jeu d'évaluation ; évaluation agentique à au moins 90 %. Ils
attendent l'environnement de recette, les comptes Orange Money et les jeux d'évaluation.

### Phase 3 — Gestion des contrats et sinistres

🟡 Commencée (3A à 3G). Livrables :

- ✅ avenants, suspensions, résiliations, renouvellements — suspensions, remises en vigueur et résiliations livrées
  (3A), annulation et duplicata livrés (3B), avenants tarifés livrés (3D), renouvellements et non-renouvellement
  livrés (3E), procédure de non-paiement du pack (mise en demeure, suspension et résiliation automatiques) livrée
  (3F) ; reportés : avenant rétroactif, renvoi d'un avenant à un souscripteur habilité, coût d'avenant du pack,
  résiliation rétroactive, préavis et délai de grâce du pack, demande du courtier ou de l'espace client, paramètres
  de renouvellement du produit dans l'atelier, bonus-malus ;
- ✅ quittancement, encaissements et commissions — quittances des échéances, leur encaissement et les
  remboursements livrés (3C), avis d'échéance, relances et page « Impayés » livrés (3F), commissions des
  intermédiaires et bordereau mensuel livrés (3G) ; reportés : paiement depuis l'espace client, lettrage partiel et
  compensation, recouvrement contentieux, taux de commission négociés par intermédiaire, mandats d'encaissement
  des courtiers ;
- reversements et bordereaux de l'assureur porteur ;
- écritures vers Odoo, documents vers Alfresco ;
- stocks d'attestations ;
- réclamations ;
- sinistres : déclaration, provisions, expertise, règlements, recours, calculateur du corporel ;
- tableaux de bord.

Ordre de grandeur : 12 à 15 incréments, dont sept livrés.

### Phase 4 — Durcissement, pilote et généralisation

❌ Non commencée. Elle relève surtout de l'exploitation :

- tests de charge et test d'intrusion ;
- restauration et bascule vers le cloud de secours ;
- objectifs de niveau de service ;
- formation et pilote à Conakry.

Elle se termine par la **mise en production du lot 1**.

### Lot 2 du P0, phase 5 (Sénégal, Côte d'Ivoire) et phase 6 (IARD Entreprises)

❌ Non commencés :

- le lot 2 apporte la souscription en ligne par le client ;
- la phase 5 ajoute les packs CIMA, le XOF, les portefeuilles mobiles locaux et la Carte Brune ;
- la phase 6 ajoute les flottes, la multirisque professionnelle et la coassurance.

## Estimation de ce qui reste

| Phase | Durée au plan (§15.3) | Avancement estimé | Équivalent livré |
|---|---|---|---|
| 0 — Fondations (partie technique) | 4 semaines | ≈ 85 % | 3,4 semaines |
| 1 — Socle et usine à produits | 10 semaines | ≈ 90 % | 9,0 semaines |
| 2 — Souscription | 14 semaines | ≈ 100 % | 14,0 semaines |
| 3 — Contrats et sinistres | 12 semaines | ≈ 25 % | 3,0 semaines |
| 4 — Durcissement et pilote | 10 semaines | 0 % | 0 |
| **Lot 1** | **50 semaines** | **≈ 59 %** | **29,4 semaines** |
| Lot 2 du P0 | 15 semaines | 0 % | 0 |
| **P0 complet** | **65 semaines** | **≈ 45 %** | **29,4 semaines** |
| 5 — Sénégal et Côte d'Ivoire | 20 semaines | 0 % | 0 |
| 6 — IARD Entreprises (indicatif) | 24 semaines | 0 % | 0 |
| **Programme** | **109 semaines** | **≈ 27 %** | **29,4 semaines** |

**Méthode et limites**

- Les pourcentages pondèrent chaque phase par sa durée au calendrier du §15.3. Cette durée suppose cinq équipes
  et des phases qui se chevauchent : ce n'est pas une mesure d'effort.
- L'avancement d'une phase compte ses livrables techniques : livré pour 1, partiel pour ½.
- Les phases 2 et 3 portent les intégrations les plus lourdes : Orange Money, Odoo, Alfresco, IA documentaire,
  SMS et WhatsApp. Elles coûteront plus par semaine de calendrier que l'usine à produits.
- En incréments de la taille de 1A à 1I, il ne reste plus d'incrément de code pour la phase 1 : la saisie des
  produits réels attend l'actuariat. Il en reste 5 à 8, tous pour la phase 3 (la phase 3 compte deux de ses huit
  livrables comme livrés, « avenants, suspensions, résiliations, renouvellements » et « quittancement,
  encaissements et commissions »).
- La 3E termine le premier livrable : ses extensions reportées (avenant rétroactif, préavis et non-paiement du
  pack, paramètres de l'atelier) sont comptées dans les livrables qui les portent. La phase passe de 1 à 1,5
  livrable sur 8.
- La 3F ne change pas ce compte : la procédure de non-paiement complète un livrable déjà compté comme livré, et les
  relances avancent « quittancement, encaissements et commissions », qui reste partiel tant que les commissions
  manquent. Les pourcentages ne bougent donc pas ; l'avancement de la phase se lit aussi en incréments (six sur 12
  à 15).
- La validation « au nom de » est une demande hors plan : elle ne change aucun livrable et donc aucun pourcentage.
- La 3G termine « quittancement, encaissements et commissions » : ses extensions reportées (paiement depuis
  l'espace client, lettrage partiel, contentieux, taux négociés) ne changent pas la nature du livrable, et les
  mandats d'encaissement vont avec les reversements. La phase passe de 1,5 à 2 livrables sur 8 (sept incréments
  sur 12 à 15).

## Points qui attendent une décision ou une contribution extérieure

- **Confirmer le statut « Phase 0 engagée »** du plan directeur : le GO du §15.1 est supposé au 11 janvier 2027.
- **Notes techniques et devis de référence** des trois produits (actuariat) : critère de sortie de la phase 1.
- **Valeurs réelles du pack Guinée** (taxes, coût de police, tarif minimum RC) à faire valider par la Direction
  Juridique. Tant qu'elles manquent, aucun produit ne peut être soumis hors du profil de développement.
- **Procédure de non-paiement du pack Guinée** (délais de la mise en demeure, de la suspension et de la résiliation,
  texte de l'avis de mise en demeure, remise en vigueur le lendemain du paiement) à faire valider par la Direction
  Juridique. Tant que le pack de production ne la porte pas, un contrat impayé n'a que les relances.
- **Validation « au nom de »** : texte du message `QUOTE_ACCEPTED_ON_BEHALF` envoyé au client accepté au nom du
  client, et liste des personnes habilitées à recevoir le rôle `TENANT_ADMIN`, à faire valider par la Direction
  Juridique (ADR-0049).
- **Commissions** : plafonds réels de chaque juridiction (le pack de dev GN porte des plafonds fictifs), règle
  d'acquisition par défaut sans convention (à l'encaissement), assiette (prime nette) et rattachement à l'auteur
  du devis, à faire valider par la Direction Commerciale, la finance et la Direction Juridique (ADR-0050).
- **Seuil d'écart** au-delà duquel la DT doit commenter une nouvelle version (non-régression, §4.4).
- **Environnement de recette** : hébergement et accès, pour déployer le squelette et publier en recette.
- **Contenu officiel des référentiels** : découpage administratif en vigueur (Institut national de la
  statistique), usages et genres alignés sur le tarif officiel, fêtes à date lunaire. Les listes livrées sont au
  statut « à valider ».

## Dette technique connue

Ces points ont été relevés en revue et reportés. Aucun ne bloque les parcours livrés.

**Phase 0**

- audience des jetons non validée ;
- microfrontend servi seul sans session ;
- budgets de taille mesurés avec une session simulée.

**1A**

- pas de limite de taille générale des requêtes ;
- pas de points de contrôle signés du journal d'audit ;
- jeton envoyé aux cibles HAL-FORMS absolues ;
- dépendance à la revérification `If-Match`.

**1B**

- pas de limite de coût des expressions CEL ;
- renommages non propagés dans les expressions ;
- objectif de 150 ms non mesuré ;
- simulation qui exige une `Idempotency-Key`.

**1C**

- ligne « Arrondi » toujours affichée ;
- `source` ignorée hors des étapes `FLOOR` ;
- une entrée de cache par date pour les simulations datées ;
- juridiction de l'URL du pack non validée ;
- lecture des packs depuis un jar imbriqué non testée.

**1D**

- corps de l'import Excel lu en entier avant le contrôle de 1 Mio, comme toute requête (limite générale de taille
  reportée depuis 1A) ;
- lien de téléchargement de l'export révoqué juste après le clic : vérifié dans Chromium seulement ;
- une seconde feuille quelconque est lue comme feuille des propriétés : vide, elle efface le résultat par défaut
  de la table ;
- une table extrême (plus de 4 Mio décompressée) s'exporte mais ne se réimporte pas.

**1G**

- liste des utilisateurs lue dans Keycloak en une page de 1000 au plus, avec un appel par utilisateur pour ses
  rôles ;
- délégation approuvée après sa date d'effet : une vérification datée d'un jour antérieur à l'approbation la
  compte déjà ;
- un administrateur du locataire peut désactiver un compte `PLATFORM_ADMIN` qui porte l'attribut du locataire
  (ses rôles réservés sont conservés) ;
- tant que `/me` n'a pas répondu, le formulaire d'accès de l'administrateur courant n'est pas encore figé (l'API
  refuse tout de même, 409) ;
- « aujourd'hui » de l'écran des délégations pris dans le fuseau du navigateur, celui de l'API en UTC.
