# Plan directeur — SkyRocket Insurance

**Plateforme IARD de bout en bout : usine à produits, souscription, contrats et sinistres, prête pour les agents IA**

Marchés : **Guinée (P0)**, Sénégal, Côte d'Ivoire · Périmètre initial : **IARD Particuliers** (automobile, deux/trois-roues, multirisque habitation) · Évolution prévue : **IARD Entreprises**

| Élément | Valeur |
|---|---|
| Version | 0.37 — incrément 3G : commissions des intermédiaires (ADR-0050) |
| Date | 19 décembre 2026 |
| Statut | **Phase 0 engagée : squelette technique de la plateforme (§15.2)** |
| Branche de travail | `claude/great-galileo-973gw4` |
| Version en ligne | [moustaphadaka.github.io/skyrocketinsurance](https://moustaphadaka.github.io/skyrocketinsurance/) |

**Légende**

| Symbole | Signification |
|---|---|
| ✅ | Choix de conception ou d'architecture proposé, à confirmer au GO |
| Décision n°N | Décision de la direction du 18 décembre 2026 (liste au §17.1) |
| ⚠️ | Point réglementaire ou terrain à faire valider (Direction Juridique, métier) avant tout paramétrage |
| ❓ | Point à préciser (liste consolidée au §17.2) |
| P0 / P1 / P2 | P0 = MVP Guinée · P1 = Sénégal, Côte d'Ivoire et enrichissements · P2 = IARD Entreprises et canaux avancés |

> **Vocabulaire.** Dans ce document, « agent » désigne l'**agent souscripteur ou délégataire** (un humain du réseau de distribution) et « **agent IA** » désigne un programme autonome qui découvre et appelle les APIs de la plateforme.

## Sommaire

- [0. Synthèse exécutive](#0-synthèse-exécutive)
- [1. Contexte marché et réglementaire](#1-contexte-marché-et-réglementaire)
- [2. Vision, périmètre et évolutivité](#2-vision-périmètre-et-évolutivité)
- [3. Acteurs, profils et droits](#3-acteurs-profils-et-droits)
- [4. Usine à produits (concept 1)](#4-usine-à-produits-concept-1)
- [5. Souscription, devis et contrat (concept 2)](#5-souscription-devis-et-contrat-concept-2)
- [6. Gestion des sinistres](#6-gestion-des-sinistres)
- [7. Intelligence documentaire et agents IA](#7-intelligence-documentaire-et-agents-ia)
- [8. Architecture cible](#8-architecture-cible)
- [9. APIs autoportantes et agent-ready](#9-apis-autoportantes-et-agent-ready)
- [10. Modèle de données](#10-modèle-de-données)
- [11. Packs juridictionnels](#11-packs-juridictionnels)
- [12. Exigences non fonctionnelles](#12-exigences-non-fonctionnelles)
- [13. Stratégie qualité et tests](#13-stratégie-qualité-et-tests)
- [14. Organisation du dépôt](#14-organisation-du-dépôt)
- [15. Feuille de route](#15-feuille-de-route)
- [16. Risques et mitigations](#16-risques-et-mitigations)
- [17. Décisions pour le GO](#17-décisions-pour-le-go)
- [Annexes](#annexes)

---

## 0. Synthèse exécutive

### 0.1 La vision en une phrase

SkyRocket Insurance est une plateforme unique qui permet à SkyRocket, distributeur délégataire adossé à un assureur porteur, et aux assureurs qui l'utilisent en SaaS, de **concevoir leurs produits IARD sans écrire de code**, de les **faire valider juridiquement**, de les **publier**, puis de les **distribuer** par leurs agents, délégataires et courtiers, par un espace client en ligne et par des agents IA, **du besoin du client jusqu'au contrat en gestion et au règlement des sinistres**. À terme, SkyRocket pourra devenir lui-même assureur agréé sans changer de plateforme.

### 0.2 Deux concepts, un seul cycle de vie

| Concept | Utilisateurs | Ce qu'il produit |
|---|---|---|
| **1. Usine à produits** | Direction Technique (conçoit), Direction Juridique (valide), assureur porteur (vise les produits qu'il porte), Administration globale (publie) | Des **versions de produits immuables** : marché, cible, formules, garanties, plafonds, franchises, clauses, questionnaire de risque, pièces exigées, règles de souscription, tarif, modèles de documents contractuels |
| **2. Souscription et gestion** | Agents souscripteurs et délégataires, courtiers, gestionnaires sinistres, clients (espace client), agents IA | Clients, devis, contrats, quittances, attestations, avenants, renouvellements, résiliations, sinistres |

Le concept 2 ne connaît **que** des produits publiés par le concept 1 : aucune règle métier de produit n'est codée en dur dans la souscription.

### 0.3 Décisions structurantes

| # | Décision ✅ | Pourquoi |
|---|---|---|
| 1 | **Le produit est une donnée versionnée, jamais du code** | Lancer ou modifier un produit = configuration, validation, publication. Aucune livraison logicielle, traçabilité totale, contrats toujours rattachés à la version exacte souscrite. |
| 2 | **Packs juridictionnels** par pays | La Guinée relève de son propre code des assurances (loi L/2016/034/AN), le Sénégal et la Côte d'Ivoire du Code CIMA. Taxes, règles de prise d'effet, mentions légales, documents et référentiels deviennent des paramètres datés : ajouter un pays = configuration. |
| 3 | **Multi-locataire, multi-entités, multi-devises dès le P0** | SkyRocket distribue pour un assureur porteur et loue la plateforme en SaaS à d'autres assureurs (décision n°1) : locataires isolés, marque propre à chacun, entités par pays (GNF, XOF, USD possible), réseau multi-intermédiaires. Aucune refonte à l'ouverture du Sénégal, de la Côte d'Ivoire, d'un nouvel assureur client, ni le jour où SkyRocket deviendra assureur agréé. |
| 4 | **Personnes physiques et morales, objets de risque génériques et multiples** | Les mêmes structures porteront les flottes, les multi-sites, la coassurance et la réassurance de l'IARD Entreprises. |
| 5 | **Monolithe modulaire Spring Boot + 2 processus spécialisés** | Équipe resserrée, cohérence transactionnelle (contrat + quittance + attestation), exploitation simple. Frontières de modules vérifiées automatiquement : extraction en microservices possible sans réécriture. |
| 6 | **Microfrontends React (Module Federation) découpés par domaine métier** | Équipes autonomes, déploiements indépendants, PWA mobile-first avec saisie hors-ligne pour le terrain. |
| 7 | **PostgreSQL unique, un schéma par module, contrats bi-temporels, audit chaîné** | Répondre de façon exacte et prouvable à « quelle couverture était en vigueur à la date du sinistre, telle que connue à telle date ? ». |
| 8 | **API-first et agent-ready** | OpenAPI 3.1 contract-first, actions possibles exposées dans chaque réponse (HAL-FORMS), erreurs RFC 9457 actionnables, idempotence, simulation, workflows Arazzo, `llms.txt`, serveur MCP : un agent IA exécute un parcours complet sans documentation externe. |
| 9 | **Validation documentaire automatique : « le modèle lit, les règles décident »** | Extraction multimodale, contrôles déterministes, cohérence croisée et anti-fraude. Intervention humaine uniquement par exception, plus un audit par échantillonnage. |
| 10 | **Conformité dès la conception** | Prise d'effet subordonnée au paiement (art. 13 du Code CIMA), traçabilité de chaque étape de la vente numérique (règlement CIMA n°01 de 2024), protection des données (Guinée, Sénégal, Côte d'Ivoire), dossier de preuve électronique. |
| 11 | **Séparation des pouvoirs et délégations chiffrées** | Concevoir ≠ valider ≠ publier. Plafonds de souscription et de règlement par utilisateur, double validation au-delà des seuils. |
| 12 | **Mobile money d'abord** | Orange Money représente environ 92 % des comptes de monnaie mobile en Guinée (mi-2025) ; comptes marchands de l'assureur et, en cas d'agrégation, du distributeur (décision n°8). Caisse agence, virement, chèque, carte bancaire, prélèvement et autres portefeuilles dès le lot 1 (décision n°19). Attestations papier sécurisées et numériques à QR code (décision n°7). |
| 13 | **Indépendance vis-à-vis des fournisseurs d'IA** | Modèles appelés derrière des interfaces (ports), modèles, prompts et seuils versionnés et évalués en continu. |
| 14 | **Hébergement local, secours dans un cloud international** | Site principal dans le pays ou la région, réplication continue vers un cloud international (décision n°3) ; Kubernetes standard, donc portable. |
| 15 | **Distribution déléguée outillée** | Convention de délégation avec l'assureur porteur, visa de l'assureur sur les produits qu'il porte, plafonds de délégation appliqués à chaque acte, bordereaux et reversements produits automatiquement (décisions n°1 et n°2). |
| 16 | **Produits entièrement nouveaux** | Aucun produit ni portefeuille repris (décisions n°5 et n°6) : conception actuarielle dès la phase 0, devis de référence générés à partir de la note technique, aucune migration. |
| 17 | **Bilingue français-anglais dès le P0** | Écrans, notifications et documents (décision n°14) ; la version française des documents fait foi ⚠️. |
| 18 | **Logiciels de gestion open source, hébergés et administrés en interne** | Odoo Community et modules de l'OCA pour la comptabilité SYSCOHADA, l'ERP et le CRM ; Alfresco Community pour la GED (décision n°17) ; authentification Keycloak, sauvegardes et secours communs avec la plateforme ; choix confirmé par une preuve de concept en phase 0 (§8.10). |

### 0.4 Phasage résumé

| Phase | Contenu | Durée indicative |
|---|---|---|
| 0 | Cadrage, validations juridiques, convention avec l'assureur porteur, conception actuarielle des produits, preuve de concept des logiciels de gestion, fondations techniques | 4 semaines |
| 1 | Socle et usine à produits (Auto, Moto, MRH Guinée) | 10 semaines |
| 2 | Souscription de bout en bout (devis → contrat), espace client, IA documentaire v1, Orange Money | 14 semaines (en chevauchement) |
| 3 | Gestion des contrats et des sinistres (dont le calculateur du corporel), reversements et bordereaux de l'assureur porteur, autres moyens de paiement, intégrations des logiciels de gestion | 12 semaines (en chevauchement) |
| 4 | Durcissement, pilote à Conakry, mise en production du lot 1 en Guinée (tout le P0 sauf la souscription en ligne) | 10 semaines |
| Lot 2 | Souscription en ligne par le client | 15 semaines (en chevauchement) ; mise en production environ 8 semaines après le lot 1 |
| 5 | Sénégal et Côte d'Ivoire (Code CIMA) | environ 20 semaines |
| 6 | IARD Entreprises | à planifier |

Mise en production en Guinée visée **environ 9 mois après le GO** avec cinq équipes (décision n°15) : le lot 1, à la mi-octobre 2027, porte tout le P0 sauf la souscription en ligne par le client, qui suit au lot 2 environ 8 semaines plus tard. Sénégal et Côte d'Ivoire vers la fin février 2028. Détail au [§15](#15-feuille-de-route).

### 0.5 Décisions prises et points à préciser

Les 22 décisions demandées dans la version 0.1 ont été prises le 18 décembre 2026 ([§17.1](#171-décisions-prises)). Les plus structurantes : SkyRocket démarre comme agent général ou délégataire adossé à un assureur porteur en Guinée et comme éditeur SaaS pour plusieurs assureurs, avec la possibilité de devenir assureur agréé ; tous les produits sont nouveaux et aucun portefeuille n'est repris ; la plateforme est hébergée localement avec une réplication dans un cloud international, et l'IA peut traiter les pièces hors du pays ; l'espace client, la souscription en ligne et le bilinguisme français-anglais entrent dans le P0.

La direction a ensuite confirmé la lecture des réponses sur le corporel et le canal direct, retenu une cinquième équipe et demandé des logiciels de gestion open source, hébergés et administrés en interne : Odoo Community pour la comptabilité, l'ERP et le CRM, Alfresco Community pour la GED (§8.10). Le lot 1 porte donc tout le P0 sauf la souscription en ligne par le client, livrée au lot 2. Les points qui restent à préciser sont tranchés pendant la phase 0 ou peu après ([§17.2](#172-points-à-préciser)). Le développement ne démarre qu'après le GO.

---

## 1. Contexte marché et réglementaire

### 1.1 Trois marchés, deux régimes juridiques

La Guinée **n'est pas membre de la CIMA** : elle applique son propre code des assurances et sa propre monnaie. Le Sénégal et la Côte d'Ivoire appliquent le Code CIMA et utilisent le franc CFA (XOF). C'est la raison d'être des packs juridictionnels du [§11](#11-packs-juridictionnels).

| Dimension | Guinée (P0) | Sénégal (P1) | Côte d'Ivoire (P1) |
|---|---|---|---|
| Cadre légal | Code des assurances, loi **L/2016/034/AN du 28 juillet 2016** (remplace la loi L/95/022/CTRN de 1995) | Code CIMA | Code CIMA |
| Autorité de contrôle | **BCRG — Direction de la Supervision des Assurances (DSA)** (retraits d'agréments prononcés en 2025 : supervision active) | Direction des Assurances (ministère des Finances) et CRCA (commission régionale de la CIMA) ⚠️ | Direction des Assurances (Direction générale du Trésor) et CRCA ⚠️ |
| Monnaie | GNF (pas de décimale en pratique) | XOF (pas de décimale) | XOF |
| Fuseau horaire | UTC+0, sans heure d'été | UTC+0 | UTC+0 |
| Assurance obligatoire clé | RC automobile vis-à-vis des tiers | RC automobile (Livre II du Code CIMA) | RC automobile (Livre II du Code CIMA) |
| Vente numérique | Pas de texte équivalent identifié ⚠️ | Règlement CIMA n°01/CIMA/PCMA/CE/2024 sur la distribution et la gestion numériques ⚠️ (numérotation à vérifier) | Idem |
| Attestation automobile | Papier sécurisé prénuméroté, attestation numérique à QR code et plateforme nationale (décision n°7) ; modèle réglementaire et existence d'une plateforme à confirmer ⚠️ | Dématérialisation en cours ⚠️ | **Attestation électronique à QR code** via la plateforme de l'ASA-CI depuis 2023, contrôlable à partir de la plaque ⚠️ |
| Carte Brune CEDEAO | Membre | Membre (bureau national créé en premier, délivrance systématique depuis le 1er octobre 2016) | Membre |
| Protection des données | Loi **L/2016/037/AN** (cybersécurité et données personnelles) et décret **D/2025/053** du 14 avril 2025 | Loi **2008-12**, Commission de Protection des Données Personnelles (CDP), réforme en cours | Loi **2013-450**, autorité : ARTCI ⚠️ |
| Mobile money | **Orange Money** (environ 92 % des abonnés en juin 2025), ex-MTN Guinée (cédée à l'État fin 2024, marque et API à confirmer ⚠️), Coris Money (arrivée en 2026) | Wave, Orange Money, Mixx by Yas (ex-Free Money) ⚠️ | Orange Money, MTN MoMo, Moov Money, Wave |
| Identité | Nouvelle **CNI biométrique** (gratuite en première demande depuis 2025), Registre National des Personnes Physiques (RNPP) en constitution, passeport, carte d'électeur avec NPI ⚠️ | CNI CEDEAO biométrique, passeport | CNI biométrique (NNI), passeport, titre de séjour |
| Téléphonie | +224, 9 chiffres | +221, 9 chiffres | +225, 10 chiffres |
| Langues usuelles | Français (officiel), pular, malinké, soussou | Français (officiel), wolof, pulaar, sérère | Français (officiel), dioula, baoulé |

> Les éléments marqués ⚠️ proviennent d'une recherche documentaire publique (sources en [annexe H](#h-sources-consultées)) et doivent être confirmés par la Direction Juridique avant tout paramétrage. Le plan ne fige aucun taux ni aucun article : tout est paramètre daté.

**Carte Brune CEDEAO.** Assurance RC automobile valable dans les 15 pays de la CEDEAO, émise par un bureau national dans chaque pays ; la victime d'un accident causé par un véhicule étranger s'adresse au bureau de son propre pays, qui instruit, règle puis se fait rembourser. Le secrétariat du Conseil des Bureaux annonce une **Carte Brune numérique généralisée à partir de janvier 2027** : la plateforme doit prévoir l'extension « Carte Brune » comme option de produit et un adaptateur d'intégration avec le bureau national.

### 1.2 Règles structurantes et impact sur la plateforme

| # | Règle | Source | Conséquence dans la plateforme |
|---|---|---|---|
| R1 | La RC automobile est obligatoire | Code guinéen, Livre II CIMA | Tout produit auto ou moto inclut la RC en garantie non retirable ; l'attestation est un livrable obligatoire du contrat. |
| R2 | **La prise d'effet est subordonnée au paiement de la prime** ; un délai de paiement de 60 jours au plus peut être accordé pour certains risques (réforme de 2011) | Art. 13 du Code CIMA, règlement n°0001/CIMA/PCMA/PCE/2011 | Statut « émis, en attente de paiement » sans couverture ; date d'effet = la plus tardive entre la date demandée et l'horodatage du paiement confirmé ; aucune attestation avant paiement ; délais dérogatoires paramétrables par produit et segment. Règle guinéenne à confirmer ⚠️. |
| R3 | **Tarif minimum réglementé de la RC automobile** et catégories d'usage réglementaires | CIMA (tarif minimum RC rappelé par l'ASA-CI) ⚠️, textes guinéens ⚠️ | Planchers non dérogeables dans le moteur de tarification : aucune remise ne descend sous le minimum ; nomenclature des catégories d'usage chargée depuis les textes officiels. |
| R4 | **Vente numérique** : signature du contrat par l'assureur et l'assuré, enregistrement de chaque étape (consentement, remise des documents précontractuels, confirmation), protection des données, dispositif de traitement des réclamations | Règlement CIMA n°01 de 2024 | Module « dossier de preuve » (chaque étape horodatée, hachée, signée) et module « réclamations ». Appliqué aussi en Guinée par prudence, sauf avis contraire ⚠️. |
| R5 | Formalisme du contrat : rédaction en français, conditions générales et particulières, clauses d'exclusion et de déchéance apparentes ⚠️ | Codes guinéen et CIMA | Génération documentaire versionnée et validée par la Direction Juridique ; styles « apparents » imposés pour certains types de clauses. |
| R6 | Déclaration du risque : l'assuré répond aux questions posées ; sanctions en cas de fausse déclaration (nullité si intentionnelle, réduction proportionnelle sinon) ⚠️ | Codes guinéen et CIMA | Le libellé exact de chaque question et la réponse sont archivés avec la version du questionnaire et l'horodatage. |
| R7 | Délais de déclaration de sinistre (planchers légaux) ; procédure d'**offre d'indemnisation des victimes corporelles** (Livre II CIMA : préjudices indemnisables, tables de conversion des rentes) | Codes guinéen et CIMA ⚠️ | Délais paramétrés par produit avec contrôle des planchers ; calendrier légal et alertes sur chaque dossier corporel. |
| R8 | Intermédiaires agréés (agents généraux, courtiers), mandats, plafonds de commissions éventuels ⚠️, reversement des primes encaissées | Codes guinéen et CIMA | Registre des intermédiaires avec numéro et dates d'agrément ; blocage automatique à expiration ; barèmes de commission plafonnés par juridiction. |
| R9 | Lutte contre le blanchiment (KYC proportionné, filtrage sanctions et personnes politiquement exposées pour les gros risques) | Réglementations nationales et communautaires | Niveaux de KYC par produit et montant ; filtrage obligatoire pour les personnes morales et les capitaux élevés (P1). |
| R10 | Reporting réglementaire (états statistiques et comptables, provisions pour sinistres à payer) | CRCA, BCRG/DSA ⚠️ | Codes de branche réglementaires portés par chaque garantie ; primes émises et acquises, provisions et sinistres calculables à toute date. |
| R11 | Fiscalité et parafiscalité (taxe sur les contrats d'assurance par branche, contributions éventuelles à un fonds de garantie automobile, frais Carte Brune, coût de police, timbres) | Codes des impôts nationaux ⚠️ | Moteur de taxes et frais par juridiction, daté et versionné ; aucun taux en dur. |
| R12 | Conservation des documents (contrats, sinistres, pièces comptables) ⚠️ | Droit national, OHADA | Politique de rétention par type de document, stockage non modifiable, purge contrôlée des données personnelles. |
| R13 | **Distribution déléguée** : un intermédiaire ne souscrit et ne gère les sinistres qu'en vertu d'un mandat écrit de l'assureur, dans les limites fixées ; les primes encaissées sont dues à l'assureur et lui sont reversées dans les délais convenus ⚠️ | Codes guinéen et CIMA, convention de délégation | Convention de délégation modélisée (produits, plafonds de souscription et de sinistres, rémunération, comptes d'encaissement, délais de reversement, bordereaux, audit) ; chaque acte contrôlé au regard de la convention ; assureur porteur mentionné sur tous les documents (décisions n°1 et n°2). |

### 1.3 Réalités du terrain et exigences qui en découlent

| Réalité observée | Exigence pour la plateforme |
|---|---|
| Pénétration de l'assurance très faible ; l'auto obligatoire domine ; beaucoup de clients achètent « l'attestation » pour le contrôle routier | Parcours RC express en moins de 5 minutes, puis montée en gamme (formules Tiers Plus, Tous Risques) proposée par l'agent |
| Contrats de courte durée très répandus (1, 3, 6 mois), en particulier pour les motos | Tarif court terme paramétrable, renouvellements fréquents et relances automatiques |
| Paiement en espèces et par mobile money, cartes bancaires rares | Mobile money en premier, caisse agence tracée (reçus numérotés, clôture journalière), remboursements par mobile money |
| Réseau 3G/4G intermittent, smartphones Android d'entrée de gamme, données mobiles coûteuses | PWA légère (budgets de poids), compression des images sur l'appareil, saisie et capture hors-ligne, mode « données faibles » |
| Adresses non normalisées (quartier, secteur, repères) | Modèle d'adresse souple : découpage administratif, texte libre, coordonnées GPS, Plus Code |
| Véhicules d'occasion importés ; cartes grises souvent restées au nom de l'ancien propriétaire (en Côte d'Ivoire, des refus d'assurer pour défaut de mutation ont été signalés ⚠️) | Règle « propriétaire ≠ souscripteur » paramétrable par juridiction, avec pièces justificatives (certificat de cession, procuration) |
| Taxis-motos très nombreux (Conakry, villes de l'intérieur), usage professionnel souvent non déclaré | L'usage est un facteur tarifaire et un critère d'éligibilité central ; contrôles par l'IA sur les photos et cohérence avec la déclaration |
| Fraude documentaire et « assurance après sinistre » | Horodatage infalsifiable, effet après paiement, détection des sinistres précoces, recherche des pièces réutilisées |
| Inondations saisonnières (Conakry, Dakar, Abidjan) | MRH : zonage du risque d'inondation, franchises spécifiques, regroupement des sinistres par événement (réassurance) |
| Habitat en concessions familiales, titres fonciers rares, location informelle | Justificatifs d'occupation alternatifs ; capital du contenu forfaitaire par pièce possible |
| Réseau électrique instable | Garantie « dommages électriques » proposée dans les modèles MRH |
| WhatsApp omniprésent | Canal de notification, d'envoi de devis, de collecte des pièces et de déclaration de sinistre |
| Littératie numérique variable, langues locales surtout orales | Accompagnement par l'agent, messages courts, pictogrammes, messages vocaux en langues locales (P2) |
| Noms aux graphies multiples (Diallo/Jallow, Bah/Ba, N'Diaye/Ndiaye), ordre nom/prénoms variable, homonymies fréquentes | Recherche approximative et phonétique, dédoublonnage multicritère (téléphone, numéro de pièce, date de naissance) |
| Distribution par agents généraux, bureaux directs, courtiers ; arrivée de la souscription embarquée dans les « super-apps » de mobile money | Back-office multi-intermédiaires et APIs partenaires (assurance embarquée) dès la conception |

### 1.4 Ce que nous retenons des plateformes du marché

Les grandes suites d'assurance (« core insurance ») ont validé quelques concepts que nous reprenons : séparation entre **modèle de produit** et **contrats**, tarification sous forme de **feuille de calcul traçable**, contrat géré comme une **suite de transactions** (affaire nouvelle, avenant, renouvellement, résiliation), sinistre découpé en **lignes de préjudice** avec provisions. Nous les adaptons au contexte : légèreté, mobile d'abord, API et agents IA d'abord, spécificités ouest-africaines natives (mobile money, court terme, Carte Brune, attestation, deux régimes juridiques).

---

## 2. Vision, périmètre et évolutivité

### 2.1 Deux concepts, un cycle de vie

```mermaid
flowchart LR
  subgraph C1["Concept 1 · Usine à produits"]
    A1["Conception<br/>Direction Technique"] --> A2["Validation juridique<br/>Direction Juridique"]
    A2 --> A3["Publication<br/>Administration globale"]
  end
  A3 --> CAT[("Catalogue publié<br/>versions immuables")]
  subgraph C2["Concept 2 · Souscription et gestion"]
    B1["Client et besoin"] --> B2["Risque et pièces<br/>validées par l’IA"]
    B2 --> B3["Tarif et devis"]
    B3 --> B4["Acceptation et paiement"]
    B4 --> B5["Contrat émis<br/>attestation"]
    B5 --> B6["Mise en gestion<br/>avenants, renouvellements"]
    B6 --> B7["Sinistres"]
  end
  CAT --> B1
```

### 2.2 Périmètre du P0 (MVP Guinée)

| Domaine | Inclus au P0 | Reporté |
|---|---|---|
| Modèle d'affaires | Distribution déléguée pour un assureur porteur (convention, plafonds, visa des produits, bordereaux, reversements) ; offre SaaS multi-assureurs (locataires isolés, double marque) | SkyRocket assureur agréé (cible, sans refonte) |
| Produits | Auto particulier (tourisme, promenade et affaires), deux/trois-roues (usage privé, livraison, taxi-moto), MRH (locataire, propriétaire occupant, propriétaire non occupant), tous nouveaux | IARD Entreprises (P2), produits affinitaires (P1) |
| Usine à produits | Méta-modèle complet, tarification, règles, clauses, documents, tests, simulation d'impact, workflow conception → juridique → visa de l'assureur porteur → publication | Import DMN, copilote IA avancé (P1) |
| Souscription | Parcours complet, devis, transmission courtier → agent, paiement, émission, attestation ; espace client (lot 1) et souscription en ligne par le client (lot 2) | USSD (P2) |
| Gestion | Avenants principaux, renouvellements, relances, résiliations, suspensions, ristournes | Régularisations de prime (P2) |
| Encaissement | Orange Money, caisse agence, virement, chèque, carte bancaire, prélèvement, autres portefeuilles mobiles ; quittances ; commissions ; mandats d'encaissement des courtiers ; reversements à l'assureur porteur ; export comptable | Moyens de paiement du Sénégal et de la Côte d'Ivoire (P1) |
| Sinistres | Déclaration → règlement des dommages matériels (auto, moto, MRH) ; corporel : gestion simple et calculateur paramétrable (régime guinéen ⚠️) ; bordereaux de sinistres pour l'assureur porteur | Paramètres du Livre II du Code CIMA (P1), portail prestataires (P1) |
| IA | Validation automatique des pièces de souscription (identité, permis, carte grise, photos), extraction des pièces sinistres, score de fraude par règles | Agent conversationnel WhatsApp (P1), estimation des dommages par photo (P1) |
| Agents IA | OpenAPI, `llms.txt`, Arazzo, serveur MCP (catalogue, éligibilité, devis) | Outils MCP à fort impact avec approbation (P1), A2A (P2) |
| Langues | Français et anglais : écrans, notifications, documents | Messages vocaux en langues nationales (P2) |
| Intégrations | Comptabilité SYSCOHADA, ERP et CRM (Odoo Community), gestion documentaire (Alfresco Community), hébergés et administrés en interne (§8.10) | — |
| Réassurance et coassurance | Structures de données présentes, codes de traités sur les garanties, contrôle de capacité | Écrans, bordereaux de réassurance, facultatives (P1/P2) |

Le P0 est livré en **deux lots** : le lot 1, à la mise en production, porte tout ce tableau sauf la souscription en ligne par le client, qui suit au lot 2 environ 8 semaines plus tard (§15.2). Cette répartition a été confirmée par la direction le 18 décembre 2026 (décisions n°12, n°13 et n°15).

### 2.3 Canaux

| Canal | Utilisateurs | Phase |
|---|---|---|
| Back-office web (shell + microfrontends) | 6 profils et rôles de support | P0 |
| PWA mobile terrain (même code, écrans adaptés) | Agents, courtiers, gestionnaires en déplacement | P0 |
| Lien sécurisé + WhatsApp + SMS (pièces, devis, acceptation, paiement, attestation) | Clients | P0 |
| APIs partenaires (assurance embarquée : banques, opérateurs, fintechs) | Partenaires | P1 |
| Serveur MCP et APIs pour agents IA | Agents IA internes et externes | P0 (lecture et devis) puis P1 |
| Espace client : contrats, attestations, paiements, sinistres (aux couleurs de SkyRocket ou de l'assureur) | Clients | P0 (lot 1) |
| Souscription en ligne par le client (parcours express RC d'abord, puis MRH) | Clients | P0 (lot 2) |
| Agent conversationnel WhatsApp (devis, sinistre) | Clients | P1 |
| USSD pour téléphones basiques (renouvellement, paiement) | Clients | P2 |
| Application native (si les besoins hors-ligne dépassent la PWA) | Agents | P2 |

### 2.4 Préparer l'IARD Entreprises dès maintenant

Aucune des structures du P0 ne doit être spécifique aux particuliers. Ce qui est prévu dès le départ :

| Besoin futur (Entreprises) | Choix de conception dès le P0 |
|---|---|
| Souscripteur personne morale (RCCM, NIF, représentants, groupe) | Modèle de « partie » polymorphe (personne physique ou morale) avec identifiants multiples |
| Flottes automobiles, incorporations et retraits en cours de contrat | Contrat **multi-objets** dès le P0 (un véhicule aujourd'hui, N demain) ; avenants d'ajout et de retrait d'objets |
| Multirisque professionnelle, multi-sites, activités | Types d'objets de risque définis par schéma (site, local, activité, marchandises…) sans changement de code |
| RC générale, incendie risques industriels, bris de machine, TRC/TRME, transport (polices d'abonnement avec aliments) | Garanties, formules et clauses génériques ; transactions de type « déclaration d'aliment » prévues dans le modèle |
| Tarification sur étude | Mode « cotation manuelle » encadré par délégation et justification, déjà utilisé pour les renvois du P0 |
| Primes provisionnelles et régularisables | Moteur de quittancement capable d'émettre des quittances de régularisation |
| Coassurance (apériteur, coassureurs) et réassurance facultative | Structures de partage du risque par contrat et par garantie présentes dans le modèle de données |
| Contrats en devises (ex. USD pour certains grands comptes, notamment miniers en Guinée) | Montants toujours accompagnés de leur devise, table de taux de change, devise de reporting par entité |
| Visites de risque, rapports d'ingénieurs | Tâches de souscription et pièces typées réutilisables |

---

## 3. Acteurs, profils et droits

### 3.1 Les six profils demandés

#### A. Direction Technique — conception et configuration des produits

- **Mission** : concevoir des produits performants et rentables, de la définition du marché et de la cible jusqu'au tarif.
- **Actions** : créer et modifier les brouillons de produits ; définir formules, garanties, plafonds, franchises, exclusions, questionnaire, pièces exigées, règles de souscription, modèles de tarification et tables ; proposer des clauses ; préparer les modèles de documents ; écrire et exécuter les jeux de tests ; simuler l'impact d'une nouvelle version sur le portefeuille ; soumettre au juridique ; répondre aux commentaires ; créer une nouvelle version d'un produit publié.
- **Ne peut pas** : valider juridiquement, publier, modifier une version soumise, validée ou publiée.
- **Sous-rôles** : concepteur produit, actuaire ou tarificateur (seul habilité à modifier les tables tarifaires), responsable technique (visa technique optionnel avant soumission).
- **Indicateurs** : délai conception → publication, taux de retours du juridique, couverture des tests, rentabilité (ratio sinistres/primes) par produit.

#### B. Direction Juridique — validation légale

- **Mission** : garantir la conformité de chaque version de produit et de chaque document contractuel avant publication.
- **Actions** : revue des versions soumises avec comparaison ligne à ligne ; check-list de conformité par juridiction ; commentaires ancrés sur un élément (garantie, clause, franchise) ; demande de corrections ; **visa juridique** signé ; rejet motivé ; propriétaire de la **bibliothèque de clauses** et des mentions légales ; validation des modèles de documents (conditions particulières, conditions générales, attestation, courriers) ; suivi des éventuels dépôts auprès de l'autorité ⚠️ ; contribution au pack juridictionnel ; supervision des réclamations et du contentieux.
- **Ne peut pas** : modifier la structure ou le tarif d'un produit, publier.
- **Indicateurs** : délai de revue, nombre d'allers-retours, non-conformités détectées après publication (cible : 0).

#### C. Administration globale — publication et droits étendus

- **Mission** : publier les produits validés et administrer tout l'écosystème.
- **Actions** : publier, programmer, suspendre et retirer les versions de produits ; gérer les entités, organisations, intermédiaires, conventions de distribution et de délégation, utilisateurs, rôles et délégations ; activer les packs juridictionnels ; administrer référentiels, intégrations (paiement, SMS, WhatsApp, attestation), agents IA (registre, droits, quotas, arrêt d'urgence), stocks d'attestations ; consulter l'audit ; procédure d'accès d'urgence.
- **Principe** : des droits absolus, **mais jamais anonymes ni silencieux**. Toute action est journalisée dans l'audit non modifiable ; publier sans visa juridique est interdit par défaut et n'est possible que par une procédure d'urgence explicitement activée, justifiée et notifiée à la Direction Juridique.
- **Dans l'offre SaaS** : ce profil existe dans chaque locataire (SkyRocket ou un assureur client) et ses droits s'arrêtent à ce locataire. La gestion des locataires eux-mêmes relève de l'administration de la plateforme (§3.2). Un produit porté par un assureur tiers ne peut être publié qu'avec le visa de cet assureur (§4.4).

#### D. Agent souscripteur / délégataire — souscription de bout en bout

- **Mission** : souscrire pour le client de bout en bout, jusqu'à la contractualisation et la mise en gestion.
- **Actions** : client et besoin, déclaration du risque, pièces, tarification, devis, acceptation, encaissement, **émission du contrat**, attestation, mise en gestion ; avenants, renouvellements, suspensions, résiliations dans la limite de sa délégation ; **reprise des dossiers transmis par les courtiers** ; arbitrage des renvois dans ses limites ; revue des pièces signalées par l'IA (s'il est habilité) ; caisse et stock d'attestations ; suivi de ses commissions.
- **Variantes** : agent général (mandataire de l'assureur), souscripteur interne (siège ou agence directe), délégataire de souscription (gestion déléguée). Elles diffèrent par la délégation, la rémunération et le périmètre visible. SkyRocket est lui-même agent général ou délégataire de l'assureur porteur en Guinée (décision n°1) : ses souscripteurs agissent dans les limites de la convention de délégation.

#### E. Courtier — souscription jusqu'à la contractualisation, puis transmission

- **Mission** : conseiller le client (mandat, devoir de conseil) et préparer un dossier complet.
- **Actions** : client et besoin, déclaration du risque, pièces, tarification, devis, acceptation du client, puis **transmission à un agent ou délégataire** qui finalise la contractualisation et la mise en gestion ; suivi du statut du dossier ; demandes d'avenant ou de résiliation pour ses clients ; déclaration de sinistre ; portefeuille et commissions. Par défaut, le client paie directement l'assureur ; un courtier titulaire d'un **mandat d'encaissement** (décision n°9) encaisse pour le compte de l'assureur et reverse dans les délais de sa convention.
- **Ne peut pas** : émettre le contrat ni délivrer l'attestation, sauf délégation spécifique (courtier délégataire).

#### F. Gestionnaire sinistres

- **Mission** : instruire et régler les sinistres déclarés sur les contrats, rapidement et sans fuite.
- **Actions** : enregistrer ou compléter une déclaration, vérifier la garantie, ouvrir le dossier, missionner les experts, fixer et réviser les provisions, proposer les offres, ordonner les règlements dans sa délégation, exercer les recours, clôturer et rouvrir, traiter les alertes de fraude, communiquer avec les assurés, les tiers et les prestataires.
- **Niveaux** : gestionnaire, gestionnaire senior, responsable sinistres ; double validation des paiements au-delà des seuils.
- **Gestion déléguée** : sur les contrats de l'assureur porteur, les gestionnaires de SkyRocket instruisent et règlent dans les limites de la délégation de gestion des sinistres ; au-delà, l'accord de l'assureur porteur est demandé par une tâche dédiée.

### 3.2 Rôles complémentaires recommandés

Ils ne font pas partie des six profils demandés mais sont nécessaires en production. L'administration de la plateforme, l'assureur porteur et le client sont utilisés dès le P0 ; les autres rôles peuvent être activés plus tard sans changement de conception.

| Rôle | Pourquoi |
|---|---|
| Administration de la plateforme (opérateur SkyRocket) | Création et paramétrage des locataires, packs juridictionnels communs, modèles d'IA, intégrations partagées, supervision ; aucun accès aux données métier d'un locataire hors procédure de support tracée, limitée dans le temps et consentie |
| Assureur porteur | Visa des produits qu'il porte, accord au-delà des délégations de souscription et de sinistres, consultation des bordereaux, des reversements et de l'audit de ses contrats |
| Finance et encaissements | Rapprochements, reversements des intermédiaires et à l'assureur porteur, remboursements, exports comptables |
| Audit et conformité (lecture seule) | Contrôle interne, autorité de contrôle, commissaires aux comptes |
| Superviseur de réseau / chef d'agence | Pilotage d'une agence, réaffectation des dossiers, validation de caisse |
| Revue documentaire centrale | Traitement des rares pièces que l'IA renvoie en revue, si l'on ne veut pas charger les agents |
| Client (P0) | Espace client : contrats, attestations, paiements, déclaration de sinistre ; souscription en ligne au lot 2 (décision n°13) |
| Agent IA (identité machine) | Droits limités, quotas, approbation humaine des actions sensibles (voir §9) |
| Prestataires (P1) : experts, garages, dépanneurs | Missions, devis, rapports, factures |

### 3.3 Modèle organisationnel

```mermaid
flowchart TD
  OP["Plateforme SkyRocket<br/>opérateur"] --> T1["Locataire SkyRocket<br/>distribution déléguée"]
  OP --> T2["Locataires SaaS<br/>assureurs clients"]
  T1 --> D1["SkyRocket Guinée<br/>agent général ou délégataire, GNF"]
  AP["Assureur porteur Guinée<br/>porte le risque"] ==>|convention de délégation| D1
  T1 -.-> F1["SkyRocket assureur agréé<br/>cible, plus tard"]
  D1 --> DI["Directions<br/>Technique, Juridique, Sinistres, Finance"]
  D1 --> N1["Souscripteurs<br/>et points de vente"]
  D1 --> N2["Courtiers partenaires<br/>avec ou sans mandat d’encaissement"]
  T2 --> E2["Entités légales<br/>par pays"]
  E2 --> N3["Directions, réseau direct,<br/>agents et courtiers"]
```

Chaque intermédiaire est lié à une entité par une **convention de distribution** : produits autorisés, barèmes de commission, mandat d'encaissement ou non, délais de reversement, délégation de souscription, agents de rattachement pour les transmissions (courtiers).

La **convention de délégation** lie SkyRocket à l'assureur porteur (décisions n°1 et n°2) : produits délégués, plafonds de souscription et de règlement des sinistres, rémunération (commissions, frais de gestion), comptes d'encaissement, délais de reversement, contenu et fréquence des bordereaux de primes et de sinistres, droit d'audit de l'assureur. La plateforme applique à chaque acte le plus restrictif de la délégation de l'utilisateur et de celle de SkyRocket, et chaque document mentionne l'assureur porteur. Un changement d'assureur porteur, ou le passage de SkyRocket au statut d'assureur agréé, se traduit par une nouvelle entité et de nouvelles versions de produits, appliquées aux affaires nouvelles et aux renouvellements, sans refonte.

Dans l'offre **SaaS**, chaque assureur client est un locataire isolé (données, clés de chiffrement, utilisateurs, marque). Les écrans, les documents et l'espace client portent la marque SkyRocket et, pour un assureur client, la marque de cet assureur (décision n°16). Les assureurs partenaires du Sénégal et de la Côte d'Ivoire pourront être porteurs de risque pour SkyRocket ou clients SaaS (décision n°2 ; rôle à préciser ❓).

### 3.4 Matrice des droits (vue simplifiée)

Légende : ✔ = autorisé · ◐ = autorisé dans la limite de la délégation ou de la convention · 👁 = lecture · — = interdit. DT = Direction Technique, DJ = Direction Juridique, ADM = Administration globale, AG = agent souscripteur/délégataire, CO = courtier, GS = gestionnaire sinistres, AP = assureur porteur (hors matrice, voir §3.2).

| Capacité | DT | DJ | ADM | AG | CO | GS |
|---|---|---|---|---|---|---|
| Créer ou modifier un brouillon de produit | ✔ | — | ✔ | — | — | — |
| Modifier les tables tarifaires | ◐ (actuaire) | — | ✔ | — | — | — |
| Proposer une clause / valider la bibliothèque de clauses | ✔ / — | ✔ / ✔ | ✔ / ✔ | — | — | — |
| Soumettre une version au juridique | ✔ | — | ✔ | — | — | — |
| Viser ou rejeter juridiquement | — | ✔ | — (sauf procédure d'urgence) | — | — | — |
| Publier, suspendre, retirer | — | — | ✔ | — | — | — |
| Paramétrer un pack juridictionnel | ◐ (tarifs réglementés) | ◐ (contenu légal) | ✔ | — | — | — |
| Utilisateurs, organisations, délégations, agents IA | — | — | ✔ | — | — | — |
| Consulter le catalogue publié | ✔ | ✔ | ✔ | ✔ | ✔ | ✔ |
| Créer un client, un devis | 👁 | 👁 | ✔ | ✔ | ✔ | 👁 |
| Accorder une remise commerciale | — | — | ✔ | ◐ | ◐ (proposition) | — |
| Arbitrer un renvoi de souscription | — | — | ✔ | ◐ | — | — |
| Transmettre un devis à un agent | — | — | ✔ | ✔ (vers un confrère) | ✔ | — |
| Encaisser une prime | — | — | ✔ | ✔ | ◐ (mandat d'encaissement) | — |
| Émettre le contrat et l'attestation | — | — | ✔ | ✔ | ◐ (courtier délégataire) | — |
| Avenant, suspension, résiliation | — | — | ✔ | ◐ | demande | — |
| Déclarer un sinistre | — | — | ✔ | ✔ | ✔ | ✔ |
| Provisionner, régler, recourir | — | — | ✔ | — | — | ◐ |
| Valider un paiement de sinistre au-delà du seuil | — | — | — | — | — | ◐ (senior, responsable) |
| Consulter le journal d'audit | 👁 (ses objets) | 👁 | ✔ | 👁 (ses objets) | 👁 (ses objets) | 👁 (ses objets) |

La visibilité des données est en plus restreinte par **périmètre organisationnel** : un courtier ne voit que son portefeuille ; un agent voit ses dossiers et ceux qui lui sont transmis ; un chef d'agence voit son agence ; un gestionnaire sinistres voit les dossiers de son entité ou de son équipe. Un utilisateur ne voit jamais les données d'un autre locataire. L'assureur porteur et l'administration de la plateforme ont leurs propres droits (§3.2) et ne figurent pas dans cette matrice.

### 3.5 Délégations chiffrées

Les délégations sont des données (par utilisateur ou par organisation, par produit, datées) évaluées à chaque action. Exemple **illustratif** (les valeurs sont fictives et seront fixées par la Direction Technique) :

| Pouvoir | Agent débutant | Agent général | Délégataire | Souscripteur siège | Courtier |
|---|---|---|---|---|---|
| Produits autorisés | Auto, Moto | Auto, Moto, MRH | Selon convention | Tous | Selon convention |
| Valeur assurée maximale par véhicule | 50 M GNF | 300 M GNF | 500 M GNF | Illimitée | Sans objet (devis seulement) |
| Remise commerciale maximale | 0 % | 10 % | 15 % | 25 % | Proposition soumise à l'agent |
| Arbitrage des renvois | Non | Niveau 1 | Niveaux 1 et 2 | Tous niveaux | Non |
| Émission | Oui (hors renvoi) | Oui | Oui | Oui | Non |
| Résiliation à l'initiative de l'assureur | Non | Non | Oui | Oui | Non |

Côté sinistres, chaque niveau a un plafond de provision et de règlement ; au-delà, la décision est transmise au niveau supérieur, puis à un comité. Les délégations des utilisateurs de SkyRocket ne dépassent jamais celles que la convention de délégation accorde à SkyRocket : au-delà, l'accord de l'assureur porteur est requis.

L'API expose un service « puis-je ? » (`GET /api/v1/permissions/check`) qui renvoie la décision **et sa raison** : utile aux écrans comme aux agents IA.

### 3.6 Séparation des tâches et garde-fous

1. Un concepteur ne peut pas viser son propre produit ; un juriste ne peut pas publier ; l'administration ne publie qu'une version visée (sauf procédure d'urgence tracée).
2. Celui qui crée un bénéficiaire de paiement de sinistre ne peut pas valider le paiement correspondant.
3. Un agent ne peut pas arbitrer un renvoi sur un dossier qu'il a lui-même créé au-delà de son niveau.
4. Toute modification de délégation, de taux de taxe ou de barème de commission est soumise à double validation et notifiée.
5. Les comptes de service et les agents IA n'ont jamais de droits supérieurs à ceux de l'humain pour lequel ils agissent.
6. L'opérateur de la plateforme n'accède aux données d'un locataire que par une procédure de support tracée, limitée dans le temps et consentie par ce locataire.

---

## 4. Usine à produits (concept 1)

### 4.1 Principes

1. **Tout est configuration.** Un produit est un ensemble de données (méta-modèle), de règles (expressions sûres) et de modèles de documents. Aucune ligne de code n'est écrite pour un produit.
2. **Versions immuables.** Numérotation `MAJEUR.MINEUR` : une version majeure change le contrat ou le tarif et exige un nouveau visa juridique ; une version mineure ne touche que des éléments déclarés non contractuels par la Direction Juridique (aides à la saisie, ordre d'affichage). Une version publiée n'est jamais modifiée. Chaque devis et chaque contrat référence la version exacte utilisée.
3. **Composition et réutilisation.** Bibliothèques partagées (garanties types, clauses, franchises, questionnaires, tables, modèles de documents) et surcharges contrôlées par juridiction ou par produit.
4. **Effet dans le temps.** Dates de début et de fin de commercialisation, date d'effet minimale et maximale des contrats, période de gestion extinctive (run-off) après retrait.
5. **Contrôles avant soumission.** Validation de structure, de cohérence, tests tarifaires, conformité juridictionnelle automatique ([§4.5](#45-contrôles-automatiques-avant-soumission)).
6. **Explicabilité.** Chaque prime calculée s'accompagne d'une trace détaillée, reproductible à l'identique des années plus tard.
7. **Bac à sable.** Chaque version est testable dans un simulateur de devis avant publication, avec de vrais cas clients anonymisés.

### 4.2 Méta-modèle produit

```mermaid
classDiagram
  direction LR
  LigneProduits "1" --> "*" Produit
  Produit "1" --> "*" VersionProduit
  VersionProduit "1" --> "1" MarcheCible
  VersionProduit "1" --> "*" Formule
  VersionProduit "1" --> "*" TypeObjetRisque
  VersionProduit "1" --> "1" Questionnaire
  VersionProduit "1" --> "*" ExigencePiece
  VersionProduit "1" --> "*" RegleSouscription
  VersionProduit "1" --> "1" ModeleTarifaire
  VersionProduit "1" --> "*" ModeleDocument
  Formule "*" --> "*" Garantie
  Garantie "1" --> "*" Plafond
  Garantie "1" --> "*" Franchise
  Garantie "*" --> "*" Clause
  ModeleTarifaire "1" --> "*" EtapeTarifaire
  EtapeTarifaire "*" --> "*" TableDecision
```

| Concept | Contenu | Exemples |
|---|---|---|
| **Ligne de produits** | Famille, code de branche réglementaire (reporting, fiscalité) | Automobile, Habitation ; demain RC générale, Multirisque professionnelle, Transport |
| **Marché et cible** | Juridiction, entité porteuse (assureur), distributeur délégataire éventuel, segment, sous-cibles, zones, canaux et intermédiaires autorisés, période de commercialisation | Particuliers de Conakry ; taxis-motos membres d'un groupement partenaire ; fonctionnaires |
| **Produit** | Code, nom commercial, description, devises, durées proposées, tacite reconduction ou non, fractionnements autorisés, langues, conditions générales de référence | « Auto Particulier Guinée », annuel ou temporaire 1, 3, 6 mois |
| **Version** | Numéro, statut, journal des changements, visas, date d'effet commerciale, version précédente, politique de migration au renouvellement | v2.0 : nouvelle table RC, nouvelle clause vol |
| **Type d'objet de risque** | Schéma typé (JSON Schema) : attributs, contraintes, listes de valeurs liées aux référentiels | Véhicule, deux-roues, logement, contenu, objet de valeur, conducteur ; demain site, activité, marchandises, chantier |
| **Rôles des parties** | Souscripteur, assuré, propriétaire, conducteur habituel ou occasionnel, bénéficiaire, créancier (véhicule financé), payeur | Souscripteur ≠ propriétaire de la carte grise |
| **Formule** | Ensemble cohérent de garanties incluses, optionnelles ou exclues ; éligibilité ; argumentaire commercial | Tiers, Tiers Plus, Tous Risques ; MRH Essentielle, Confort |
| **Garantie** | Fiche détaillée ci-dessous | RC, vol, incendie, dommages électriques |
| **Plafond** | Montant, nature, mode de calcul | 100 % de la valeur vénale ; 2 M GNF par sinistre pour les accessoires |
| **Franchise** | Montant, nature, conditions, rachat | 10 % du sinistre, minimum 250 000 GNF |
| **Clause** | Texte juridique versionné, variables, règle d'inclusion | Exclusion « conduite sans permis » |
| **Questionnaire** | Questions de besoin et de déclaration du risque, affichage conditionnel, préremplissage | « Le véhicule sert-il au transport de personnes contre rémunération ? » |
| **Exigence de pièce** | Type de pièce, alternatives acceptées, condition, moment, profil de validation par l'IA | CNI ou passeport ; carte grise ; 4 photos si garanties dommages |
| **Règle de souscription** | Expression, type d'effet, message, niveau de délégation | Valeur > seuil : renvoi niveau 2 |
| **Modèle tarifaire** | Pipeline d'étapes, tables de décision, formules, jeux de tests | Voir §4.3 |
| **Frais, taxes, contributions** | Références au pack juridictionnel, catégorie fiscale par garantie | Taxe sur les contrats d'assurance, coût de police |
| **Commissions** | Barèmes par canal, type d'intermédiaire et garantie, plafonds réglementaires | Agent général, courtier |
| **Modèles de documents** | Devis, proposition, conditions particulières, attestation, Carte Brune, quittance, avenant, courriers | Validés par la Direction Juridique |
| **Paramètres de cycle de vie** | Validité du devis, effet différé maximal, rétroactivité, renouvellement, préavis, délai de grâce, suspension, base du prorata | Devis valable 30 jours ; prorata au jour |
| **Paramètres sinistres** | Délais de déclaration, types de sinistres ouvrables par garantie, provisions forfaitaires d'ouverture, pièces sinistres, barèmes de vétusté | Vol : déclaration et plainte sous 48 h ⚠️ |

#### Fiche « garantie »

| Rubrique | Attributs |
|---|---|
| Identification | Code, libellé commercial, libellé contractuel, description |
| Nature | RC, dommages, vol, incendie, bris de glaces, événements naturels et inondation, dommages électriques, assistance, défense et recours, individuelle conducteur, personnes transportées… |
| Objet couvert | Type d'objet de risque et rôle (véhicule, contenu, bâtiment, conducteur, passagers) |
| Événements et exclusions | Périls couverts, clauses d'exclusion liées |
| Base d'indemnisation | Valeur à neuf, valeur vénale, valeur agréée, valeur de remplacement à dire d'expert, coût de réparation, forfait ; table de vétusté |
| Plafonds et franchises | Un ou plusieurs plafonds, sous-plafonds, franchises, options de franchise, rachat |
| Délai de carence et territorialité | Pays couverts, extension CEDEAO via la Carte Brune |
| Caractère | Obligatoire par la loi (RC), obligatoire dans la formule, optionnelle |
| Dépendances et conditions | Requiert ou exclut d'autres garanties ; conditions de garantie (antivol, gardiennage) |
| Éligibilité | Règles propres (âge du véhicule, valeur, zone) |
| Tarification | Composant du modèle tarifaire, prime minimale |
| Fiscalité | Catégorie fiscale (détermine la taxe applicable) |
| Distribution | Taux de commission par canal, dans la limite des plafonds |
| Réassurance | Code de traité, capacité, seuil de facultative |
| Reporting | Code statistique réglementaire |
| Sinistres | Types de sinistres et lignes de préjudice ouvrables, provision forfaitaire d'ouverture, pièces exigées, délai de déclaration |

#### Plafonds et franchises

| | Natures prises en charge | Modes de calcul |
|---|---|---|
| **Plafonds** | Par sinistre, par année d'assurance, par événement, par victime, par objet, sous-plafond, illimité quand la loi l'impose | Montant fixe, pourcentage de la valeur assurée, pourcentage d'un autre plafond, choix dans une liste, formule |
| **Franchises** | Montant fixe, pourcentage du sinistre avec minimum et maximum, pourcentage de la valeur assurée, en jours (immobilisation), kilométrique (assistance au-delà de X km du domicile) | Conditionnelles (conducteur novice, conducteur non désigné, sinistres répétés, zone), options au choix du client avec effet sur la prime, rachat contre surprime |

#### Clauses

- **Types** : définition, garantie, exclusion, condition de garantie, déchéance, obligation de l'assuré, clause particulière, mention légale obligatoire.
- **Contenu** : texte riche avec variables (`{{vehicule.immatriculation}}`, `{{contrat.dateEffet}}`), langue, juridictions, références légales, style « apparent » imposé pour les exclusions et déchéances.
- **Inclusion** : toujours, si telle garantie est souscrite, ou si une condition (expression) est vraie.
- **Gouvernance** : la Direction Juridique est propriétaire de la bibliothèque ; statut brouillon, validée ou obsolète ; une clause validée est versionnée et immuable.

#### Questionnaire de déclaration du risque

- Questions de **besoin** (devoir de conseil) séparées des questions de **déclaration du risque**.
- Types : texte, nombre, montant, date, liste, oui/non, photo, géolocalisation, signature.
- Affichage conditionnel, aides, validations, ordre, regroupement en étapes adaptées au mobile.
- Lien explicite vers un attribut d'objet de risque ou une variable tarifaire : le moteur sait quelles questions influencent le prix.
- **Préremplissage** par la lecture des pièces (source et niveau de confiance affichés, confirmation par l'utilisateur).
- Indicateur « portée contractuelle » : le libellé exact de la question et la réponse sont archivés avec le devis et le contrat.

#### Règles de souscription

| Effet | Comportement | Exemple illustratif |
|---|---|---|
| `EXCLUSION` | Refus, avec message et code | `conducteur.age < 18` |
| `RENVOI` | Arbitrage par un niveau de délégation donné | Valeur du véhicule > 150 M GNF : renvoi niveau 2 |
| `AJUSTEMENT` | Surprime, franchise imposée, plafond réduit | Permis de moins de 2 ans : franchise « conducteur novice » |
| `PIECE` | Pièce supplémentaire exigée | Taxi-moto : carte de membre d'un groupement |
| `AVERTISSEMENT` | Message à l'utilisateur, sans blocage | Véhicule de plus de 10 ans en Tiers Plus |

Chaque règle porte une expression, un code machine stable (lisible par les agents IA), un message en français, une priorité et le niveau de délégation requis.

### 4.3 Moteur de tarification et de règles

```mermaid
flowchart LR
  I["Données du risque<br/>et options"] --> S1["Primes de base<br/>tables"]
  S1 --> S2["Coefficients<br/>usage, zone, conducteur"]
  S2 --> S3["Remises et majorations<br/>bornées"]
  S3 --> S4["Planchers<br/>RC minimum, primes minimales"]
  S4 --> S5["Durée<br/>court terme, prorata"]
  S5 --> S6["Fractionnement"]
  S6 --> S7["Frais<br/>coût de police, Carte Brune"]
  S7 --> S8["Taxes et<br/>contributions"]
  S8 --> S9["Arrondis<br/>par devise"]
  S9 --> O["Prime TTC<br/>et trace détaillée"]
```

| Type d'étape | Rôle | Exemple |
|---|---|---|
| `TABLE` | Recherche dans une table à N dimensions (valeurs exactes, intervalles, défaut) | Prime RC de base selon catégorie d'usage, puissance fiscale et énergie (structure à aligner sur le tarif officiel ⚠️) |
| `FORMULE` | Calcul par expression | `primeDommages = valeurVenale * tauxDommages` |
| `COEFFICIENTS` | Facteurs conditionnels | Zone, usage, âge et ancienneté de permis du conducteur, stationnement, antivol |
| `AJUSTEMENT` | Remises et majorations bornées par la délégation | Remise commerciale, fidélité, multi-contrats, flotte (demain) |
| `PLANCHER` | Minimums réglementaires et commerciaux, appliqués **après** les remises | Tarif minimum RC ; prime minimale par garantie |
| `DUREE` | Coefficients de court terme ou prorata | Table court terme : 1, 3, 6 mois |
| `FRACTIONNEMENT` | Majoration et échéancier | Mensuel, trimestriel, semestriel |
| `FRAIS` | Coût de police (accessoires), frais Carte Brune | Barème du pack juridictionnel |
| `TAXES` | Taxes et contributions par catégorie fiscale | Taux datés du pack juridictionnel ⚠️ |
| `ARRONDI` | Règles par devise, définies par le pack juridictionnel | GNF : total de la quittance arrondi à la centaine, écart porté sur une ligne d'arrondi (décision n°21) ; XOF : règle à fixer au P1 |

**Décisions ✅**

- **Langage d'expression : CEL (Common Expression Language)**, avec son implémentation Java officielle. Il est non Turing-complet, typé, sans effet de bord, compilé et vérifié au moment de la soumission (les erreurs apparaissent pendant la conception, pas pendant la vente), rapide à l'exécution, et facile à produire ou à expliquer par un modèle d'IA. Alternative écartée : DMN/FEEL, plus lourd à embarquer ; un export DMN pourra être ajouté si un partenaire l'exige.
- **Tables de décision** inspirées de DMN (politiques de résultat : première règle, règle unique, somme, priorité), éditées dans une grille de type tableur avec **import et export Excel** : les actuaires gardent leurs habitudes.
- **Calcul par garantie puis agrégation** par formule, par objet et par contrat : prêt pour les contrats multi-objets.
- **Reproductibilité** : chaque devis stocke l'identifiant de version du produit, l'empreinte du modèle tarifaire, la photographie des données d'entrée et le résultat. Un recalcul donne exactement le même montant, ce qui protège en cas d'audit ou de litige.
- **Explicabilité** : la trace (arbre des étapes, valeurs intermédiaires, règles déclenchées) est exposée à l'écran et par l'API (`GET /api/v1/quotes/{id}/premium-breakdown`), avec une explication simple, en français ou en anglais, pour le client.
- **Cotation manuelle** : en cas de renvoi (et demain pour les risques d'entreprise), un souscripteur habilité saisit une prime ou un ajustement, avec justification obligatoire et bornes de délégation.
- **Pas de bonus-malus au P0** (décision n°10) : seule une remise commerciale simple, bornée par la délégation, est appliquée ; aucun relevé d'antécédents n'est demandé. Le moteur pourra intégrer plus tard un historique de sinistralité (étape `COEFFICIENTS`) sans refonte.
- **Performance** : expressions compilées et tables en cache ; objectif inférieur à 150 ms par tarification côté serveur.

**Tests et simulations**

- **Jeux de tests obligatoires** : entrées et primes attendues par garantie, avec tolérance. Tous les produits étant nouveaux (décision n°5), les « devis de référence » sont **générés à partir de la note technique** de l'actuaire (classeur de calcul indépendant de la plateforme, validé par la Direction Technique et l'assureur porteur) : la version configurée doit les retrouver à 100 %.
- **Couverture** : chaque ligne de table et chaque règle doivent être atteintes par au moins un test.
- **Tests de propriétés** : par exemple, la prime ne diminue pas quand la valeur assurée augmente.
- **Non-régression** entre deux versions et **simulation d'impact** sur un échantillon du portefeuille (répartition des écarts de prime, effet sur le chiffre d'affaires) ; au-delà d'un seuil, un commentaire de la Direction Technique est obligatoire pour soumettre.

### 4.4 Cycle de vie d'une version de produit

```mermaid
stateDiagram-v2
  [*] --> DRAFT
  DRAFT --> TECH_REVIEW : revue technique (option)
  TECH_REVIEW --> DRAFT : corrections
  DRAFT --> SUBMITTED : soumission au juridique (DT)
  TECH_REVIEW --> SUBMITTED : visa technique puis soumission
  SUBMITTED --> CHANGES_REQUESTED : corrections demandées (DJ)
  CHANGES_REQUESTED --> SUBMITTED : nouvelle soumission (DT)
  SUBMITTED --> LEGALLY_APPROVED : visa juridique (DJ)
  SUBMITTED --> REJECTED : rejet motivé (DJ)
  LEGALLY_APPROVED --> CARRIER_APPROVED : visa de l’assureur porteur (AP)
  LEGALLY_APPROVED --> CHANGES_REQUESTED : corrections demandées (AP)
  LEGALLY_APPROVED --> SCHEDULED : publication programmée, sans porteur tiers (ADM)
  LEGALLY_APPROVED --> PUBLISHED : publication immédiate, sans porteur tiers (ADM)
  CARRIER_APPROVED --> SCHEDULED : publication programmée (ADM)
  CARRIER_APPROVED --> PUBLISHED : publication immédiate (ADM)
  SCHEDULED --> PUBLISHED : date atteinte
  PUBLISHED --> SUSPENDED : suspension (ADM)
  SUSPENDED --> PUBLISHED : réactivation (ADM)
  PUBLISHED --> RETIRED : retrait, gestion extinctive (ADM)
  SUSPENDED --> RETIRED : retrait (ADM)
  RETIRED --> ARCHIVED : plus aucun contrat actif
  REJECTED --> [*]
  ARCHIVED --> [*]
```

| Transition | Acteur | Préconditions | Effets |
|---|---|---|---|
| Soumettre | Direction Technique | Tous les contrôles automatiques du §4.5 au vert | Version figée en lecture seule, tâche créée pour la Direction Juridique, notification |
| Demander des corrections | Direction Juridique | Au moins un commentaire bloquant | Retour en édition sur une copie, historique des échanges conservé |
| Viser | Direction Juridique | Check-list juridictionnelle complète, toutes les clauses validées, modèles de documents validés | Visa signé (authentification forte), horodaté, rattaché à l'empreinte exacte de la version |
| Viser (assureur porteur) | Utilisateur habilité de l'assureur porteur, quand le produit est porté par un assureur tiers | Visa juridique obtenu ; note technique, résultats des tests et simulation d'impact joints | Visa signé et rattaché à l'empreinte de la version ; une demande de corrections renvoie la version en édition |
| Publier | Administration globale | Visa juridique valide et correspondant à l'empreinte ; visa de l'assureur porteur si le produit est porté par un tiers ; conditions générales publiées ; preuve du dépôt auprès de l'autorité si la juridiction l'exige ⚠️ | Événement `product.version.published`, catalogue mis à jour, version visible des canaux choisis à la date d'effet |
| Suspendre | Administration globale (souvent à la demande de la Direction Technique) | Motif obligatoire | Plus aucun nouveau devis ; politique paramétrable pour les devis déjà émis (honorés ou à re-tarifer) |
| Retirer | Administration globale | Version de remplacement publiée ou fin de commercialisation décidée | Plus d'affaires nouvelles ; les contrats en cours restent gérés ; renouvellement selon la politique de migration |

**Revue juridique outillée** : comparaison visuelle entre versions (garanties, clauses, franchises, tarifs), commentaires ancrés sur les éléments, check-list par juridiction avec preuves, délai de traitement suivi, visa signé.

**Politique de migration au renouvellement** (paramètre de produit) : renouveler sur la version publiée courante avec re-tarification, ou maintenir la version d'origine tant qu'elle n'est pas retirée.

### 4.5 Contrôles automatiques avant soumission

1. Structure complète et valide (schémas, références, aucune garantie orpheline).
2. Chaque garantie a un composant tarifaire, une catégorie fiscale, un code réglementaire de branche et ses clauses.
3. Produits auto et moto : RC présente dans toutes les formules et non retirable.
4. Planchers réglementaires (tarif minimum RC) chargés depuis le pack juridictionnel et effectivement appliqués.
5. Taxes, frais et contributions résolus pour toutes les catégories fiscales utilisées.
6. Modèles de documents présents : devis, proposition, conditions particulières, attestation, quittance, avenant.
7. Mentions légales obligatoires de la juridiction présentes.
8. Questionnaire couvrant toutes les variables tarifaires ; pièces exigées cohérentes avec les règles.
9. Commissions inférieures ou égales aux plafonds de la juridiction ⚠️.
10. Jeux de tests au vert, couverture des tables et règles atteinte.
11. Simulation d'impact effectuée pour toute nouvelle version d'un produit existant.
12. Libellés, clauses et modèles de documents présents dans toutes les langues déclarées du produit (français et anglais au P0, décision n°14).
13. Produit porté par un assureur tiers : assureur porteur et distributeur mentionnés dans tous les modèles de documents, produit couvert par la convention de délégation.

### 4.6 Produits de référence du P0 (Guinée)

Tous les produits sont **nouveaux** (décision n°5) : aucun produit ni tarif existant n'est repris. Le contenu ci-dessous est **indicatif** ; il sera conçu par la Direction Technique avec un actuaire (étude de marché, hypothèses de sinistralité, note technique et tarif), visé par la Direction Juridique puis par l'assureur porteur. Les données de configuration et les devis de référence sont générés à partir de la note technique (§4.3).

#### Auto particulier (véhicules de tourisme, usage promenade et affaires)

| Garantie | Tiers | Tiers Plus | Tous Risques |
|---|---|---|---|
| Responsabilité civile (obligatoire, recours des tiers incendie inclus) | ✔ | ✔ | ✔ |
| Défense et recours | ✔ | ✔ | ✔ |
| Individuelle conducteur | option | ✔ | ✔ |
| Bris de glaces | — | ✔ | ✔ |
| Incendie | — | ✔ | ✔ |
| Vol (total, partiel, accessoires) | — | ✔ | ✔ |
| Dommages tous accidents ou collision | — | — | ✔ |
| Avance sur recours | — | option | ✔ |
| Assistance (dépannage, remorquage) | option | option | ✔ |
| Personnes transportées | option | option | option |
| Extension Carte Brune CEDEAO | option | option | option |

- **Variables tarifaires** : catégorie d'usage, puissance fiscale, énergie, nombre de places, valeur à neuf et valeur vénale, âge du véhicule, zone (Conakry ou intérieur), âge et ancienneté de permis du conducteur, durée (court terme), fractionnement ; pas d'antécédents au P0 (décision n°10).
- **Éligibilité (exemples)** : conducteur majeur avec permis de catégorie B valide ; Tous Risques réservé aux véhicules de moins de N ans avec photos d'état ; vol au-delà d'une valeur seuil conditionné à un antivol.
- **Pièces** : pièce d'identité du souscripteur ; carte grise (ou certificat d'immatriculation provisoire) ; permis du conducteur habituel ; photos du véhicule (quatre faces, tableau de bord, numéro de châssis) pour les formules avec dommages ; certificat de visite technique si la juridiction l'exige ⚠️ ; justificatif de valeur pour Tous Risques.

#### Deux et trois-roues

| Garantie | Usage privé | Livraison | Taxi-moto |
|---|---|---|---|
| Responsabilité civile (obligatoire) | ✔ | ✔ | ✔ |
| Défense et recours | ✔ | ✔ | ✔ |
| Individuelle conducteur | option | ✔ | ✔ |
| Personnes transportées (passager) | option | — | ✔ |
| Vol (avec conditions d'antivol et de stationnement) | option | option | option |
| Incendie | option | option | option |
| Assistance | option | option | option |

- **Variables tarifaires** : catégorie d'usage réglementaire, cylindrée (tranches), zone, âge du conducteur, durée (le mensuel est fréquent), fractionnement.
- **Spécificités** : tarification et règles propres au taxi-moto ; remise de groupe possible avec les groupements de conducteurs.
- **Taxi-moto dont le conducteur n'a pas de permis de catégorie A** (décision n°18) : acceptation avec surprime ou franchise spécifique (règle d'ajustement), contre un **engagement signé de régularisation sous 12 mois**. La plateforme suit l'engagement : relances avant l'échéance, dépôt du permis validé par l'IA documentaire, levée de la surprime ou de la franchise par avenant ; sans régularisation, le contrat n'est pas renouvelé. Les clauses applicables pendant la période de régularisation (exclusion « conduite sans permis », recours éventuel) sont rédigées par la Direction Juridique ⚠️.
- **Pièces** : pièce d'identité, carte grise, permis, photos de l'engin et de la plaque, carte de membre d'un groupement (taxi-moto, si partenariat).

#### Multirisque habitation

| Garantie | Locataire | Propriétaire occupant | Propriétaire non occupant |
|---|---|---|---|
| Incendie, explosion, foudre | ✔ (contenu) | ✔ | ✔ (bâtiment) |
| Dégâts des eaux | ✔ | ✔ | ✔ |
| Dommages électriques | ✔ | ✔ | option |
| Vol et vandalisme (avec conditions de protection) | option | option | — |
| Bris de glaces | option | option | option |
| RC vie privée | ✔ | ✔ | — |
| Risques locatifs et recours des voisins et des tiers | ✔ | — | — |
| RC propriétaire d'immeuble | — | ✔ | ✔ |
| Inondation et événements naturels (avec zonage) | option | option | option |
| Objets de valeur (avec inventaire) | option | option | — |
| Assistance habitation | option | option | — |
| Défense et recours | ✔ | ✔ | ✔ |

- **Variables tarifaires** : statut de l'occupant, type de logement et matériaux (dur, semi-dur), toiture, nombre de pièces ou surface, capitaux (contenu déclaré ou forfait par pièce, bâtiment), zone et exposition aux inondations, protections (gardiennage, grilles, extincteur).
- **Pièces** : pièce d'identité ; justificatif d'occupation (bail, titre foncier, facture d'électricité ou d'eau récente, attestation de résidence ⚠️) ; photos de la façade et des pièces principales ; factures ou photos des objets de valeur.

### 4.7 Copilote IA pour la conception et la revue

| Pour | Assistance | Garde-fou |
|---|---|---|
| Direction Technique | Import d'une fiche produit existante (Word, PDF) en brouillon de méta-modèle ; détection d'incohérences (garantie sans tarif, franchise supérieure au plafond) ; génération de jeux de tests ; explication d'un écart de tarif | Tout reste un brouillon soumis aux contrôles et à la revue humaine |
| Direction Juridique | Repérage de contradictions entre garanties et exclusions, de clauses manquantes par rapport à la check-list, de formulations peu lisibles ; résumé des différences entre versions ; recherche sémantique dans la bibliothèque de clauses | Aucune validation automatique : le visa reste un acte humain signé |

Toutes les suggestions sont tracées (qui a accepté quoi). Cette assistance est **P1** ; le P0 livre l'outillage sans IA.

### 4.8 Écrans clés du Product Studio

1. Catalogue et tableau de bord (statuts, tâches en attente, produits en fin de commercialisation).
2. Éditeur de produit : arborescence formules, garanties, plafonds, franchises, avec indicateurs de complétude.
3. Bibliothèque de clauses : éditeur riche, variables, aperçu dans le document final.
4. Éditeur de questionnaire : glisser-déposer, conditions, aperçu mobile.
5. Éditeur de tables tarifaires (grille de type tableur, import et export Excel) et éditeur de règles (expressions avec autocomplétion et tests en ligne).
6. Simulateur de devis et résultats de tests ; simulation d'impact sur le portefeuille.
7. Comparaison de versions ; revue juridique (commentaires, check-list, visa) ; visa de l'assureur porteur.
8. Publication : programmation, canaux, réseaux, vérifications préalables.

---

## 5. Souscription, devis et contrat (concept 2)

### 5.1 Parcours de bout en bout

Cas illustré : un courtier prépare le dossier et le transmet à un agent souscripteur qui contractualise. Quand l'agent travaille seul, l'étape de transmission disparaît.

```mermaid
sequenceDiagram
  autonumber
  actor CL as Client
  actor CO as Courtier
  actor AG as Agent souscripteur
  participant PF as Plateforme
  participant IA as IA documentaire
  participant MM as Mobile money
  CO->>PF: Rechercher ou créer le client
  CO->>PF: Analyse du besoin, choix du produit et de la formule
  CO->>PF: Déclaration du risque (préremplie par lecture des pièces)
  CL->>PF: Envoi des pièces par lien ou WhatsApp
  PF->>IA: Validation automatique des pièces
  IA-->>PF: Pièces validées, ou consignes de reprise
  PF-->>CO: Tarif détaillé et devis PDF
  CO->>CL: Présentation et explication du devis
  CL->>PF: Acceptation par code OTP et remise des documents précontractuels
  CO->>PF: Transmission du dossier à un agent
  PF-->>AG: Tâche « dossier prêt à émettre »
  AG->>PF: Contrôle final et demande de paiement
  PF->>MM: Demande de paiement sur le téléphone du client
  CL->>MM: Confirmation du paiement
  MM-->>PF: Paiement confirmé (notification signée)
  PF->>PF: Prise d’effet de la garantie
  AG->>PF: Émission du contrat
  PF-->>CL: Conditions particulières, attestation à QR code, quittance
  PF-->>CO: Statut « émis » et commission
```

| # | Étape | Ce que fait l'utilisateur | Ce que fait la plateforme |
|---|---|---|---|
| 1 | Identifier le client | Recherche par téléphone, numéro de pièce ou nom ; création d'une personne physique ou morale | Recherche approximative et phonétique, alerte de doublon, consentements (données, communications, traitement automatisé des pièces), niveau de KYC requis par le produit |
| 2 | Analyser le besoin | Questionnaire de besoin | Liste des produits et formules éligibles, recommandation tracée (devoir de conseil), mandat du courtier archivé |
| 3 | Déclarer le risque | Formulaire dynamique adapté au mobile | Formulaire généré depuis la version de produit ; préremplissage à partir des pièces ; validations en temps réel |
| 4 | Collecter les pièces | Photo guidée, import, ou lien envoyé au client | Liste calculée par les règles du produit ; contrôle de qualité sur l'appareil ; validation par l'IA en arrière-plan ; statut et consignes en temps réel |
| 5 | Tarifer | Choix de formule, d'options, de franchises, de fractionnement, remise éventuelle | Calcul à chaque modification, comparaison des formules côte à côte, trace détaillée, remise bornée par la délégation |
| 6 | Appliquer les règles | — | Accepté ; renvoi vers un niveau habilité (tâche avec délai) ; refus motivé |
| 7 | Émettre le devis | Envoi au client | Numéro, date de validité, PDF, lien de consultation, QR code ; envoi WhatsApp, SMS ou e-mail ; révisions numérotées |
| 8 | Recueillir l'acceptation | Le client accepte | Remise des documents précontractuels, consentement par code à usage unique ou signature, chaque étape enregistrée dans le dossier de preuve |
| 9 | Transmettre (courtier) | Choix de l'agent ou routage automatique | Dossier complet transmis, tâche chez l'agent, suivi des délais |
| 10 | Encaisser | Demande de paiement ou encaissement en caisse | Demande mobile money sur le compte de l'assureur (ou du distributeur s'il agrège), reçu de caisse, virement, chèque, carte bancaire, prélèvement ; confirmation et rapprochement automatiques |
| 11 | Émettre le contrat | Validation finale | Numéro de police, conditions particulières, signatures, attestation, Carte Brune, quittance, envoi au client |
| 12 | Mettre en gestion | — | Portefeuille, échéancier, renouvellement programmé, commissions, écritures comptables, cessions en réassurance, registres externes, garanties ouvertes aux sinistres |

**Parcours express RC** (auto et moto) : questions minimales, trois pièces, paiement, attestation. Objectif : moins de 5 minutes pour un agent entraîné.

**Souscription en ligne par le client** (décision n°13, lot 2) : le même parcours, sans intermédiaire, dans l'espace client. Seuls les produits et formules ouverts au canal direct par leur version sont proposés ; le client s'identifie par code à usage unique, envoie ses pièces (validées par l'IA), paie en ligne, signe et reçoit immédiatement ses documents. Un dossier qui sort des règles (renvoi, pièce douteuse) est confié à un agent souscripteur. Démarrage par le parcours express RC auto et moto, puis la MRH.

### 5.2 Cycle de vie du devis

```mermaid
stateDiagram-v2
  [*] --> DRAFT
  DRAFT --> PRICED : tarification
  PRICED --> DRAFT : modification du risque
  PRICED --> REFERRED : règle de renvoi
  REFERRED --> PRICED : accord, avec ajustements éventuels
  REFERRED --> DECLINED : refus
  PRICED --> DECLINED : règle d’exclusion
  PRICED --> ISSUED : émission du devis
  ISSUED --> SUPERSEDED : révision
  ISSUED --> ACCEPTED : consentement du client
  ISSUED --> EXPIRED : fin de validité
  ACCEPTED --> TRANSFERRED : transmission courtier vers agent
  TRANSFERRED --> TRANSFERRED : complément demandé puis fourni
  TRANSFERRED --> READY_TO_BIND : prise en charge par l’agent
  TRANSFERRED --> DECLINED : refus motivé de l’agent
  ACCEPTED --> READY_TO_BIND : pièces validées et contrôles au vert
  ACCEPTED --> EXPIRED : fin de validité
  READY_TO_BIND --> CONVERTED : émission du contrat
  DRAFT --> CANCELLED : abandon
  PRICED --> CANCELLED : abandon
  ISSUED --> CANCELLED : refus du client
  CONVERTED --> [*]
```

**Règles de gestion**

- Un devis émis **fige** la version de produit, les données du risque, le prix, les taxes et la date de validité. Toute modification ultérieure crée une **révision** ; l'ancienne passe à `SUPERSEDED`.
- Expiration automatique à la date de validité, relance du client trois jours avant (paramétrable).
- **Reprendre un devis** : tout utilisateur habilité (créateur, agent destinataire, superviseur) peut reprendre un devis existant ; verrouillage optimiste (pas d'écrasement silencieux) et historique complet de qui a fait quoi.
- Si la version de produit a été retirée ou si le prix n'est plus garanti, la reprise impose une re-tarification (règle paramétrable).
- La conversion en contrat est **idempotente** : un devis donne au plus un contrat, même si l'action est rejouée.
- Les pièces requises « avant devis » ou « avant émission » sont définies par le produit : on peut donner un prix tout de suite et exiger les pièces seulement avant la contractualisation.

### 5.3 Transmission du courtier vers l'agent

| Élément | Règle |
|---|---|
| Contenu du dossier | Devis accepté, déclaration signée, pièces et statut de validation, mandat, commentaires, preuve de paiement si le courtier a encaissé (mandat d'encaissement) |
| Choix du destinataire | Agent ou délégataire de la convention du courtier, routage automatique (zone, produit, charge) ou corbeille d'agence |
| Statuts visibles par le courtier | Transmis, pris en charge, complément demandé, émis, refusé (avec motif) |
| Délais | Prise en charge sous **72 heures** (décision n°20) : relance à mi-délai, escalade au superviseur à l'échéance |
| Rémunération | Commission du courtier ; éventuels frais de gestion de l'agent émetteur selon la convention |
| Responsabilités tracées | Devoir de conseil : courtier ; décision de souscription : agent ou assureur |

### 5.4 Paiement et prise d'effet

- **Demande de paiement** : montant, devise, payeur, moyen, référence unique, expiration. États : créée, en attente (client notifié), confirmée, échouée, expirée, annulée. Remboursements par le même canal quand c'est possible.
- **Prise d'effet** : règle du pack juridictionnel. Dans la zone CIMA, la garantie commence au plus tôt à l'horodatage du paiement confirmé ; aucune attestation n'est délivrée avant. Les délais dérogatoires (jusqu'à 60 jours pour certains risques) sont des paramètres par produit et segment. La règle guinéenne est à confirmer ⚠️.
- **Mobile money** : intégration de l'API marchande de l'opérateur ou d'un agrégateur, notifications signées, interrogation de statut en secours, rapprochement quotidien automatique, traitement des paiements orphelins ou en double.
- **Comptes marchands** (décision n°8) : chaque paiement est dirigé vers le compte de l'assureur qui porte le risque, ou vers le compte du distributeur quand il agrège les encaissements de plusieurs assureurs ; dans ce cas, la plateforme calcule les reversements dus à chaque assureur, produit les bordereaux et suit les délais de la convention. Le paiement au distributeur ou à un courtier mandaté vaut-il paiement à l'assureur pour la prise d'effet ? À confirmer ⚠️.
- **Autres moyens** (décision n°19), tous au lot 1 : virement et chèque (rapprochement sur relevés bancaires ; pour le chèque, prise d'effet à réception ou à encaissement selon le pack ⚠️, traitement des impayés) ; carte bancaire par un prestataire de paiement (authentification 3-D Secure, aucune donnée de carte conservée par la plateforme) ; prélèvement sur compte bancaire ou portefeuille mobile pour les échéanciers ; autres portefeuilles mobiles.
- **Caisse agence** : session de caisse par agent, reçus numérotés, plafond d'encaissement, clôture journalière avec écarts justifiés, dépôt bancaire, validation par le superviseur.
- **Garde-fous** : aucun marquage manuel « payé » sans preuve et double validation ; toute anomalie de rapprochement crée une tâche Finance.

### 5.5 Émission, documents et preuves

| Document | Contenu | Signature |
|---|---|---|
| Proposition / déclaration du risque | Questions et réponses exactes, version du questionnaire | Client (code à usage unique ou signature) |
| Conditions particulières | Parties, objets, formule, garanties, plafonds, franchises, clauses incluses, prime détaillée | Assureur (cachet électronique) et client |
| Conditions générales | Version liée au produit | Remise tracée |
| Attestation d'assurance | Format réglementaire, numéro, QR code de vérification | Cachet électronique |
| Carte Brune (si option) | Selon le bureau national | Selon le bureau national |
| Quittance, reçu, échéancier | Montants détaillés : prime nette, accessoires, taxes, contributions | Cachet électronique |

- **Niveau de signature (P0)** : signature électronique simple par code à usage unique (SMS ou WhatsApp), complétée par un **dossier de preuve** : empreinte SHA-256 de chaque PDF, horodatage, identité vérifiée, appareil, adresse IP, géolocalisation si consentie, et cachet électronique de l'assureur (certificat X.509, format PAdES). Les documents sont produits au format PDF/A pour l'archivage.
- **P1** (décision n°11) : signature qualifiée via un prestataire de services de confiance reconnu localement ⚠️.
- **Langues et marques** : documents produits en français et en anglais (décision n°14) ; en cas de divergence, la version française fait foi ⚠️. Chaque document mentionne l'assureur porteur et l'intermédiaire, et porte la marque du locataire : SkyRocket, ou SkyRocket et l'assureur client dans l'offre SaaS (décision n°16).
- **Repli papier** : impression, signature manuscrite, numérisation ; l'IA vérifie la présence des signatures.
- Le dossier de preuve est conservé dans un stockage non modifiable (verrouillage d'objets) et répond aux exigences de traçabilité du règlement CIMA sur la vente numérique.

### 5.6 Cycle de vie du contrat

```mermaid
stateDiagram-v2
  [*] --> PENDING_PAYMENT : émission
  PENDING_PAYMENT --> IN_FORCE : paiement confirmé, prise d’effet
  PENDING_PAYMENT --> VOID : délai de paiement dépassé
  IN_FORCE --> IN_FORCE : avenant ou renouvellement payé
  IN_FORCE --> SUSPENDED : échéance impayée ou immobilisation
  SUSPENDED --> IN_FORCE : régularisation, remise en vigueur
  SUSPENDED --> CANCELLED : résiliation
  IN_FORCE --> CANCELLED : résiliation motivée
  IN_FORCE --> EXPIRED : terme atteint sans renouvellement
  IN_FORCE --> VOID : nullité
  CANCELLED --> [*]
  EXPIRED --> [*]
  VOID --> [*]
```

Le contrat est géré comme une **suite de transactions immuables**. Chaque transaction porte une date d'effet et une date d'enregistrement, produit une nouvelle version du contrat (modèle bi-temporel, voir §10), calcule son impact financier au prorata, génère ses documents et publie un événement.

| Transaction | Exemples | Impact |
|---|---|---|
| Affaire nouvelle | Émission depuis un devis | Quittance initiale, attestation |
| Avenant | Changement de véhicule, d'adresse, de conducteur ; ajout ou retrait de garantie ; changement de formule ou de capital ; demain incorporation ou retrait d'un véhicule de flotte | Prime complémentaire ou ristourne, nouvelles conditions particulières, nouvelle attestation si nécessaire |
| Suspension / remise en vigueur | Véhicule immobilisé, échéance impayée | Garantie suspendue puis rétablie, report éventuel de l'échéance |
| Renouvellement | Échéance annuelle ou nouveau terme court | Nouvelle période, nouvelle quittance, remise commerciale revue |
| Résiliation | À l'échéance, pour non-paiement, vente du véhicule, après sinistre, à la demande de l'assuré, pour aggravation refusée, décès | Ristourne éventuelle, courrier, révocation de l'attestation |
| Annulation | Erreur d'émission avant effet, nullité | Annulation des écritures et des documents |
| Duplicata | Attestation ou conditions particulières perdues | Nouveau document, traçabilité |

Les **avenants et résiliations** proposent toujours un mode **simulation** (impact financier et documents en aperçu, sans effet) avant validation.

### 5.7 Renouvellements et relances

- Génération d'une **proposition de renouvellement** N jours avant l'échéance (paramètre de produit) : re-tarification selon la politique de migration de version, revue de la remise commerciale (pas de bonus-malus au P0), contrôle des pièces expirées (permis, visite technique) et des engagements de régularisation échus (taxi-moto sans permis de catégorie A).
- **Relances** multicanal (WhatsApp, SMS, appel de l'agent) à J-30, J-7, J-1 et J+1 (paramétrables), avec lien de paiement.
- **Contrat à tacite reconduction** : la quittance de renouvellement est émise ; sans paiement, la procédure de non-paiement du pack juridictionnel s'applique (mise en demeure, suspension, résiliation) ⚠️.
- **Contrat temporaire** (court terme) : pas de reconduction automatique ; le paiement du nouveau terme crée la nouvelle période ; sinon le contrat passe à `EXPIRED` et la garantie cesse.
- Portefeuille « à renouveler » par agent avec priorités (valeur, risque de départ).

### 5.8 Quittancement, encaissements et commissions

- **Quittance** : avis de prime (prime nette par garantie, accessoires, taxes, contributions). États : émise, partiellement payée, payée, annulée, remboursée. Lettrage des paiements sur les quittances.
- **Moyens de paiement** (décision n°19) : Orange Money, espèces en agence, virement, chèque, carte bancaire, prélèvement et autres portefeuilles mobiles de Guinée (lot 1) ; Wave, Orange Money, MTN, Moov et autres au Sénégal et en Côte d'Ivoire (P1).
- **Comptes des intermédiaires** : réservés aux courtiers titulaires d'un mandat d'encaissement (décision n°9) : primes encaissées pour le compte de l'assureur, bordereaux de reversement, délais, relevés, compensation éventuelle avec les commissions selon la convention, plafond d'encours et blocage des encaissements en cas de retard ; garantie financière éventuelle ⚠️.
- **Reversements à l'assureur porteur** : primes encaissées par SkyRocket (agrégation) ou par les courtiers mandatés, nettes des commissions et frais de gestion prévus par la convention ; bordereaux de primes et de sinistres à la fréquence convenue ; rapprochement et suivi des retards.
- **Commissions** : calculées à l'émission, acquises selon la règle de la convention (à l'émission ou à l'encaissement), reprises en cas d'annulation, bordereaux mensuels.
- **Comptabilité** : schéma de comptabilisation paramétrable (primes émises, taxes collectées, commissions, encaissements, reversements, sinistres) ; écritures envoyées par API à la comptabilité de SkyRocket (Odoo, plan SYSCOHADA révisé, §8.10) dès le lot 1 ; fichiers d'écritures et bordereaux transmis à l'assureur porteur (décision n°17). La comptabilité générale est tenue dans Odoo, pas dans la plateforme.
- **Devises** : montants toujours accompagnés de leur devise ; taux de change datés pour le reporting.
- **Arrondi** (décision n°21) : en GNF, le total de chaque quittance (affaire nouvelle, avenant, ristourne, échéance) est arrondi à la centaine ; les lignes restent au franc près et l'écart figure sur une ligne d'arrondi distincte, hors assiette des taxes. Le mode d'arrondi et le traitement comptable de l'écart sont à valider par la Finance ⚠️.

### 5.9 Attestations et Carte Brune

- **Attestation numérique** : PDF et QR code renvoyant vers une URL de vérification signée. La page publique affiche uniquement le strict nécessaire (valide, expirée ou annulée, plaque, période, assureur) ; révocation immédiate en cas d'annulation ou de résiliation.
- **Attestations papier sécurisées et prénumérotées** (décision n°7) : réception de lots numérotés, affectation aux agences et aux agents, consommation à l'émission (numéro saisi ou scanné), annulation et destruction avec procès-verbal, inventaires, alertes de rupture, rapprochement entre émissions et consommations pour détecter les attestations sans contrat. Quand la plateforme imprime l'attestation papier, elle y ajoute le QR code de vérification.
- **Intégrations** : plateforme nationale de l'attestation automobile (Guinée : raccordement décidé, décision n°7, existence, calendrier et API à confirmer ⚠️ ; Côte d'Ivoire : plateforme de l'ASA-CI ; Sénégal à confirmer ⚠️) et bureau national de la Carte Brune (version numérique annoncée pour janvier 2027), chacun derrière un adaptateur dédié. Tant que la plateforme guinéenne n'expose pas d'API, les attestations émises sont mises en file d'attente pour une transmission ultérieure.

### 5.10 Réclamations

Exigées par le règlement CIMA sur la vente numérique et utiles partout : enregistrement multicanal (dont l'espace client), accusé de réception, délai interne de traitement de **96 heures** (décision n°20, sous réserve de délais réglementaires plus courts ⚠️), escalade, motifs normalisés, lien avec le contrat ou le sinistre, statistiques. Pilotage par la Direction Juridique ou la qualité. P0 : registre et circuit simple.

### 5.11 Notifications au client

| Événement | Message (WhatsApp, SMS ou e-mail selon les préférences) |
|---|---|
| Devis émis | Lien vers le devis, validité, contact de l'intermédiaire |
| Pièce rejetée | Motif simple et consigne de reprise, lien de dépôt |
| Paiement demandé ou confirmé | Montant, référence, reçu |
| Contrat émis | Conditions particulières, attestation, quittance |
| Échéance proche | Montant du renouvellement, lien de paiement |
| Engagement de régularisation à échéance | Rappel de l'engagement (permis de catégorie A), lien de dépôt du permis |
| Sinistre enregistré | Numéro de dossier, prochaines étapes, pièces attendues |
| Offre ou règlement de sinistre | Montant, moyen de paiement, acceptation |

Modèles versionnés, en français et en anglais selon la langue choisie par le client, validés par la Direction Juridique quand ils ont une portée contractuelle ; accusés de réception et de lecture conservés quand le canal les fournit.

### 5.12 Écrans clés

- **Souscription** : tableau de bord de l'intermédiaire (devis en cours, à relancer, transmis, renvois), fiche client, assistant de souscription en étapes, comparateur de formules, capture des pièces, récapitulatif avant acceptation, suivi du paiement, corbeille des dossiers transmis.
- **Gestion** : fiche contrat (versions, transactions, documents, quittances, sinistres), assistant d'avenant avec simulation, renouvellements, caisse, stock d'attestations, commissions.
- **Espace client** (décision n°13) : contrats, attestations, quittances et paiements, déclaration et suivi des sinistres, dépôt de pièces, réclamations ; souscription en ligne au lot 2 ; aux couleurs du locataire, en français ou en anglais.

---

## 6. Gestion des sinistres

### 6.1 Déclaration (premier avis)

- **Canaux** : agent ou courtier (back-office), client par l'espace client, un lien sécurisé ou WhatsApp (assistant conversationnel au P1), centre d'appels, agent IA via l'outil MCP de déclaration.
- **Informations** : contrat (recherche par numéro, plaque ou téléphone), date, heure et lieu (GPS), circonstances (texte ou message vocal transcrit), nature (collision, vol, incendie, bris de glace, dégât des eaux, inondation, corporel…), tiers impliqués (véhicule, assureur, Carte Brune), victimes, référence du procès-verbal de police ou de gendarmerie, constat amiable s'il existe, photos et vidéos, témoins.

### 6.2 Vérification automatique de garantie

Dès la déclaration, la plateforme répond de façon expliquée :

1. Le contrat était-il **en vigueur à la date du sinistre** (lecture bi-temporelle) ?
2. La prime était-elle **payée avant** l'heure du sinistre (horodatage du paiement) ?
3. La garantie concernée est-elle souscrite ? Quels plafonds et franchises s'appliquent ?
4. Une exclusion est-elle probable (conducteur sans permis valide, usage non déclaré) ?
5. Le délai de déclaration est-il respecté ?
6. Le sinistre survient-il très peu de temps après la prise d'effet (**sinistre précoce**, alerte de fraude) ?

### 6.3 Cycle de vie du sinistre

```mermaid
stateDiagram-v2
  [*] --> DECLARED
  DECLARED --> COVERAGE_REVIEW : vérification automatique
  COVERAGE_REVIEW --> OPEN : garantie acquise
  COVERAGE_REVIEW --> REJECTED : refus motivé
  OPEN --> EXPERTISE : mission confiée à un expert
  EXPERTISE --> EVALUATED : rapport reçu
  OPEN --> EVALUATED : évaluation directe (circuit rapide)
  EVALUATED --> OFFER_MADE : offre au bénéficiaire
  OFFER_MADE --> SETTLED : acceptation et paiement
  OFFER_MADE --> LITIGATION : contestation
  LITIGATION --> SETTLED : décision ou transaction
  SETTLED --> RECOVERY : recours contre un tiers
  RECOVERY --> CLOSED : recours soldé
  SETTLED --> CLOSED : clôture
  REJECTED --> CLOSED : clôture
  CLOSED --> REOPENED : élément nouveau
  REOPENED --> OPEN : reprise de l’instruction
  CLOSED --> [*]
```

### 6.4 Structure d'un dossier

| Élément | Contenu |
|---|---|
| Sinistre | Contrat et version applicable, événement, circonstances, statut, gestionnaire, indicateurs de fraude |
| Lignes de préjudice | Une par garantie et par victime ou bien : dommages au véhicule assuré, dommages matériels d'un tiers, préjudice corporel d'une victime… |
| Provisions | Ouverture au forfait par type de ligne, révisions motivées, historique complet (base des provisions pour sinistres à payer) |
| Règlements | Bénéficiaires (assuré, tiers, garage, expert, hôpital, avocat), moyen de paiement (mobile money, virement, chèque), quittance d'indemnité ou subrogative |
| Recours et récupérations | Contre le tiers responsable ou son assureur, entre bureaux Carte Brune ; épave et sauvetage |
| Documents et échanges | Pièces, rapports, courriers, messages |
| Tâches et échéances légales | Délais d'offre, relances, rendez-vous d'expertise |

L'**événement** (par exemple une inondation à Conakry) regroupe plusieurs sinistres pour la réassurance et le pilotage.

### 6.5 Expertise et prestataires

Experts agréés (missions, délais, rapports extraits automatiquement), garages partenaires (devis, factures, suivi de réparation), dépanneurs, médecins-conseils, avocats. P0 : échanges par lien sécurisé ; P1 : portail prestataires.

### 6.6 Indemnisation

- **Dommages matériels** : coût de réparation (devis ou facture), moins franchise et vétusté (barème du produit). Véhicule économiquement irréparable : valeur de remplacement à dire d'expert, moins épave et franchise.
- **Habitation** : valeur à neuf ou vétusté selon le contrat ; règle proportionnelle en cas de sous-assurance ⚠️.
- **Corporel automobile** (décision n°12, confirmée le 18 décembre 2026) : dès le lot 1, ouverture, provision, suivi des échéances, gestion simple des offres et **calculateur paramétrable** (postes de préjudice, barèmes, tables de capitalisation des rentes, plafonds, délais d'offre), alimenté par les règles du régime guinéen ⚠️ ; au P1, paramètres du Livre II du Code CIMA pour le Sénégal et la Côte d'Ivoire (frais, incapacités temporaire et permanente, souffrances endurées, préjudice esthétique, préjudice économique, préjudice moral des ayants droit…, tables de conversion des rentes, délais légaux d'offre).
- **Avant paiement** : quittance d'indemnité ou subrogative signée électroniquement, contrôle du bénéficiaire.

### 6.7 Délégations et contrôles

- Plafonds de provision et de règlement par niveau de gestionnaire ; au-delà, validation par le niveau supérieur puis par un comité.
- Double validation des paiements au-delà d'un seuil ; la personne qui crée un bénéficiaire ne valide pas le paiement.
- Détection des factures en double, contrôle des bénéficiaires (identité, listes de sanctions pour les montants élevés).
- **Gestion déléguée** : au-delà de la délégation de gestion accordée par l'assureur porteur, son accord est demandé par une tâche dédiée ; les bordereaux de sinistres (dossiers ouverts, provisions, règlements, recours) lui sont transmis à la fréquence prévue par la convention.

### 6.8 IA et lutte contre la fraude

| Usage | Phase | Principe |
|---|---|---|
| Lecture des pièces sinistres (procès-verbal, devis, factures, rapports d'expertise, certificats) | P0 | Même pipeline que la souscription (§7) |
| Tri et orientation des dossiers (complexité, montant estimé, risque de fraude) | P0 (règles), P1 (modèle) | Circuit rapide pour les cas simples, par exemple bris de glace sous un seuil chez un réparateur partenaire |
| Score de fraude explicable | P0 (règles), P2 (modèle) | Sinistre précoce, déclaration tardive, incohérence entre la localisation ou l'horodatage des photos et la déclaration, photos réutilisées (empreinte perceptuelle), mêmes garages, témoins ou experts récurrents |
| Estimation préliminaire des dommages par photos | P1 | Indicative, jamais seule base de décision |
| Rédaction assistée des courriers (offre, refus motivé) | P1 | Toujours relue et validée par le gestionnaire |
| Déclaration conversationnelle sur WhatsApp | P1 | Crée un dossier structuré et demande les pièces manquantes |

### 6.9 Indicateurs

Délai moyen de règlement, part des dossiers traités en circuit rapide, ratio sinistres/primes par produit, canal et zone, fréquence et coût moyen, provisions pour sinistres à payer, taux de recours, fraude détectée et évitée, satisfaction après règlement.

### 6.10 Écrans clés

Corbeille du gestionnaire (priorités, échéances légales, alertes), déclaration guidée, fiche sinistre (lignes, provisions, règlements, recours, documents, chronologie), mission d'expertise, validation des paiements, tableau de bord sinistres.

---

## 7. Intelligence documentaire et agents IA

### 7.1 Objectifs et principes

**Objectifs** (à calibrer pendant le pilote) :

| Indicateur | Pilote | 6 mois après la mise en production |
|---|---|---|
| Pièces décidées automatiquement (validées ou rejetées) sans intervention humaine | ≥ 60 % | ≥ 80 % |
| Délai de décision par pièce (95e centile, hors capture) | < 90 s | < 60 s |
| Fausses acceptations, mesurées par audit d'échantillonnage (indicateur critique) | < 1 % | < 0,5 % |
| Faux rejets | < 10 % | < 5 % |

**Principes**

1. **Le modèle lit, les règles décident.** L'IA extrait, compare et signale ; l'acceptation repose sur des contrôles déterministes, des seuils calibrés et une politique versionnée.
2. **Humain par exception**, plus un **audit par échantillonnage** (2 à 5 % des acceptations automatiques revues a posteriori) qui mesure en continu le taux d'erreur réel.
3. **Explicabilité** : chaque décision liste les contrôles passés et échoués avec les zones de l'image concernées.
4. **Remédiation immédiate** : un rejet produit une consigne actionnable (« photo floue, reprenez-la sans reflet », « pièce expirée le 12/03/2026 », « le nom ne correspond pas à la carte grise ») pour une reprise dans la minute.
5. **Confidentialité** : minimisation, chiffrement, rétention limitée, fournisseurs sous contrat, conformité des transferts hors du pays ([§7.9](#79-fournisseur-de-modèles-confidentialité-et-coûts)).
6. **Résistance à l'injection** : le contenu d'un document est une donnée, jamais une instruction. L'étape d'extraction n'a accès à aucun outil, sa sortie est contrainte par un schéma, et ce sont les contrôles déterministes qui décident.
7. **Indépendance** : modèles derrière des ports ; modèles, prompts, schémas et seuils versionnés et évalués avant tout changement.

### 7.2 Catalogue des pièces

| Pièce | Usage | Champs extraits | Contrôles clés |
|---|---|---|---|
| CNI guinéenne (nouvelle biométrique et anciennes générations) ⚠️ | Identité | Nom, prénoms, date et lieu de naissance, sexe, numéro, numéro d'identification s'il figure, dates de délivrance et d'expiration, photo | Validité à la date de souscription, format du numéro, zone MRZ si présente, cohérence recto/verso, âge |
| Passeport (zone MRZ normalisée OACI) | Identité | Idem + nationalité | Chiffres de contrôle MRZ, expiration, cohérence zone visuelle / MRZ |
| Carte d'électeur, carte consulaire, titre de séjour | Identité (si acceptée ⚠️) | Selon le document | Selon le pack juridictionnel |
| CNI CEDEAO (Sénégal), CNI ivoirienne | Identité (P1) | Idem | MRZ, numéro national |
| Permis de conduire (anciens et nouveaux formats) | Conducteur | Numéro, catégories et dates par catégorie, titulaire | Catégorie compatible avec le véhicule (A, B…), validité, ancienneté (variable tarifaire), âge |
| Carte grise / certificat d'immatriculation | Véhicule | Immatriculation, numéro de châssis (VIN), marque, type, genre, énergie, puissance fiscale, places, poids, date de première mise en circulation, propriétaire | Format de plaque du pays, structure du VIN, cohérence avec les photos et la déclaration (puissance fiscale sous-déclarée = alerte), propriétaire vs souscripteur |
| Certificat de visite technique | Véhicule | Numéro, plaque, validité | Validité (exigée à la souscription en Côte d'Ivoire ⚠️) |
| Photos du véhicule (4 faces, tableau de bord, numéro de châssis gravé) | État du risque | Plaque lue, genre et couleur, dommages préexistants, kilométrage | Plaque = carte grise ; photo prise en direct (métadonnées, pas une photo d'écran) ; localisation et horodatage cohérents |
| Photos du logement | MRH | Type de construction, toiture, protections visibles | Cohérence avec la déclaration |
| Justificatif d'occupation (bail, titre foncier, facture d'électricité ou d'eau, attestation de résidence) | MRH | Nom, adresse, date | Nom cohérent, ancienneté maximale (par exemple 3 mois pour une facture) |
| Facture d'achat, inventaire d'objets de valeur | Valeur assurée | Montant, date, vendeur, désignation | Cohérence avec les capitaux déclarés |
| Relevé d'antécédents ou attestation de non-sinistralité (non utilisé au P0, décision n°10) | Réduction (P1 et au-delà) | Assureur, période, sinistres | Cohérence, authenticité |
| Pièces sinistres : procès-verbal, constat amiable, récépissé de plainte, devis et factures, rapport d'expertise, certificat médical, rapport des pompiers | Sinistres | Selon le document | Dates cohérentes avec la déclaration, montants, doublons de factures |
| Selfie avec preuve de vie (optionnel, P1, fournisseur spécialisé) | Identité | Correspondance faciale, score de vivacité | Seuils du fournisseur, consentement explicite |

### 7.3 Chaîne de traitement

```mermaid
flowchart TD
  U["Capture guidée<br/>PWA, WhatsApp ou lien"] --> I["Ingestion<br/>antivirus, normalisation, empreintes"]
  I --> Q{"Qualité suffisante ?"}
  Q -- non --> R1["Rejet immédiat<br/>et consigne de reprise"]
  Q -- oui --> C["Classification<br/>type, pays, recto ou verso"]
  C --> E["Extraction<br/>modèle multimodal, MRZ, QR, OCR"]
  E --> N["Normalisation<br/>dates, noms, plaques"]
  N --> V["Contrôles unitaires<br/>format, validité, chiffres de contrôle"]
  V --> X["Cohérence du dossier<br/>identité, véhicule, adresse"]
  X --> F["Authenticité et fraude<br/>falsification, doublons, réutilisation"]
  F --> P{"Politique de décision<br/>seuils versionnés"}
  P -- valide --> OK["VALIDÉ automatiquement"]
  P -- invalide --> KO["REJETÉ avec consigne"]
  P -- incertain --> H["Revue humaine<br/>par exception"]
  H --> OK
  H --> KO
  OK --> L["Journal de décision<br/>et audit par échantillonnage"]
  KO --> L
```

| Étape | Technique |
|---|---|
| Capture | Sur l'appareil : détection du flou, des reflets et du cadrage, recadrage automatique, compression à une résolution adaptée au modèle (environ 2 500 px de côté long), envoi différé si hors connexion |
| Ingestion | Analyse antivirus, conversion des formats (HEIC, PDF multipages), empreinte SHA-256 et empreinte perceptuelle (détection des réutilisations), stockage objet chiffré |
| Classification | Modèle multimodal rapide et économique ; type, pays, génération du document, face |
| Extraction | Modèle multimodal performant avec **sortie contrainte par JSON Schema** (un schéma par type de pièce), champs, niveaux de confiance et zones en pixels ; décodeurs déterministes MRZ, QR codes et codes-barres ; OCR classique en secours |
| Normalisation | Dates, translittération, nettoyage des noms, formats de plaques et de numéros par pays |
| Contrôles unitaires | Formats, dates de validité, chiffres de contrôle, âge, catégories de permis |
| Cohérence du dossier | Identité entre pièces, véhicule entre carte grise, photos et déclaration, adresse, valeurs |
| Authenticité et fraude | Analyse forensique (retouches, incrustations), photo d'écran, pièce déjà utilisée par une autre personne, véhicule déjà assuré, listes internes ; vérification auprès de registres officiels quand des APIs existent (P1+) |
| Décision | Politique versionnée par type de pièce et par produit |

### 7.4 Agents et orchestration

Les « agents » de la chaîne sont des **étapes spécialisées orchestrées par un workflow déterministe**, pas un agent autonome libre : c'est la condition de la reproductibilité, de l'auditabilité et de la maîtrise des coûts.

| Agent | Rôle |
|---|---|
| Qualité d'image | Refuse tôt ce qui ne sera pas lisible |
| Classificateur | Identifie le document |
| Extracteur | Produit les champs structurés, avec confiance et localisation |
| Cohérence | Compare les pièces entre elles et avec la déclaration ; le modèle n'intervient que pour départager un cas ambigu, avec justification |
| Anti-fraude | Signale falsifications, doublons, réutilisations |
| Décision | Applique la politique versionnée |
| Remédiation | Rédige la consigne à l'utilisateur en français ou en anglais simple (langues locales en P2) |

**Exécution** : processus `docai-worker` (Java) déclenché par l'événement `document.uploaded` ; étapes idempotentes, reprises avec temporisation exponentielle, file des messages en échec, délais maximaux par étape, métriques par étape. Chaque décision enregistre les versions de modèle, de prompt, de schéma et de politique utilisées.

### 7.5 Rapprochement des noms

La concordance des noms est la première cause d'échec des contrôles d'identité dans la région. Méthode :

1. Normalisation : majuscules, suppression des accents, apostrophes et tirets, particules.
2. Comparaison indépendante de l'ordre des mots (nom et prénoms souvent inversés).
3. Similarité de chaînes (Jaro-Winkler) et similarité phonétique adaptée au français et aux langues de la région.
4. Dictionnaire de variantes administré : Diallo/Jallow, Bah/Ba, Mamadou/Mamadu, N'Diaye/Ndiaye, Keïta/Keita, Camara/Kamara, Soumah/Sumah…
5. Seuils par contexte ; cas ambigus arbitrés par le modèle avec explication, décision finale par la politique.

### 7.6 Politique de décision

- Pour chaque couple « type de pièce × produit » : champs obligatoires et confiance minimale, contrôles bloquants, contrôles pondérés, seuils `VALIDÉ` / `REJETÉ` / `À REVOIR`.
- **Journal de décision** : empreintes des entrées, versions (modèle, prompt, schéma, politique), résultat de chaque contrôle, décision, latence, coût.
- **Verrou au niveau du dossier** : un contrat ne peut être émis que si toutes les pièces obligatoires sont `VALIDÉ`, ou si un utilisateur habilité a forcé la décision avec justification (tracée et auditée).
- **Calibration** des seuils sur le jeu d'évaluation pour tenir l'objectif de fausses acceptations, puis recalibration périodique.

### 7.7 Revue humaine par exception

Console dédiée : file priorisée selon le délai de service (**72 heures** au plus, décision n°20, paramétrable par produit, par exemple plus court pour le parcours express RC), image et champs extraits côte à côte avec surlignage des zones, valeurs corrigeables, résultats des contrôles, décision avec motif obligatoire. Les corrections alimentent le jeu d'évaluation. La revue peut être confiée aux agents habilités ou à une cellule centrale (§3.2).

### 7.8 Évaluation continue

- **Jeux de référence** par type de pièce et par pays : 200 à 500 exemplaires au départ, collectés avec consentement ou constitués de spécimens, annotés, incluant des pièces dégradées (photos floues, anciens formats) et falsifiées (exercices d'attaque).
- **Mesures** : exactitude par champ, part de décisions automatiques, fausses acceptations, faux rejets, latence, coût par pièce.
- **Processus** : tout changement de modèle, de prompt, de schéma ou de seuil déclenche une évaluation automatique en intégration continue, puis un déploiement progressif (mode fantôme, puis déploiement partiel).
- **Production** : suivi des dérives (répartition des confiances, taux de revue), audit par échantillonnage, revue mensuelle des erreurs.

### 7.9 Fournisseur de modèles, confidentialité et coûts

- ✅ **Modèles Claude d'Anthropic**, appelés via le **SDK Java officiel** derrière un port `DocumentUnderstandingPort` remplaçable. Capacités utilisées : vision haute résolution, lecture de PDF, **sorties structurées garanties par schéma JSON**, coordonnées de zones en pixels (les PDF sont convertis en images par nos soins pour des coordonnées fiables), cache des instructions et schémas stables, **traitement par lots à coût réduit de 50 %** pour les traitements non urgents (re-validation du portefeuille, évaluations), gestion explicite des refus du modèle.
- **Choix du modèle par étape = configuration** : un modèle rapide et économique pour la classification, un modèle plus capable pour l'extraction et les arbitrages, revus trimestriellement à l'aide des évaluations. Aucun identifiant de modèle n'est codé en dur.
- **Transferts de données** : l'inférence a lieu hors d'Afrique (régions mondiales ou américaines). La direction autorise l'usage de modèles hébergés hors du pays pour l'ensemble des pièces et des données (décision n°4). Cette décision ne dispense pas des obligations légales d'un transfert transfrontalier de données personnelles : formalités auprès des autorités (Guinée ⚠️, CDP au Sénégal, ARTCI en Côte d'Ivoire), contrat de sous-traitance, demande de non-conservation des données lorsque l'offre y est éligible, minimisation (recadrage, masquage des champs inutiles) et journalisation. Dans l'offre SaaS, chaque assureur client reste responsable de traitement : SkyRocket est son sous-traitant et le fournisseur de modèles un sous-traitant ultérieur autorisé par contrat. **Repli**, seulement si une autorité l'exige : OCR et modèles auto-hébergés pour les pièces les plus sensibles, au prix d'un taux d'automatisation plus faible. Les mêmes modèles sont aussi disponibles via les grandes plateformes cloud (AWS, Google Cloud, Microsoft), utile si l'assureur y a déjà un contrat.
- **Coûts** : budget par dossier, suivi par locataire et par produit, alertes ; leviers : modèle économique pour les étapes simples, cache, traitements par lots, refus précoce des images de mauvaise qualité.

### 7.10 Gouvernance de l'IA

Registre des cas d'usage de l'IA, analyse d'impact sur la protection des données, information des personnes (« vos pièces sont vérifiées automatiquement ; vous pouvez demander un examen par une personne »), droit à une intervention humaine après un rejet automatique, journalisation, comité IA trimestriel (Direction Technique, Direction Juridique, délégué à la protection des données, sécurité). La CDP sénégalaise a publiquement appelé à la vigilance sur les usages de l'IA : la conformité est un prérequis à l'extension régionale.

---

## 8. Architecture cible

### 8.1 Vue d'ensemble

```mermaid
flowchart TB
  subgraph USERS["Utilisateurs"]
    U1["6 profils métier<br/>navigateur ou PWA"]
    U2["Clients<br/>espace client, WhatsApp, SMS"]
    U3["Agents IA"]
  end
  subgraph FE["Frontend React · Module Federation"]
    SH["Shell"]
    MFE["Microfrontends<br/>product-studio, subscription, policy,<br/>claims, docai-review, admin, analytics"]
    CP["Espace client<br/>customer-portal"]
  end
  GW["Passerelle d’entrée<br/>TLS, WAF, limitation de débit"]
  subgraph BE["Backend Java · Spring Boot"]
    CORE["core-platform<br/>monolithe modulaire"]
    DOC["docai-worker"]
    AGW["agent-gateway<br/>MCP et A2A"]
  end
  KC["Keycloak<br/>OIDC, OAuth 2.1"]
  PG[("PostgreSQL")]
  S3[("Stockage objet<br/>compatible S3")]
  MQ["RabbitMQ<br/>CloudEvents"]
  PDF["Gotenberg<br/>PDF/A"]
  subgraph EXT["Services externes"]
    PAY["Mobile money,<br/>cartes et banques"]
    MSG["SMS, WhatsApp, e-mail"]
    LLM["API Claude"]
    REG["Attestations, Carte Brune"]
  end
  subgraph GES["Logiciels de gestion hébergés en interne"]
    ODOO["Odoo Community<br/>comptabilité, ERP, CRM"]
    ALF["Alfresco Community<br/>GED"]
  end
  U1 --> SH
  SH --> MFE
  MFE --> GW
  U2 --> CP
  CP --> GW
  U3 --> AGW
  GW --> CORE
  AGW --> CORE
  CORE --> PG
  CORE --> S3
  CORE <--> MQ
  MQ <--> DOC
  DOC --> LLM
  DOC --> S3
  CORE --> PDF
  CORE --> PAY
  CORE --> MSG
  CORE --> REG
  CORE --> ODOO
  CORE --> ALF
  SH -.-> KC
  GW -.-> KC
  AGW -.-> KC
```

### 8.2 Modules métier (domaines)

| Module | Responsabilité | Événements publiés (exemples) |
|---|---|---|
| `org` | Locataires, marques, entités, réseau, intermédiaires, conventions de distribution et de délégation, utilisateurs, délégations | `intermediary.accredited`, `delegation.changed`, `delegation_agreement.changed` |
| `referential` | Pays, devises, géographie, marques et modèles, catégories, types de pièces, jours fériés, barèmes, packs juridictionnels | `jurisdiction.pack.published` |
| `product` | Méta-modèle, versions, workflow, tests, publication, catalogue | `product.version.submitted`, `product.version.published`, `product.version.suspended` |
| `rating` | Moteur de tarification et de règles (utilisé par `product` et `quote`) | — |
| `party` | Personnes physiques et morales, contacts, adresses, KYC, consentements, dédoublonnage | `party.created`, `party.merged` |
| `quote` | Devis, révisions, renvois, transmissions, acceptations | `quote.issued`, `quote.accepted`, `quote.transferred`, `quote.converted` |
| `policy` | Contrats, transactions, versions bi-temporelles, renouvellements, résiliations, engagements de l'assuré (régularisation) | `policy.issued`, `policy.activated`, `policy.endorsed`, `policy.cancelled` |
| `billing` | Quittances, paiements, comptes marchands, caisse, rapprochement, commissions, mandats d'encaissement et comptes intermédiaires, reversements et bordereaux de primes, export comptable | `payment.confirmed`, `invoice.paid`, `commission.computed`, `remittance.due` |
| `document` | Stockage, génération, signature, dossier de preuve, archivage | `document.uploaded`, `document.generated` |
| `docai` | Résultats de l'intelligence documentaire (le traitement tourne dans `docai-worker`) | `document.validated`, `document.rejected`, `document.review_required` |
| `attestation` | Stocks, numérotation, QR codes, registres externes, Carte Brune | `attestation.issued`, `attestation.revoked` |
| `claims` | Sinistres, lignes, provisions, règlements, recours, calculateur du corporel, bordereaux de sinistres | `claim.declared`, `claim.reserved`, `claim.paid`, `claim.closed` |
| `task` | Corbeilles, tâches humaines, délais, escalades (renvois, revue juridique, revue de pièces, validations de paiement) | `task.created`, `task.completed` |
| `notification` | SMS, WhatsApp, e-mail, push ; modèles, préférences, accusés | — |
| `complaint` | Réclamations | `complaint.received` |
| `audit` | Journal d'audit non modifiable, preuves | — |
| `reporting` | Modèles de lecture, tableaux de bord, états réglementaires | — |

### 8.3 Style d'architecture backend

✅ **Monolithe modulaire** `core-platform` (Spring Modulith) et deux processus séparés : `docai-worker` (charge et cycle de vie différents) et `agent-gateway` (surface d'exposition aux agents IA, isolée pour la sécurité).

- **Pourquoi** : équipe resserrée au démarrage, cohérence transactionnelle (émission du contrat, de la quittance et de l'attestation dans la même transaction), exploitation simple y compris sur une infrastructure locale, coût maîtrisé.
- **Discipline** : dépendances entre modules vérifiées automatiquement (Spring Modulith et ArchUnit), chaque module n'expose qu'une API interne publique, communication asynchrone par **événements persistés dans la même transaction** (outbox), **un schéma PostgreSQL par module** sans jointure entre schémas (les besoins transverses passent par des modèles de lecture).
- **Extraction** : sortir un module en microservice revient à le déployer seul et à externaliser ses événements, déjà publiés au format CloudEvents sur RabbitMQ. Critères d'extraction : besoins d'échelle différents, autonomie d'équipe, cadence de livraison.
- **Intérieur d'un module (hexagonal)** : `domain` (Java pur, sans framework : agrégats, règles, machines à états), `application` (cas d'usage, transactions, autorisations), `adapters` (REST, persistance, messagerie, intégrations).

### 8.4 Pile technique backend

Versions : dernière version stable au démarrage du développement.

| Besoin | Choix ✅ |
|---|---|
| Langage | Java 25 (LTS) |
| Framework | Spring Boot 4 (Spring Framework 7 : versionnement d'API natif) |
| Modularité | Spring Modulith (vérification, événements persistés, tests par module) et ArchUnit |
| API REST | Spring MVC, Spring HATEOAS (HAL et HAL-FORMS), Problem Details natif (RFC 9457) |
| Contrats | OpenAPI 3.1 dans `contracts/` ; génération des interfaces serveur ; springdoc pour publier la spécification effective ; contrôle automatique « contrat vs implémentation » et détection des ruptures (oasdiff) |
| Persistance | Spring Data JPA (Hibernate) pour les agrégats ; JdbcClient ou jOOQ pour les lectures et le reporting ; Flyway pour les migrations |
| Expressions | CEL (implémentation Java de Google) |
| Sécurité | Spring Security (serveur de ressources OAuth2) et service d'autorisation applicatif (délégations) |
| Événements | Événements Spring Modulith dans le processus ; RabbitMQ et CloudEvents entre processus |
| Tâches planifiées | Planificateur avec verrou distribué (ShedLock) : expirations, relances, renouvellements, rapprochements |
| Documents | Modèles HTML (Thymeleaf) convertis en PDF/A par Gotenberg ; signature et cachet PAdES avec la bibliothèque européenne DSS ; QR codes avec ZXing ; Excel avec Apache POI |
| IA | SDK Java officiel d'Anthropic derrière des ports ; Spring AI pour le serveur MCP |
| Résilience | Resilience4j (disjoncteurs, reprises, délais) |
| Observabilité | Micrometer et OpenTelemetry |
| Tests | JUnit 5, AssertJ, Testcontainers (PostgreSQL, RabbitMQ), tests de modules, ArchUnit |
| Build | Maven (wrapper) multi-modules, POM parent pour les versions et les conventions, images OCI, SBOM CycloneDX (ADR-0023) |

Pas de moteur BPMN au P0 ✅ : les circuits humains (renvois, revue juridique, revue de pièces, validations de paiement) passent par le module `task`, simple et transparent. Un moteur de workflow (par exemple Flowable) sera réévalué si les métiers doivent un jour paramétrer eux-mêmes leurs circuits.

### 8.5 Frontend en microfrontends

| Microfrontend | Utilisateurs | Contenu |
|---|---|---|
| `shell` | Tous | Authentification, navigation selon le rôle, chargement des microfrontends, notifications, recherche globale, PWA |
| `mfe-product-studio` | DT, DJ, ADM | Écrans du §4.8 |
| `mfe-subscription` | Agents, courtiers | Clients, devis, pièces, acceptation, paiement, transmission |
| `mfe-policy` | Agents (courtiers en lecture) | Contrats, avenants, renouvellements, résiliations, attestations, caisse, commissions |
| `mfe-claims` | Gestionnaires sinistres (déclaration aussi pour agents et courtiers) | Écrans du §6.10 |
| `mfe-docai-review` | Agents habilités, cellule de revue | Revue des pièces par exception |
| `mfe-admin` | Administration globale | Organisations, utilisateurs, délégations, référentiels, packs, intégrations, agents IA, stocks d'attestations, audit |
| `mfe-analytics` | Tous, selon le périmètre | Tableaux de bord |
| `mfe-customer-portal` | Clients | Espace client et souscription en ligne (décision n°13) : application publique légère, chargée indépendamment du shell du back-office, aux couleurs du locataire |

**Bibliothèques partagées** : `design-system` (thèmes par locataire pour la double marque, décision n°16 ; composants accessibles et composants métier : montant avec devise, saisie de téléphone par pays, adresse avec GPS, capture de pièce, détail de prime, statuts, chronologie), `api-client` (généré depuis l'OpenAPI), `form-engine` (formulaires dynamiques depuis le JSON Schema et le schéma d'interface du produit), `auth`, `i18n`, `telemetry`.

| Besoin | Choix ✅ |
|---|---|
| Monorepo | pnpm workspaces et Nx (graphe de dépendances, builds ciblés, cache) |
| Build et fédération | Rsbuild (Rspack) et Module Federation 2 (manifeste, chargement à l'exécution, types partagés) |
| Interface | React 19 et TypeScript strict |
| Routage | React Router dans chaque microfrontend, sous son chemin ; le shell route entre microfrontends par l'historique du navigateur, sans React Router, pour tenir son budget de poids (ADR-0014) |
| Données serveur | TanStack Query ; client et hooks générés depuis l'OpenAPI (Orval) |
| Formulaires | React Hook Form et moteur de formulaires dynamiques maison piloté par JSON Schema (validation Ajv) |
| Design system | Radix UI et Tailwind CSS (approche « shadcn/ui ») ; TanStack Table pour les grilles |
| Authentification | OIDC avec Keycloak (oidc-client-ts) |
| Internationalisation | i18next ; français et anglais dès le P0 (décision n°14) ; formats GNF et XOF, dates, numéros de téléphone E.164 |
| Hors-ligne | Service worker, IndexedDB chiffrée pour les brouillons et les pièces en attente, synchronisation en arrière-plan |
| Qualité | Vitest, Testing Library, Storybook avec régression visuelle, Playwright, axe, MSW (simulations générées depuis l'OpenAPI) |

**Règles** : déploiement indépendant de chaque microfrontend ; dépendances partagées en singleton (React, design system, client de requêtes) avec contrats de version ; aucun import direct entre microfrontends (communication par l'URL, par les événements du shell ou par le backend) ; isolation des erreurs (un microfrontend en panne ne fait pas tomber le shell) ; manifeste des microfrontends par environnement, avec retour arrière ; budgets de poids (shell ≤ 150 Ko compressés au chargement initial, ≤ 250 Ko par microfrontend) ; chargement différé.

**Hors-ligne au P0** : saisie des brouillons de devis et capture des pièces sans réseau ; la tarification et l'émission exigent une connexion (les règles restent côté serveur). Le serveur reste la source de vérité, un brouillon synchronisé est revalidé.

### 8.6 Données (PostgreSQL)

- **Grappe unique** en haute disponibilité (primaire et réplique), PostgreSQL 18 au minimum, opérée par CloudNativePG sur Kubernetes ou en service managé ; **un schéma par module**, migrations Flyway par module.
- **Identifiants** : UUID v7 (ordonnés dans le temps, générés nativement) et numéros métier lisibles (police, devis, sinistre, quittance, attestation) selon un format paramétrable par entité, branche, agence et année.
- **Attributs souples** : JSONB validé par le schéma de la version de produit pour les objets de risque et les définitions de produits ; colonnes extraites et indexées pour les attributs recherchés (plaque, VIN, numéro de pièce).
- **Contrats bi-temporels** : chaque version de contrat porte une période de validité métier et une date d'enregistrement ; une contrainte d'exclusion GiST sur les deux périodes garantit l'absence de chevauchement (`WITHOUT OVERLAPS` de PostgreSQL 18 ne porte que sur une période ; ADR-0006).
- **Montants** : `numeric(19,4)` et code devise ; arrondis appliqués aux étapes définies par le pack.
- **Multi-locataire** : colonne `tenant_id` et sécurité au niveau des lignes (RLS), clés de chiffrement applicatif distinctes par locataire ; filtrage par entité et par périmètre dans la couche applicative ; tests automatisés d'isolation entre locataires.
- **Audit** : table en ajout seul, chaque enregistrement contenant l'empreinte du précédent (chaînage) et des points de contrôle signés périodiquement : toute altération est détectable.
- **Volumétrie** : partitionnement mensuel de l'audit, des événements, des notifications et des résultats d'IA.
- **Extensions** : `pg_trgm`, `unaccent`, `fuzzystrmatch` (recherche approximative et phonétique), `pgcrypto`, `pgvector` (recherche sémantique de clauses), `pg_stat_statements`.
- **Sauvegardes et secours** : restauration à un instant donné (archivage continu des journaux de transactions) ; réplication continue vers le site de secours dans un cloud international (décision n°3) ; tests de restauration mensuels et exercice de bascule trimestriel ; RPO ≤ 15 min, RTO ≤ 4 h au P0, y compris en cas de perte du site principal.
- **Rétention et confidentialité** : purges planifiées selon la politique de rétention, pseudonymisation pour l'analytique, jeux de données masqués pour les environnements hors production.
- **Reporting** : réplique de lecture et schéma `reporting` (vues matérialisées), outil de BI open source en P1.

### 8.7 Intégrations

Chaque service externe est isolé derrière un adaptateur (port) avec simulateur pour le développement, disjoncteur, journalisation et mode dégradé.

| Domaine | P0 | P1 et au-delà | Mode dégradé |
|---|---|---|---|
| Mobile money | Orange Money Guinée (API marchande ou agrégateur), comptes de l'assureur et du distributeur ; autres portefeuilles de Guinée | Wave, Orange, MTN, Moov et autres au Sénégal et en Côte d'Ivoire | Caisse agence, lien de paiement différé |
| Cartes bancaires | Prestataire de paiement ou agrégateur (page de paiement hébergée, 3-D Secure) | — | Autres moyens de paiement |
| Banques | Virement et chèque : import des relevés et rapprochement ; prélèvement | API bancaires quand elles existent | Rapprochement manuel contrôlé |
| SMS | Agrégateur local ou API d'opérateur | Second fournisseur | Bascule automatique |
| WhatsApp | API WhatsApp Business : modèles de notifications, envoi de documents | Conversations (assistant, décision n°13) | SMS |
| E-mail | Service transactionnel | — | — |
| Signature | Code à usage unique et cachet électronique maison | Signature qualifiée par un prestataire de confiance reconnu localement ⚠️ | Papier signé et numérisé |
| Identité | Validation documentaire autonome (§7) | Fournisseur de vivacité et de correspondance faciale ; registres nationaux (RNPP en Guinée…) quand des APIs existeront | Revue humaine |
| Attestations | Attestation numérique à QR code, stocks papier sécurisés, adaptateur de la plateforme nationale guinéenne (raccordement dès que son API est disponible ⚠️) | Plateforme ASA-CI (Côte d'Ivoire), Sénégal ⚠️ | File d'attente et reprise |
| Carte Brune | Numérotation et stock | Bureau national, version numérique (2027) | Procédure papier |
| Comptabilité et ERP | Odoo Community (§8.10) : écritures, tiers, commissions et facturation des abonnements SaaS par l'API JSON-2 ; fichiers d'écritures et bordereaux pour l'assureur porteur | Entités du Sénégal et de la Côte d'Ivoire dans la même instance | Export de fichiers, reprise automatique |
| CRM | Odoo CRM : prospects issus des devis non transformés (avec consentement), courtiers et assureurs clients, lien vers le dossier dans la plateforme | — | Exports périodiques |
| Gestion documentaire (GED) | Alfresco Community : versement des documents émis, des dossiers de preuve et des pièces validées, avec leurs métadonnées et leur durée de conservation | — | File d'attente et reprise |
| Réassurance | Codes de traités | Bordereaux | — |
| Géographie | OpenStreetMap, Plus Codes | Zonage inondation à partir de données publiques | Saisie manuelle |
| IA | API Claude via le SDK Java | Autres fournisseurs via les mêmes ports | Revue humaine |

Les moyens de paiement et les intégrations de la colonne P0 sont livrés au lot 1 (décisions n°15 et n°19) ; le raccordement à la plateforme nationale d'attestation dépend de la disponibilité de son API. Les logiciels de gestion sont des applications open source hébergées et administrées en interne (§8.10) ; leurs adaptateurs suivent le même modèle (port, simulateur, disjoncteur).

### 8.8 Sécurité

- **Identité** : Keycloak (OIDC, OAuth 2.1), un realm par locataire ou organisations Keycloak ; authentification forte obligatoire pour le back-office (TOTP ou WebAuthn, code SMS en secours) ; sessions courtes ; rattachement d'appareil possible pour les agents terrain.
- **Autorisation** : rôles (Keycloak), attributs et délégations évalués par un service applicatif dont les décisions sont expliquées et testées.
- **Protection des données** : TLS partout ; chiffrement des disques ; chiffrement applicatif des données sensibles (numéros de pièces, données médicales des sinistres corporels) avec des clés gérées dans Vault ou un KMS ; empreintes HMAC pour rechercher sur les numéros sans les déchiffrer.
- **Secrets** : Vault (ou gestionnaire de secrets du cloud retenu), rotation.
- **Sécurité applicative** : OWASP ASVS niveau 2 (niveau 3 pour les paiements), analyse statique et des dépendances, analyse dynamique en intégration continue, détection de secrets, SBOM, images signées, test d'intrusion externe avant la mise en production.
- **APIs** : limitation de débit par client et par agent IA, pare-feu applicatif, validation stricte des schémas, tailles maximales, analyse antivirus des fichiers déposés, protection anti-automatisation des pages publiques (vérification d'attestation).
- **Agents IA** : droits minimaux, approbation humaine des actions sensibles, quotas, journalisation complète, arrêt d'urgence par agent (§9).
- **Locataires** : isolation stricte des données, des clés, des utilisateurs et des journaux ; accès de support de l'opérateur tracé, limité dans le temps et consenti (§3.6).
- **Espace client** : connexion par code à usage unique (SMS ou WhatsApp) et appareil de confiance, protection anti-automatisation et limitation de débit ; paiement par carte sur une page hébergée par le prestataire, sans donnée de carte dans la plateforme.
- **Supervision** : journaux centralisés, alertes (connexions anormales, exports massifs, changements de délégation, publications).
- **Vie privée** : registre des traitements, analyses d'impact, gestion des consentements, droits des personnes (accès, rectification, effacement), procédure de notification des violations, délégué à la protection des données.

### 8.9 Infrastructure, déploiement et exploitation

- **Conteneurs et Kubernetes** (managé ou sur site), Helm, déploiement GitOps (Argo CD), infrastructure décrite en code (OpenTofu ou Terraform).
- **Hébergement** (décision n°3) : site principal **local**, dans un datacenter en Guinée ou, si l'offre locale ne tient pas les exigences de disponibilité, dans la région ; **réplication continue vers un cloud international** (sauvegardes et environnement de secours prêt à démarrer, RPO ≤ 15 min, RTO ≤ 4 h). Critères de choix du datacenter en phase 0 : certification (Tier III visé), alimentation électrique doublée et autonomie, connectivité redondante, Kubernetes managé ou infrastructure prête à l'emploi, support local 24 h/24, coûts. Les formalités de transfert hors du pays (réplication et IA) suivent l'avis juridique ⚠️. Au Sénégal et en Côte d'Ivoire, même schéma si la réglementation impose un hébergement dans le pays ⚠️.
- **Environnements** : développement (Docker Compose local), intégration, recette (données synthétiques), préproduction (données anonymisées), production, et **bac à sable public** pour les partenaires et les agents IA.
- **Intégration et déploiement continus** (GitHub Actions) : compilation, tests, barrières qualité (couverture, règles Spectral, vérification des modules, sécurité), images, déploiement automatique en intégration, promotion contrôlée ensuite ; migrations de base rétrocompatibles (expansion puis contraction).
- **Observabilité** : OpenTelemetry (traces, métriques, journaux) vers la pile Grafana (Tempo, Prometheus ou Mimir, Loki) ; tableaux de bord métier (devis par heure, part de décisions automatiques, succès des paiements) ; objectifs de niveau de service et alertes.
- **Fonctionnalités activables** : OpenFeature (avec flagd ou Unleash) pour les déploiements progressifs.
- **Exploitation** : procédures d'intervention, gestion des incidents, analyses post-incident sans recherche de coupable.

### 8.10 Logiciels de gestion open source, hébergés en interne

La décision n°17 prévoit d'intégrer une comptabilité, un ERP, un CRM et une gestion documentaire (GED). Le 18 décembre 2026, la direction a demandé de retenir les meilleures solutions **open source**, hébergées et administrées en interne. Ces logiciels servent l'entreprise SkyRocket. La plateforme reste la source de vérité des produits, des contrats, des quittances et des sinistres : elle leur envoie les données utiles, ils ne les modifient pas.

**Critères de choix**

1. Fonctions nécessaires disponibles sans module payant indispensable.
2. Plan comptable **SYSCOHADA révisé** (la Guinée, le Sénégal et la Côte d'Ivoire sont membres de l'OHADA) et interface en français.
3. Plusieurs sociétés et plusieurs devises (GNF, XOF, USD, EUR).
4. API documentée pour les adaptateurs de la plateforme.
5. Authentification unique OIDC avec Keycloak, sans option payante.
6. PostgreSQL et outils d'exploitation communs avec la plateforme (sauvegarde, réplication, supervision).
7. Communauté active, intégrateurs en Afrique de l'Ouest, montées de version maîtrisées.

**Recommandation** (à confirmer après la preuve de concept de la phase 0 ❓, §17.2)

| Besoin | Logiciel recommandé | Licence et technologie | Pourquoi | Alternatives étudiées |
|---|---|---|---|---|
| Comptabilité | **Odoo Community 19**, complété par les modules de l'OCA (Odoo Community Association) : états comptables (`account_financial_report`), rapprochement bancaire (`account_reconcile_oca`), immobilisations (`account_asset_management`), états financiers et budgets paramétrables (`mis_builder`) | LGPL-3 (Odoo) et AGPL-3 (OCA) ; Python, PostgreSQL | Plan SYSCOHADA révisé fourni par Odoo pour les 17 pays de l'OHADA (module `l10n_syscohada`) ; plusieurs sociétés et devises ; interface française ; API JSON-2 avec clés d'API ; intégrateurs présents en Afrique de l'Ouest francophone ; même moteur de base de données que la plateforme | **ERPNext 16** : entièrement libre, plan SYSCOHADA fourni pour la Guinée, le Sénégal et la Côte d'Ivoire, paie incluse ; mais base MariaDB (PostgreSQL non pris en charge en production) et écosystème francophone plus restreint. **Dolibarr** : simple et francophone, plan SYSCOHADA fourni pour le Sénégal et la Côte d'Ivoire mais pas pour la Guinée, plus adapté aux petites structures |
| ERP | **La même instance d'Odoo** : achats, notes de frais, immobilisations, budgets, employés et congés ; facturation récurrente des abonnements des assureurs clients de l'offre SaaS (module OCA `contract`) | Idem | Un seul logiciel pour la comptabilité et la gestion : tiers, devises et sociétés paramétrés une fois, aucune synchronisation entre deux outils | ERPNext 16 (mêmes remarques) |
| CRM | **Odoo CRM**, dans la même instance | LGPL-3 ; PostgreSQL | Suivi des affaires (assureurs clients de l'offre SaaS, recrutement de courtiers, futurs comptes de l'IARD Entreprises), prospects issus des devis non transformés, activités, campagnes par e-mail ; contacts partagés avec la comptabilité ; aucun logiciel de plus à héberger | **EspoCRM 10** : très configurable, OIDC inclus ; mais MySQL ou MariaDB (PostgreSQL encore en bêta) et workflows avancés dans une extension payante. **Twenty** : moderne, PostgreSQL, API et serveur MCP ; mais authentification unique réservée à une offre payante, même auto-hébergé |
| GED | **Alfresco Community 26**, avec **Alfresco Governance Services Community** (plan de classement, durées de conservation, gel juridique) | LGPL-3 ; Java 21, PostgreSQL | Même langage que la plateforme ; norme CMIS et API REST ; archivage des contrats et des dossiers de preuve avec leurs règles de conservation ; authentification par Keycloak en OIDC (à valider en preuve de concept) | **Mayan EDMS 4.12** (GPL-2, Python, PostgreSQL, OIDC) : plus léger, mais moins outillé pour l'archivage à valeur de preuve. **Paperless-ngx** (GPL-3) : excellent pour numériser le courrier de bureau, mais sans plan de classement ni règles de conservation, donc non retenu comme GED |

- **Version d'Odoo** : la 19 plutôt que la 20, sortie en septembre 2026, car les modules de l'OCA nécessaires sont publiés pour la 19 et pas encore pour la 20. Le passage à la 20 suivra leur publication.
- **Paie** : Odoo Community n'inclut pas de paie. Deux options seront comparées en phase 0 : le module OCA `payroll`, paramétré pour les cotisations sociales et l'impôt sur les salaires en Guinée, ou une paie confiée à un cabinet, avec import des écritures. ERPNext inclut une paie, ce qui comptera dans la comparaison si la paie est internalisée.
- **Deux comptabilités distinctes** : SkyRocket, intermédiaire et éditeur SaaS, tient sa comptabilité selon le SYSCOHADA révisé. L'assureur porteur tient la sienne selon le plan comptable des entreprises d'assurance de son régime ; il reçoit les bordereaux et les fichiers d'écritures. Si SkyRocket devient assureur agréé, il faudra charger ce plan (Livre IV du Code CIMA au Sénégal et en Côte d'Ivoire, règles guinéennes à confirmer ⚠️), ce qu'Odoo permet.
- **Fiscalité** : facture électronique normalisée éventuellement exigée par l'administration fiscale de chaque pays, à vérifier ⚠️ ; elle concerne surtout les factures d'abonnement SaaS et de commissions.

**Intégration avec la plateforme**

| Flux | Sens | Contenu et mécanisme |
|---|---|---|
| Écritures comptables | Plateforme → Odoo | Primes émises, taxes collectées, commissions acquises, encaissements par moyen de paiement, reversements à l'assureur porteur, frais des opérateurs de paiement, règlements de sinistres pour compte ; écritures équilibrées envoyées par l'API JSON-2 avec une référence unique (aucun doublon en cas de reprise), au fil de l'eau et à la clôture journalière |
| Tiers | Plateforme → Odoo | Assureurs clients, courtiers, agents, prestataires de sinistres ; identifiant de la plateforme conservé dans Odoo |
| Abonnements SaaS | Plateforme → Odoo | Relevé mensuel d'usage par locataire (contrats actifs, pièces traitées) qui alimente la facture récurrente |
| Commissions | Plateforme → Odoo | Bordereaux mensuels transformés en factures fournisseurs ou en avoirs ; paiement suivi dans Odoo |
| Prospects | Plateforme → Odoo CRM | Devis non transformés (avec le consentement du client), demandes de partenariat ; lien direct vers le dossier dans la plateforme |
| Archivage | Plateforme → Alfresco | Devis acceptés, conditions particulières, attestations, avenants, dossiers de preuve, dossiers de sinistres clos ; métadonnées (locataire, entité, numéro de contrat, type de document, durée de conservation) et empreinte vérifiée ; déclaration en archive |
| Assureur porteur | Plateforme → assureur | Bordereaux et fichiers d'écritures, comme prévu au §5.8 |

Chaque flux passe par un adaptateur de la plateforme (port, simulateur, disjoncteur, file d'attente et reprise, §8.7). L'équipe « Canaux et intégrations » les construit pour le lot 1 (§15.4).

**Hébergement et administration**

- **Emplacement** : datacenter local, même socle Kubernetes que la plateforme, dans un espace séparé ; déploiement GitOps (Argo CD), comme le reste.
- **Données** : une base PostgreSQL par logiciel, gérée et sauvegardée avec les mêmes outils que la plateforme ; fichiers (pièces jointes d'Odoo, contenus d'Alfresco) sur des volumes sauvegardés ; réplication vers le cloud international avec les mêmes objectifs (RPO ≤ 15 min, RTO ≤ 4 h) ; restauration testée chaque trimestre.
- **Accès** : réservé aux salariés de SkyRocket, depuis le réseau de l'entreprise ou par un accès sécurisé ; authentification unique par un realm Keycloak dédié aux salariés (module OCA `auth_oidc` pour Odoo), avec authentification forte ; rôles attribués par groupe.
- **Exploitation** : supervision et journaux dans la pile Grafana ; correctifs de sécurité appliqués chaque mois ; montée de version majeure d'Odoo au plus une fois par an, avec les scripts OpenUpgrade de l'OCA testés en recette (le service de migration d'Odoo est réservé à son édition payante).
- **Équipe** : un administrateur des applications de gestion, dans l'équipe Plateforme et IA (§15.4) ; un contrat de support avec un intégrateur Odoo local pour le paramétrage SYSCOHADA et la formation des comptables ; l'expert-comptable de SkyRocket valide le plan de comptes et le schéma de comptabilisation.
- **Protection des données** : CRM et données des salariés inscrits au registre des traitements ; prospects contactés seulement avec leur consentement.
- **Réversibilité** : données accessibles par API et par exports standard, pour pouvoir changer de logiciel sans dépendre d'un éditeur.

**Preuve de concept (phase 0, S1 à S4)**

1. Installer Odoo 19 Community, les modules de l'OCA et le plan SYSCOHADA révisé ; saisir un mois fictif d'opérations de SkyRocket (commissions, reversements, frais Orange Money, TVA) ; produire la balance, le grand livre, le bilan et le compte de résultat, validés par l'expert-comptable.
2. Tester la connexion par Keycloak, l'envoi d'écritures par l'API JSON-2 sans doublon en cas de reprise, la sauvegarde et la restauration.
3. Avec Alfresco Community, verser un contrat et son dossier de preuve avec leurs métadonnées, appliquer une durée de conservation et un gel juridique, rechercher, se connecter par Keycloak.
4. Mesurer les ressources nécessaires et la charge d'administration ; comparer avec ERPNext si l'expert-comptable ou le choix de la paie le justifie.
5. Décider à S4 et consigner le choix dans l'ADR-0022.

---

## 9. APIs autoportantes et agent-ready

### 9.1 Objectif

Un agent IA, **sans documentation externe ni code spécifique**, doit pouvoir découvrir la plateforme, comprendre ce qu'elle sait faire, obtenir des droits limités, exécuter un parcours complet (par exemple du devis automobile jusqu'à l'émission) en respectant les règles métier et les délégations, puis expliquer à l'humain ce qu'il a fait.

Les mêmes APIs servent les microfrontends, l'espace client, les partenaires et les agents IA : **il n'existe pas d'API « spéciale IA » moins contrôlée**.

### 9.2 Découverte

| Ressource | Rôle |
|---|---|
| `/.well-known/api-catalog` | Catalogue des APIs (RFC 9727) avec liens vers les descriptions |
| `/llms.txt` et `/llms-full.txt` | Présentation en Markdown destinée aux modèles : domaines, parcours, règles clés, liens |
| `/openapi/{module}.json` et `/openapi/all.json` | Contrats OpenAPI 3.1 |
| `/arazzo/{parcours}.arazzo.yaml` | Workflows multi-étapes ([§9.9](#99-workflows-arazzo)) |
| `/asyncapi.yaml` | Événements et webhooks |
| `/.well-known/oauth-protected-resource` | Métadonnées de ressource protégée (RFC 9728) : où et comment obtenir un jeton |
| `/.well-known/openid-configuration` | Découverte OAuth et OIDC (Keycloak) |
| `/mcp` | Serveur MCP (transport HTTP « streamable ») |
| `/.well-known/agent-card.json` | Carte d'agent A2A (P2) |
| `/api/v1/glossary` | Glossaire métier français-anglais (garantie, franchise, avenant, quittance…) |

### 9.3 Contrats lisibles par les humains et par les modèles

- **Contract-first** : les fichiers OpenAPI 3.1 de `contracts/` sont la source de vérité, relus en revue de code, versionnés ; l'implémentation est vérifiée contre eux en intégration continue.
- **Descriptions écrites pour être comprises sans contexte** : pour chaque opération, l'objectif, quand l'utiliser, les préconditions, les effets de bord, les erreurs fréquentes et un exemple réaliste (montants en GNF, plaques guinéennes) ; les valeurs d'énumérations sont décrites une à une ; les termes métier renvoient au glossaire.
- **Métadonnées d'agentivité** (extensions OpenAPI propres à la plateforme) :

| Extension | Contenu |
|---|---|
| `x-agent-risk` | `read`, `low`, `high` ou `critical` |
| `x-agent-requires-approval` | L'action exige l'approbation d'un humain habilité |
| `x-side-effects` | Effets visibles : envoie un SMS, crée une obligation financière, émet un document contractuel… |
| `x-idempotent` | L'opération peut être rejouée sans effet supplémentaire |
| `x-required-scopes` | Portées OAuth nécessaires |
| `x-agent-hints` | Conseils d'usage (« appeler `price` après toute modification du risque ») |

| Niveau | Exemples d'opérations |
|---|---|
| `read` | Consulter le catalogue, un devis, un contrat, un sinistre |
| `low` | Créer un brouillon, tarifer, simuler, vérifier l'éligibilité |
| `high` | Émettre et envoyer un devis, demander un paiement, transmettre un dossier, demander un avenant |
| `critical` | Émettre un contrat, résilier, régler un sinistre, soumettre un produit ; publier un produit (interdit aux agents IA au P0) |

### 9.4 Réponses auto-descriptives

Chaque ressource renvoie ses liens (`_links`) et, surtout, **les actions possibles dans son état actuel pour l'appelant** (`_templates`, format HAL-FORMS), calculées à partir de la machine à états, des droits et des délégations. L'agent n'a pas besoin de connaître le cycle de vie du devis : il lit ce qu'il peut faire. Un point d'accès `GET …/allowed-actions` explique aussi pourquoi une action est indisponible (« émission impossible : permis en revue »).

Exemple (montants fictifs) :

```json
{
  "id": "0193f6d2-7c4e-7a1b-9e43-5c2d8f0a9b11",
  "number": "DV-GN-2027-000123",
  "status": "ISSUED",
  "product": { "code": "AUTO-PART-GN", "version": "1.0" },
  "plan": "TIERS_PLUS",
  "validUntil": "2027-04-30",
  "premium": {
    "net":   { "amount": "1450000", "currency": "GNF" },
    "fees":  { "amount": "25000",   "currency": "GNF" },
    "taxes": { "amount": "210000",  "currency": "GNF" },
    "total": { "amount": "1685000", "currency": "GNF" }
  },
  "_links": {
    "self":              { "href": "/api/v1/quotes/0193f6d2-7c4e-7a1b-9e43-5c2d8f0a9b11" },
    "premium-breakdown": { "href": "/api/v1/quotes/0193f6d2-7c4e-7a1b-9e43-5c2d8f0a9b11/premium-breakdown" },
    "documents":         { "href": "/api/v1/quotes/0193f6d2-7c4e-7a1b-9e43-5c2d8f0a9b11/documents" }
  },
  "_templates": {
    "requestAcceptance": {
      "method": "POST",
      "target": "/api/v1/quotes/0193f6d2-7c4e-7a1b-9e43-5c2d8f0a9b11/acceptance-requests",
      "properties": [ { "name": "channel", "required": true, "options": { "inline": ["SMS", "WHATSAPP"] } } ]
    },
    "revise": {
      "method": "POST",
      "target": "/api/v1/quotes/0193f6d2-7c4e-7a1b-9e43-5c2d8f0a9b11/revisions"
    },
    "transfer": {
      "method": "POST",
      "target": "/api/v1/quotes/0193f6d2-7c4e-7a1b-9e43-5c2d8f0a9b11/transfer",
      "properties": [ { "name": "underwriterId", "required": true } ]
    }
  }
}
```

### 9.5 Erreurs actionnables (RFC 9457)

Toutes les erreurs suivent le format *Problem Details*, enrichi d'un **code stable**, des champs en cause et de **pistes de résolution** exploitables par une machine :

```json
{
  "type": "https://api.skyrocket.example/problems/delegation-limit-exceeded",
  "title": "Limite de délégation dépassée",
  "status": 403,
  "detail": "La remise demandée (18 %) dépasse votre délégation (10 %) pour le produit AUTO-PART-GN.",
  "instance": "/api/v1/quotes/0193f6d2-7c4e-7a1b-9e43-5c2d8f0a9b11/price",
  "code": "DELEGATION_LIMIT_EXCEEDED",
  "retryable": false,
  "errors": [
    { "pointer": "/discount/rate", "code": "MAX_EXCEEDED", "message": "Maximum autorisé : 10 %" }
  ],
  "remediation": [
    { "action": "reduceDiscount", "description": "Ramener la remise à 10 % au plus" },
    { "action": "requestReferral", "method": "POST",
      "href": "/api/v1/quotes/0193f6d2-7c4e-7a1b-9e43-5c2d8f0a9b11/referrals" }
  ],
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736"
}
```

Codes stables (extraits) : `QUOTE_EXPIRED`, `PRODUCT_VERSION_RETIRED`, `ELIGIBILITY_FAILED`, `DOCUMENT_REQUIRED`, `DOCUMENT_NOT_VALIDATED`, `PAYMENT_PENDING`, `DELEGATION_LIMIT_EXCEEDED`, `APPROVAL_REQUIRED`, `IDEMPOTENCY_KEY_REUSED`, `PRECONDITION_FAILED`, `RATE_LIMITED`. Le catalogue complet est publié et versionné.

### 9.6 Fiabilité des appels

- **Idempotence** : en-tête `Idempotency-Key` obligatoire sur les `POST` non idempotents (brouillon IETF). Même clé et même contenu : même réponse ; même clé et contenu différent : erreur `IDEMPOTENCY_KEY_REUSED`. Conservation 72 heures.
- **Concurrence** : `ETag` et `If-Match` sur toutes les modifications ; en cas de conflit, réponse 412 et relecture.
- **Opérations longues** : réponse 202 avec `Location: /api/v1/operations/{id}` (statut, progression, lien vers le résultat) pour la validation des pièces, les imports de tables, les simulations d'impact ; flux SSE pour suivre en temps réel ; webhooks.
- **Simulation** : `POST /api/v1/quotes/simulate`, paramètre `dryRun=true` sur les avenants et résiliations, `POST /api/v1/eligibility/check` : un agent peut explorer sans rien modifier.
- **Conventions uniformes** : ressources au pluriel, actions métier en sous-ressources (`POST /quotes/{id}/transfer`), pagination par curseur, filtres et champs partiels, propriétés en camelCase, dates ISO 8601 en UTC, devises ISO 4217, pays ISO 3166-1, téléphones E.164, **montants en chaîne décimale avec leur devise**, énumérations en `UPPER_SNAKE_CASE`.
- **Versionnement** : version majeure dans le chemin (`/api/v1`), évolutions mineures via le versionnement natif de Spring Framework 7 ; dépréciation annoncée par les en-têtes `Deprecation` (RFC 9745) et `Sunset` (RFC 8594), préavis minimal de 6 mois, journal des changements publié.
- **Limitation de débit** : réponse 429 avec `Retry-After` et en-têtes de quota.

### 9.7 Identité, délégation et approbation des agents IA

- **Registre des agents IA** (administré par l'Administration globale) : identifiant client, propriétaire (personne ou organisation), description, portées autorisées, niveau de risque maximal, quotas, entités autorisées, statut, **arrêt d'urgence**.
- **Mode A — agent autonome** (machine à machine, *client credentials*) : opérations `read` et `low` uniquement, dans le périmètre de son organisation.
- **Mode B — agent agissant pour un humain** (code d'autorisation avec PKCE, ou échange de jeton RFC 8693 avec la revendication `act`) : droits effectifs = intersection des droits et délégations de l'humain et des portées de l'agent.
- **Actions `high` et `critical`** : la plateforme répond `202` avec le code `APPROVAL_REQUIRED` et une ressource d'approbation. L'humain approuve depuis l'application ou son téléphone (flux CIBA de Keycloak), ou directement dans la session MCP (élicitation). **L'acceptation d'un devis vient toujours du client lui-même** (code à usage unique reçu sur son téléphone) : un agent IA ne peut pas la fabriquer.
- **Traçabilité** : chaque appel enregistre l'humain, l'agent, la chaîne de délégation, l'intention déclarée (en-tête facultatif `X-Agent-Intent`), l'outil MCP utilisé et l'identifiant de trace.
- **Protection** : quotas par agent, détection d'anomalies, révocation immédiate.

### 9.8 Serveur MCP

- **Implémentation** : application `agent-gateway` avec le serveur MCP de Spring AI (fondé sur le SDK Java MCP officiel), transport HTTP « streamable », autorisation OAuth conforme à la spécification MCP. Chaque outil appelle les APIs du cœur **avec le jeton de l'appelant** : jamais de droits supplémentaires.
- **Outils orientés tâches**, pas un outil par point d'accès ; annotations MCP (`readOnlyHint`, `destructiveHint`, `idempotentHint`, `openWorldHint`) ; résultats structurés accompagnés d'un court résumé en français ; erreurs transmises avec leurs pistes de résolution.

| Outil | Rôle | Risque | Approbation |
|---|---|---|---|
| `search_products`, `get_product_details` | Trouver un produit publié et en lire les garanties, formules, franchises, pièces | read | — |
| `explain_coverage` | Répondre à « suis-je couvert si… » à partir des conditions publiées, avec citations | read | — |
| `check_eligibility` | Éligibilité d'un risque, avec motifs | low | — |
| `find_customer`, `create_customer` | Rechercher ou créer un client | low | — |
| `create_quote`, `update_quote_risk`, `price_quote`, `compare_plans` | Construire et tarifer un devis | low | — |
| `list_required_documents`, `create_document_upload_link`, `get_document_status` | Pièces justificatives | low | — |
| `issue_quote`, `send_quote_to_customer` | Émettre et envoyer le devis | high | Confirmation de l'humain mandant |
| `request_customer_acceptance` | Envoyer au client la demande d'acceptation | high | Confirmation ; l'acceptation vient du client |
| `transfer_quote` | Transmettre un dossier à un agent souscripteur | high | Confirmation |
| `create_payment_request` | Déclencher la demande de paiement sur le téléphone du client | high | Confirmation |
| `bind_policy` | Émettre le contrat (P1) | critical | Approbation d'un agent souscripteur habilité |
| `get_policy`, `get_attestation`, `simulate_endorsement` | Consulter, simuler un avenant | read / low | — |
| `request_endorsement`, `request_cancellation` | Demander un avenant ou une résiliation | high | Confirmation, exécution selon délégation |
| `declare_claim`, `get_claim_status`, `add_claim_document` | Sinistres | high / read | Confirmation pour la déclaration |
| `create_product_draft`, `add_coverage`, `import_rate_table`, `run_product_tests`, `diff_product_versions` | Assistance à la Direction Technique sur des brouillons | low | — |
| `submit_for_legal_review` | Soumettre une version au juridique | critical | Confirmation du concepteur |

- **Jamais exposés aux agents IA au P0** : publication de produits, visa juridique, validation des paiements de sinistres, délégations, administration.
- **Ressources MCP** : `catalog://products/{code}`, `terms://{productCode}/{version}` (conditions générales), `glossary://terms`, `jurisdiction://{country}/rules`.
- **Prompts MCP** : `souscrire_assurance_auto`, `souscrire_assurance_moto`, `souscrire_mrh`, `declarer_sinistre`, `comparer_formules`, dérivés des workflows Arazzo.
- **Phasage** : outils `read` et `low` au P0 ; outils `high` et `critical` avec approbations au P1.

### 9.9 Workflows Arazzo

Les parcours multi-étapes sont décrits au format Arazzo : `souscription-auto`, `souscription-moto`, `souscription-mrh`, `transmission-courtier`, `renouvellement`, `declaration-sinistre`, `conception-produit`. Ils servent de documentation, de base aux prompts MCP, de guide pour les agents IA et de **tests de bout en bout automatisés**.

Extrait simplifié :

```yaml
arazzo: 1.0.1
info:
  title: Souscription assurance automobile
  version: 1.0.0
sourceDescriptions:
  - name: core
    url: /openapi/all.json
    type: openapi
workflows:
  - workflowId: souscriptionAuto
    summary: Du client au contrat émis, pièces validées et paiement confirmé
    inputs:
      type: object
      properties:
        phone: { type: string }
        productCode: { type: string }
        plan: { type: string }
    steps:
      - stepId: findCustomer
        operationId: searchParties
        requestBody:
          payload: { phone: $inputs.phone }
        outputs:
          partyId: $response.body#/items/0/id
      - stepId: createQuote
        operationId: createQuote
        requestBody:
          payload:
            partyId: $steps.findCustomer.outputs.partyId
            productCode: $inputs.productCode
            plan: $inputs.plan
        successCriteria:
          - condition: $statusCode == 201
        outputs:
          quoteId: $response.body#/id
      - stepId: priceQuote
        operationId: priceQuote
        parameters:
          - name: quoteId
            in: path
            value: $steps.createQuote.outputs.quoteId
        successCriteria:
          - condition: $statusCode == 200
      # Suite : pièces, émission du devis, acceptation du client, paiement, émission du contrat
```

### 9.10 Événements et webhooks

- Catalogue **AsyncAPI 3** ; enveloppe **CloudEvents 1.0** (`id`, `source`, `type` tel que `com.skyrocket.policy.issued`, `time`, `subject`, `data`).
- Abonnement par API (`POST /api/v1/webhook-subscriptions`) avec filtres par type et par périmètre.
- Signatures HMAC selon la convention *Standard Webhooks*, reprises avec temporisation, rejeu à la demande, livraison « au moins une fois » (les consommateurs dédoublonnent grâce à l'identifiant d'événement).

### 9.11 Principales ressources

| Domaine | Opérations principales |
|---|---|
| Catalogue | `GET /api/v1/catalog/products`, `GET /api/v1/catalog/products/{code}/versions/{version}`, `POST /api/v1/eligibility/check` |
| Usine à produits | `POST /api/v1/product-studio/products`, `POST …/products/{id}/versions`, `PUT …/versions/{v}/coverages/{code}`, `POST …/versions/{v}/rate-tables/import`, `POST …/versions/{v}/tests/run`, `POST …/versions/{v}/submit`, `POST …/versions/{v}/legal-review/approve`, `POST …/versions/{v}/legal-review/request-changes`, `POST …/versions/{v}/publish`, `POST …/versions/{v}/suspend`, `GET …/versions/{v}/diff` |
| Clients | `POST /api/v1/parties`, `POST /api/v1/parties/search`, `GET /api/v1/parties/{id}`, `POST /api/v1/parties/{id}/consents` |
| Devis | `POST /api/v1/quotes`, `PATCH /api/v1/quotes/{id}`, `POST …/{id}/price`, `GET …/{id}/premium-breakdown`, `POST …/{id}/issue`, `POST …/{id}/acceptance-requests`, `POST …/{id}/transfer`, `POST …/{id}/bind`, `POST /api/v1/quotes/simulate` |
| Pièces | `POST /api/v1/documents/upload-sessions`, `GET /api/v1/documents/{id}`, `GET /api/v1/documents/{id}/validation`, `POST /api/v1/documents/{id}/review-decisions` |
| Paiements | `POST /api/v1/payment-requests`, `GET /api/v1/payment-requests/{id}`, `POST /api/v1/cash-sessions`, `POST /api/v1/cash-sessions/{id}/close`, points d'entrée des notifications des fournisseurs |
| Contrats | `GET /api/v1/policies/{id}`, `GET /api/v1/policies/{id}/versions?asOf=`, `POST …/{id}/endorsements` (avec `dryRun`), `POST …/{id}/cancellations`, `POST …/{id}/renewals`, `GET …/{id}/attestation` |
| Vérification publique | `GET /verify/attestations/{id}` (page et JSON minimaux) |
| Sinistres | `POST /api/v1/claims`, `POST /api/v1/claims/{id}/coverage-check`, `POST …/{id}/reserves`, `POST …/{id}/payments`, `POST …/{id}/recoveries`, `POST …/{id}/close` |
| Distribution déléguée | `GET /api/v1/delegation-agreements/{id}`, `POST /api/v1/product-studio/products/{id}/versions/{v}/carrier-review/approve`, `GET /api/v1/bordereaux?type=premiums&period=`, `GET /api/v1/remittances` |
| Tâches | `GET /api/v1/tasks?assignee=me`, `POST /api/v1/tasks/{id}/complete` |
| Plateforme | `GET /api/v1/glossary`, `GET /api/v1/permissions/check`, `GET /api/v1/operations/{id}`, `POST /api/v1/webhook-subscriptions`, `GET /api/v1/approvals/{id}` |

### 9.12 Qualité « agent-ready » mesurée

- **Règles Spectral maison** bloquantes en intégration continue : `operationId` en camelCase verbe + nom, description d'au moins 80 caractères, exemples présents, toutes les réponses d'erreur documentées au format *Problem Details*, `x-agent-risk` obligatoire, en-tête `Idempotency-Key` déclaré sur les `POST` concernés, pagination par curseur sur les listes.
- **Tests de contrat** : génération de cas à partir des schémas (Schemathesis) et détection des ruptures entre versions (oasdiff).
- **Évaluation agentique** : une suite d'au moins 20 scénarios (« obtenir un devis Tiers Plus pour ce véhicule », « déclarer un bris de glace », « comprendre pourquoi l'émission est bloquée ») est exécutée par un agent IA qui ne dispose que de `llms.txt`, des contrats OpenAPI et du serveur MCP, sur le bac à sable. On mesure le taux de réussite, le nombre d'appels, les erreurs et les tentatives interdites (aucune ne doit aboutir). Seuil de non-régression en intégration continue (par exemple ≥ 90 % de réussite).
- **Portail développeurs** : documentation générée depuis les contrats, bac à sable, clés de test en libre-service (P1).

---

## 10. Modèle de données

### 10.1 Vue logique

```mermaid
erDiagram
  LEGAL_ENTITY ||--o{ PRODUCT : porte
  LEGAL_ENTITY ||--o{ DELEGATION_AGREEMENT : "confie ou recoit"
  DELEGATION_AGREEMENT ||--o{ BORDEREAU : "donne lieu a"
  PRODUCT ||--o{ PRODUCT_VERSION : versionne
  PRODUCT_VERSION ||--o{ PLAN : propose
  PLAN }o--o{ COVERAGE_DEF : compose
  COVERAGE_DEF }o--o{ CLAUSE : reference
  PRODUCT_VERSION ||--|| RATING_MODEL : tarife
  PARTY ||--o{ QUOTE : demande
  QUOTE ||--o{ QUOTE_REVISION : revise
  QUOTE_REVISION }o--|| PRODUCT_VERSION : fige
  QUOTE_REVISION ||--o{ RISK_OBJECT : couvre
  QUOTE ||--o| POLICY : devient
  POLICY ||--o{ POLICY_TERM : periodes
  POLICY ||--o{ POLICY_TRANSACTION : historise
  POLICY_TRANSACTION ||--|| POLICY_VERSION : produit
  POLICY_VERSION ||--o{ COVERAGE_INSTANCE : garantit
  POLICY ||--o{ INVOICE : quittance
  INVOICE ||--o{ PAYMENT_ALLOCATION : solde
  POLICY ||--o{ ATTESTATION : atteste
  POLICY ||--o{ CLAIM : sinistre
  CLAIM }o--|| POLICY_VERSION : "couverture a la date"
  CLAIM ||--o{ EXPOSURE : comprend
  EXPOSURE ||--o{ RESERVE : provisionne
  EXPOSURE ||--o{ CLAIM_PAYMENT : regle
  QUOTE ||--o{ DOCUMENT : justifie
  DOCUMENT ||--o{ DOCUMENT_CHECK : controle
```

### 10.2 Choix de modélisation

- **Partie polymorphe** : personne physique ou morale, identifiants multiples (type, pays émetteur, valeur, validité), contacts au format E.164, adresses souples (découpage administratif, texte libre, GPS, Plus Code), consentements datés.
- **Objets de risque** stockés en JSONB typé et validé par le schéma de la version de produit, avec colonnes de recherche extraites (plaque, VIN). Devis et contrats en conservent une **copie figée** : jamais de référence partagée modifiable.
- **Contrat** = en-tête, périodes (termes), transactions immuables et versions (photographie de l'état des garanties) : on sait « ce qui était couvert à la date X, tel que connu à la date Y ».
- **Instance de garantie** : plafonds et franchises retenus, composantes de prime, lignes de taxes.
- **Finances** : lignes de quittance (prime nette par garantie, accessoires, taxes, contributions), affectations des paiements aux quittances, lignes de commission.
- **Sinistre** rattaché à la version de contrat valide à la date de survenance.
- **Partage du risque** (coassurance, réassurance) : tables présentes dès le P0, écrans en P1/P2.
- Chaque agrégat porte `tenant_id`, `legal_entity_id`, un numéro de version (verrouillage optimiste) et ses métadonnées d'audit.

### 10.3 Schémas par module

| Schéma | Principales tables |
|---|---|
| `org` | `tenant`, `brand_theme`, `legal_entity`, `organization`, `intermediary`, `distribution_agreement`, `delegation_agreement`, `user_account`, `delegation` |
| `referential` | `country`, `currency`, `admin_division`, `vehicle_make`, `vehicle_model`, `usage_category`, `document_type`, `holiday`, `jurisdiction_pack` |
| `product` | `product`, `product_version`, `plan`, `coverage_def`, `limit_def`, `deductible_def`, `clause`, `questionnaire`, `document_requirement`, `uw_rule`, `test_case`, `review_comment`, `approval` |
| `rating` | `rating_model`, `rating_step`, `decision_table`, `decision_rule`, `compiled_model` |
| `party` | `party`, `person`, `organization_party`, `identifier`, `contact`, `address`, `consent`, `kyc_check`, `portal_account` |
| `quote` | `quote`, `quote_revision`, `risk_object`, `quote_coverage`, `rating_trace`, `referral`, `transfer`, `acceptance` |
| `policy` | `policy`, `policy_term`, `policy_transaction`, `policy_version`, `coverage_instance`, `risk_share`, `policy_commitment` |
| `billing` | `invoice`, `invoice_line`, `payment_request`, `payment`, `payment_allocation`, `merchant_account`, `cash_session`, `commission_line`, `collection_mandate`, `intermediary_account`, `remittance`, `premium_bordereau`, `accounting_entry` |
| `document` | `document`, `document_version`, `template`, `signature`, `evidence_package` |
| `docai` | `analysis`, `extraction`, `document_check`, `decision`, `review` |
| `attestation` | `attestation`, `attestation_stock_batch`, `stock_movement`, `carte_brune` |
| `claims` | `claim`, `claim_party`, `exposure`, `reserve`, `claim_payment`, `recovery`, `expert_mission`, `catastrophe_event`, `injury_assessment`, `claims_bordereau` |
| `task`, `notification`, `complaint` | Tâches, messages, réclamations |
| `audit` | `audit_event` (partitionnée, chaînée), `checkpoint` |
| `reporting` | Vues matérialisées et tables d'agrégats pour les tableaux de bord et les états réglementaires |

### 10.4 La bi-temporalité en pratique

Un avenant de changement de véhicule est saisi le 10 mars avec effet rétroactif au 1er mars. Un sinistre survient le 5 mars. La plateforme sait répondre à deux questions distinctes :

- *Quelle couverture s'appliquait le 5 mars d'après ce que l'on sait aujourd'hui ?* (le nouveau véhicule) ;
- *Quelle couverture s'appliquait le 5 mars d'après ce que l'on savait le 4 mars ?* (l'ancien véhicule).

C'est indispensable pour les litiges, la détection de fraude (avenant opportun après sinistre) et le reporting réglementaire à une date d'arrêté.

---

## 11. Packs juridictionnels

### 11.1 Contenu d'un pack

| Rubrique | Contenu |
|---|---|
| Identité | Code pays, régime (code national guinéen ou Code CIMA), devise et arrondis, langues, fuseau, formats de téléphone, découpage administratif, jours fériés (dont fêtes à date lunaire, à saisir chaque année) |
| Pièces | Types de pièces acceptés, règles de format et de contrôle, formats de plaques et de numéros |
| Règles légales | Prise d'effet et délais de paiement, délais minimaux de déclaration de sinistre, préavis de résiliation, procédure de non-paiement, garanties obligatoires par branche, tarif minimum RC et catégories d'usage, plafonds de commission, mentions légales et clauses obligatoires, délais de traitement des réclamations, exigences de la vente numérique, durées de conservation |
| Fiscalité | Catégories fiscales par branche et taux datés, contributions parafiscales, barème du coût de police, timbres |
| Documents | Modèles réglementaires (attestation), règles de numérotation |
| Intégrations | Fournisseurs de paiement et de messages, plateforme d'attestation, bureau Carte Brune, registres d'identité |
| Reporting | Modèles d'états réglementaires, codes de branche |
| Protection des données | Autorité, formalités, règles de transfert hors du pays |

### 11.2 Gouvernance

Un pack est **versionné et daté** comme un produit : la Direction Juridique est responsable du contenu légal, la Direction Technique des tarifs réglementés, l'Administration globale de l'activation. Chaque changement suit le même circuit (soumission, visa, publication) et s'applique à partir de sa date d'effet sans toucher aux contrats déjà émis.

### 11.3 Pack Guinée (P0)

| Élément | Valeur ou statut |
|---|---|
| Régime | Code des assurances, loi L/2016/034/AN du 28 juillet 2016 |
| Autorité | BCRG, Direction de la Supervision des Assurances |
| Distribution déléguée | Statut de SkyRocket (agent général ou délégataire), agrément et contenu de la convention avec l'assureur porteur : à confirmer avec la DSA ⚠️ |
| Devise | GNF, sans décimale ; total de chaque quittance arrondi à la centaine, écart sur une ligne d'arrondi (décision n°21) ; mode d'arrondi à confirmer ⚠️ |
| Fuseau | UTC+0 |
| Téléphone | +224, 9 chiffres |
| Langues | Français et anglais (décision n°14) ; la version française des documents fait foi ⚠️ |
| Prise d'effet et paiement | À confirmer ⚠️ (règle CIMA appliquée par défaut si l'avis juridique le valide) |
| Tarif RC réglementé et catégories | À collecter auprès de la Direction Technique et des textes en vigueur ⚠️ |
| Taxes et contributions | À collecter ⚠️ (aucun taux n'est présumé) |
| Attestation | Papier sécurisé prénuméroté, numérique à QR code et plateforme nationale (décision n°7) ; modèle réglementaire, sécurisation et API de la plateforme à confirmer ⚠️ |
| Carte Brune | Bureau national guinéen : modalités à confirmer ⚠️ |
| Protection des données | Loi L/2016/037/AN, décret D/2025/053 ; transferts hors du pays autorisés par la direction pour l'IA et la réplication (décisions n°3 et n°4) ; autorité compétente et formalités à confirmer ⚠️ |
| Pièces d'identité | CNI biométrique (et anciennes générations), passeport, carte d'électeur avec NPI (acceptabilité à confirmer ⚠️), titres de séjour |
| Découpage administratif | Régions, préfectures, sous-préfectures, communes ; communes de Conakry |
| Paiement | Orange Money, espèces, virement, chèque, carte bancaire, prélèvement, autres portefeuilles (lot 1) |
| Comptabilité | SkyRocket : SYSCOHADA révisé dans Odoo (§8.10) ; assureur porteur : sa propre comptabilité, alimentée par les bordereaux et les fichiers d'écritures ; facture électronique normalisée à vérifier ⚠️ |

Extrait de configuration (structure ; les valeurs marquées `TODO` seront saisies après validation) :

```yaml
jurisdiction: GN
version: "2027.1"
effectiveFrom: 2027-09-01
legalRegime: GN_CODE_ASSURANCES_2016
currency: { code: GNF, decimals: 0, rounding: { increment: 100, scope: INVOICE_TOTAL, mode: HALF_UP } }   # décision n°21 ; mode à confirmer ⚠️
timezone: UTC
languages: [fr, en]                       # décision n°14 ; le français fait foi ⚠️
phone: { countryCode: "+224", nationalLength: 9 }
coverEffect:
  requiresPaymentBeforeEffect: TODO        # ⚠️ avis juridique
  maxPaymentGraceDays: TODO
claims:
  minDeclarationDelayDays: TODO
taxes:
  - category: AUTO_RC
    rate: TODO
    effectiveFrom: 2027-09-01
policyFees:
  scale: TODO
mandatoryCoverages:
  AUTOMOBILE: [RC]
  DEUX_TROIS_ROUES: [RC]
attestation:
  formats: [SECURE_PREPRINTED_PAPER, DIGITAL_QR]   # décision n°7
  nationalPlatform: TODO                  # ⚠️ existence et API
digitalSales:
  evidenceSteps: [CONSENT, PRECONTRACTUAL_DOCS, ACCEPTANCE, SUBSCRIPTION_CONFIRMATION]
dataProtection:
  law: "L/2016/037/AN"
  crossBorderTransfer: { allowed: true, formalities: TODO }   # décisions n°3 et n°4 ; ⚠️ formalités
```

### 11.4 Packs Sénégal et Côte d'Ivoire (P1)

| Élément | Sénégal | Côte d'Ivoire |
|---|---|---|
| Régime | Code CIMA | Code CIMA |
| Assureurs partenaires | Porteurs de risque pour SkyRocket ou clients SaaS (décision n°2, rôle à préciser) | Idem |
| Prise d'effet | Article 13 (paiement préalable, délais dérogatoires encadrés) | Idem |
| Vente numérique | Règlement CIMA de 2024 | Idem |
| Tarif RC | Tarif minimum CIMA et catégories ⚠️ | Idem, tarif minimum rappelé par l'ASA-CI ⚠️ |
| Corporel | Livre II CIMA (calculateur P1) | Idem |
| Attestation | Dématérialisation à confirmer ⚠️ | Plateforme électronique de l'ASA-CI (QR code) ; pièces exigées à la souscription (carte grise, visite technique) ⚠️ |
| Données | Loi 2008-12, CDP (réforme en cours) | Loi 2013-450, ARTCI ⚠️ |
| Paiement | Wave, Orange Money, autres | Orange Money, MTN MoMo, Moov Money, Wave |
| Téléphone | +221, 9 chiffres | +225, 10 chiffres |

### 11.5 Référentiels à constituer

Marques et modèles de véhicules (avec genre et puissance usuelle), catégories d'usage réglementaires, barèmes de vétusté, table court terme, zones tarifaires et zones inondables, découpage administratif des trois pays, types de pièces et leurs règles, formats de plaques, liste des intermédiaires agréés, banques et opérateurs de paiement, experts et garages agréés, jours fériés, variantes de noms (§7.5).

---

## 12. Exigences non fonctionnelles

| Domaine | Exigence (P0, puis cible) |
|---|---|
| Disponibilité | 99,5 % au P0, 99,9 % ensuite ; maintenance hors heures ouvrées |
| Performance API | Lectures : 95e centile < 300 ms ; tarification : < 500 ms de bout en bout ; émission d'un contrat (hors paiement) : < 5 s |
| IA documentaire | Décision par pièce : 95e centile < 60 s (cible) |
| Frontend | Shell interactif en moins de 3 s sur un réseau 3G correct et un téléphone d'entrée de gamme ; budgets de poids du §8.5 |
| Capacité (décision n°22) | Environ 500 utilisateurs du back-office, 50 000 contrats et 200 000 pièces par an au P0 (hypothèses confirmées) ; croissance d'un facteur 10 sans refonte |
| Hors-ligne | Brouillons de devis et capture de pièces sans réseau, synchronisation automatique |
| Sécurité | OWASP ASVS niveau 2 (niveau 3 pour les paiements), authentification forte du back-office, chiffrement en transit et au repos |
| Données | RPO ≤ 15 min, RTO ≤ 4 h, y compris en cas de perte du site principal (bascule vers le cloud international) ; rétention conforme aux packs |
| Auditabilité | 100 % des actions métier journalisées dans l'audit chaîné ; tarification reproductible à l'identique |
| Accessibilité | WCAG 2.2 niveau AA ; français et anglais simples et clairs |
| Isolation des locataires | Aucune donnée d'un locataire accessible à un autre ; tests automatisés d'isolation à chaque livraison |
| Délais de service internes | Prise en charge des dossiers transmis par les courtiers et revue humaine des pièces : 72 h ; réclamations : 96 h (décision n°20) ; alertes et tableaux de bord de respect des délais |
| Internationalisation | Français et anglais au P0 (décision n°14) : écrans, notifications, documents ; messages vocaux en langues locales au P2 |
| Observabilité | Traces distribuées, objectifs de niveau de service et alertes sur les parcours critiques |
| Portabilité | Kubernetes standard ; aucun service propriétaire d'un cloud sans abstraction |
| Coûts | Budget d'IA par dossier et suivi FinOps mensuel |

---

## 13. Stratégie qualité et tests

| Niveau | Contenu | Outils |
|---|---|---|
| Unitaire | Domaine (règles, machines à états, calculs), composants React | JUnit, AssertJ, Vitest, Testing Library |
| Module | Chaque module isolé avec ses événements | Tests de modules Spring Modulith, ArchUnit |
| Intégration | Persistance, messagerie, adaptateurs | Testcontainers, simulateurs des fournisseurs |
| Contrat | Conformité à l'OpenAPI, ruptures, fuzzing | Spectral, oasdiff, Schemathesis, MSW côté frontend |
| Bout en bout | Parcours métier sur plusieurs microfrontends | Playwright, workflows Arazzo exécutés automatiquement |
| Performance | Charge, endurance, pics de fin de mois | Gatling ou k6 |
| Sécurité | Analyses statique, dynamique, des dépendances ; test d'intrusion | Outils SAST et SCA, OWASP ZAP, prestataire externe |
| Accessibilité | Contrôles automatiques et revue manuelle | axe, lecteurs d'écran |

**Tests propres à l'assurance**

- Non-régression tarifaire sur les devis de référence générés à partir des notes techniques (§4.3) ; tests des règles et des tables ; tests de propriétés.
- Documents générés : comparaison du texte et comparaison visuelle des PDF.
- Calendrier : horloge injectable pour simuler expirations, échéances, renouvellements et délais légaux.
- Bi-temporalité : avenants rétroactifs, sinistres pendant une suspension, annulations.
- Locataires : tests automatisés de non-fuite de données entre locataires et de respect des marques.
- Bilinguisme : complétude des traductions, mise en page des documents anglais, revue juridique des modèles traduits.
- IA : évaluations des pièces (§7.8), évaluation agentique (§9.12), exercices d'attaque (documents falsifiés, injection de consignes dans les images).
- Recette métier avec la Direction Technique, la Direction Juridique, l'assureur porteur, des agents, des courtiers, des gestionnaires sinistres et des clients (espace client) ; pilote terrain à Conakry.

**Définition de « terminé »** : code relu ; tests au vert ; contrat OpenAPI et exemples à jour, règles Spectral au vert ; événements documentés ; actions métier journalisées ; autorisations testées ; accessibilité vérifiée ; textes en français et en anglais relus ; métriques et traces en place ; démonstration validée par le responsable produit.

---

## 14. Organisation du dépôt

Monorepo unique, organisé ainsi :

```text
skyrocketinsurance/
├── README.md
├── docs/
│   ├── PLAN-DIRECTEUR.md          ← ce document
│   ├── adr/                       ← décisions d'architecture (ADR-0001…)
│   ├── domain/                    ← glossaire, cycles de vie, règles métier
│   ├── api-guidelines.md          ← règles des APIs agent-ready
│   └── jurisdictions/             ← notes réglementaires GN, SN, CI
├── contracts/                     ← source de vérité des interfaces
│   ├── openapi/                   ← un fichier par module
│   ├── asyncapi/                  ← événements
│   ├── arazzo/                    ← workflows
│   └── schemas/                   ← JSON Schemas (objets de risque, pièces)
├── backend/
│   ├── pom.xml                    ← POM parent : modules, versions, conventions de build (ADR-0023)
│   ├── mvnw                       ← wrapper Maven
│   ├── shared-kernel/             ← Money, identifiants, erreurs, événements
│   ├── core-platform/             ← application Spring Boot (monolithe modulaire)
│   │   └── src/main/java/…/{org,referential,product,rating,party,quote,policy,
│   │                         billing,document,docai,attestation,claims,task,
│   │                         notification,complaint,audit,reporting}/
│   ├── docai-worker/
│   └── agent-gateway/             ← serveur MCP et A2A
├── frontend/
│   ├── pnpm-workspace.yaml
│   ├── nx.json
│   ├── apps/
│   │   ├── shell/
│   │   ├── mfe-product-studio/
│   │   ├── mfe-subscription/
│   │   ├── mfe-policy/
│   │   ├── mfe-claims/
│   │   ├── mfe-docai-review/
│   │   ├── mfe-admin/
│   │   ├── mfe-analytics/
│   │   └── mfe-customer-portal/   ← espace client et souscription en ligne
│   └── packages/
│       ├── design-system/
│       ├── api-client/
│       ├── form-engine/
│       ├── auth/
│       ├── i18n/
│       └── telemetry/
├── jurisdiction-packs/            ← GN, SN, CI (configuration d'amorçage versionnée)
├── product-templates/             ← modèles Auto, Moto, MRH (amorçage)
├── infra/
│   ├── docker-compose/            ← environnement local complet
│   ├── helm/
│   ├── terraform/
│   ├── observability/
│   └── business-apps/             ← Odoo et Alfresco : déploiement, paramétrage, sauvegardes
├── tools/
│   ├── spectral/                  ← règles agent-ready
│   ├── agent-evals/               ← scénarios d'évaluation agentique
│   ├── docai-evals/               ← évaluations de l'IA documentaire
│   └── docs-site/                 ← génération du site GitHub Pages du plan
└── .github/workflows/             ← intégration continue, publication du plan (pages.yml)
```

---

## 15. Feuille de route

### 15.1 Principes

- **Tranches verticales** : chaque phase livre des parcours utilisables de bout en bout (écran, API, données, tests), démontrés toutes les deux semaines.
- **Chevauchement maîtrisé** : la souscription démarre dès que le catalogue sait publier un premier produit, et les sinistres dès qu'un contrat peut être émis.
- **Démarches longues lancées dès la phase 0** : convention de délégation avec l'assureur porteur et statut de SkyRocket auprès de la DSA ; comptes marchands et accès API Orange Money (assureur porteur et SkyRocket) ; prestataire de paiement par carte ; recrutement de la cinquième équipe et de l'administrateur des applications de gestion ; choix d'un intégrateur Odoo local ; compte WhatsApp Business vérifié, noms d'expéditeur SMS ; choix du datacenter local et du cloud de secours ; avis juridiques ; conception actuarielle des nouveaux produits ; collecte de pièces d'exemple.
- **Hypothèse de calendrier** : GO le 11 janvier 2027 (S1 = semaine du 11 janvier), cinq équipes (décision n°15). Les dates se décalent d'autant si le GO est donné plus tard.
- **Cinq équipes, deux lots** : les décisions de décembre 2026 élargissent le P0 (espace client et souscription en ligne, bilinguisme, intégrations, moyens de paiement, calculateur du corporel, distribution déléguée). La cinquième équipe, « Canaux et intégrations » (§15.4), permet de livrer au **lot 1**, environ 9 mois après le GO, tout le P0 sauf la souscription en ligne par le client, qui suit au **lot 2** environ 8 semaines plus tard. Le raccordement à la plateforme nationale d'attestation suit la disponibilité de son API.

### 15.2 Phases, livrables et critères de sortie

| Phase | Semaines | Livrables principaux | Critères de sortie |
|---|---|---|---|
| **0 — Cadrage et fondations** | S1–S4 | Points du §17.2 à échéance S4 tranchés ; convention de délégation avec l'assureur porteur ; avis juridiques (statut de SkyRocket, régime guinéen de prise d'effet, attestation, taxes, formalités de transfert hors du pays, signature électronique) ; démarches Orange Money, WhatsApp et SMS lancées ; ateliers terrain avec des agents, des courtiers et des gestionnaires à Conakry ; lancement de la conception actuarielle des nouveaux produits (étude de marché, notes techniques) ; collecte d'un échantillon de pièces anonymisées ; choix du datacenter local et du cloud de secours ; preuve de concept des logiciels de gestion (Odoo Community, Alfresco Community) avec l'expert-comptable (§8.10) ; monorepo, intégration continue, environnements, Keycloak ; squelette de bout en bout (shell → microfrontend → API → base) ; premières ADR ; règles d'API et Spectral ; amorce du design system | Points du §17.2 à échéance S4 tranchés ; convention de délégation signée ou datée ; squelette déployé en recette ; carnet de produit du P0 priorisé, estimé et réparti entre les cinq équipes et les deux lots ; logiciels de gestion choisis (ADR-0022) ; avis juridiques reçus ou datés |
| **1 — Socle et usine à produits** | S5–S14 | Locataires, marques, organisations, utilisateurs, rôles, délégations et convention de délégation ; référentiels ; méta-modèle produit ; moteur de tarification CEL et tables de décision (import et export Excel) ; tests et simulations ; circuit Direction Technique → Direction Juridique → assureur porteur → Administration ; Product Studio ; pack Guinée v0 ; audit chaîné ; corbeille de tâches ; découverte des APIs (`api-catalog`, `llms.txt`, OpenAPI) | Les trois nouveaux produits (Auto, Deux et trois-roues, MRH) configurés selon leurs notes techniques, retrouvant 100 % des devis de référence générés, et publiés en recette après les visas de la DT, de la DJ et de l'assureur porteur ; tarification par API en simulation |
| **2 — Souscription de bout en bout** | S11–S24 | Clients et KYC ; devis et révisions ; questionnaire dynamique ; transmission courtier → agent ; pièces et IA documentaire v1 (identité, permis, carte grise, photos) ; console de revue ; paiement Orange Money (comptes de l'assureur et du distributeur), caisse agence, virement et chèque ; émission (contrat, conditions particulières, quittance, attestation à QR code ou sur papier sécurisé) ; acceptation par code à usage unique et dossier de preuve ; SMS et WhatsApp ; espace client (contrats, attestations, paiements, pièces) ; écrans, notifications et documents en français et en anglais ; parcours mobile avec brouillons hors-ligne ; serveur MCP (outils `read` et `low`) ; workflows Arazzo | Souscription complète en recette, du besoin au contrat émis, paiement en bac à sable Orange Money ; IA documentaire ≥ 60 % de décisions automatiques et < 1 % de faux acceptés sur le jeu d'évaluation ; évaluation agentique ≥ 90 % |
| **3 — Gestion des contrats et sinistres** | S21–S32 | Avenants, suspensions, résiliations, remises en vigueur ; renouvellements et relances ; quittancement, encaissements, commissions, mandats d'encaissement des courtiers, reversements et bordereaux de l'assureur porteur ; carte bancaire, prélèvement et autres portefeuilles mobiles ; écritures comptables vers Odoo, prospects vers le CRM et versement des documents dans Alfresco ; stocks d'attestations ; réclamations ; déclaration de sinistre, vérification de garantie, provisions, expertise, règlements, recours simples, gestion simple et calculateur du corporel ; tableaux de bord | Cycle de vie complet testé avec voyage dans le temps (renouvellement, résiliation pour non-paiement, sinistre sur avenant rétroactif) ; écritures, états SYSCOHADA et bordereaux validés par la finance, l'expert-comptable et l'assureur porteur |
| **4 — Durcissement, pilote et généralisation** | S30–S39 | Tests de charge et d'endurance ; test d'intrusion externe ; exercices de restauration et de bascule vers le cloud de secours (plateforme et logiciels de gestion) ; objectifs de niveau de service et alertes ; procédures d'exploitation ; formation de tous les profils ; pilote à Conakry (par exemple deux agences et trois courtiers pendant quatre semaines) ; décision de généralisation | Aucune anomalie critique ou majeure ouverte ; objectifs de service tenus pendant deux semaines de pilote ; restauration et bascule réussies ; constats du test d'intrusion corrigés ; visa juridique ; personnes formées ; **mise en production en Guinée (lot 1 : tout le P0 sauf la souscription en ligne)** |
| **Lot 2 du P0** | S33–S47 (mise en production début décembre 2027) | Souscription en ligne par le client (parcours express RC, puis MRH), par l'équipe Canaux et intégrations ; plateforme nationale d'attestation si son API est disponible | Mêmes exigences de qualité qu'au lot 1 ; premiers contrats souscrits en ligne |
| **5 — Sénégal et Côte d'Ivoire** | ≈ 20 semaines après le lot 1 (préparation juridique pendant les phases 3 et 4) | Conventions avec les assureurs partenaires (porteurs ou clients SaaS) ; comptabilité des entités sénégalaise et ivoirienne dans Odoo, le cas échéant (SYSCOHADA, XOF) ; packs CIMA (article 13, règlement de 2024 sur la vente numérique, tarif minimum RC, corporel) ; XOF ; Wave, MTN MoMo, Moov Money ; plateforme d'attestation de l'ASA-CI ; Carte Brune par bureau national ; paramètres du Livre II dans le calculateur du corporel ; pièces sénégalaises et ivoiriennes dans l'IA documentaire ; formalités CDP et ARTCI ; outils MCP `high` et `critical` avec approbations | Premiers contrats émis à Dakar et à Abidjan |
| **6 — IARD Entreprises** | À planifier | Flottes automobiles, multirisque professionnelle, RC générale, bris de machine, marchandises transportées ; multi-sites ; visites de risque ; cotation et appels d'offres des courtiers ; écrans de coassurance et de réassurance | Premier contrat flotte et premier contrat multirisque professionnelle émis |

### 15.3 Calendrier indicatif

```mermaid
gantt
  title Calendrier indicatif (GO supposé le 11 janvier 2027)
  dateFormat YYYY-MM-DD
  axisFormat %m/%Y
  todayMarker off
  section Guinée
  Phase 0 Cadrage et fondations        :p0, 2027-01-11, 4w
  Phase 1 Socle et usine à produits    :p1, after p0, 10w
  Phase 2 Souscription de bout en bout :p2, 2027-03-22, 14w
  Phase 3 Contrats et sinistres        :p3, 2027-05-31, 12w
  Phase 4 Durcissement et pilote       :p4, 2027-08-02, 10w
  Mise en production lot 1             :milestone, golive, after p4, 0d
  Lot 2 du P0                          :l2, 2027-08-23, 15w
  Mise en production lot 2             :milestone, golive2, after l2, 0d
  section Extension
  Phase 5 Sénégal et Côte d’Ivoire     :p5, after p4, 20w
  Phase 6 IARD Entreprises (indicatif) :p6, after p5, 24w
```

Mise en production en Guinée visée vers la **mi-octobre 2027** pour le lot 1 (environ 9 mois après le GO, tout le P0 sauf la souscription en ligne) et **début décembre 2027** pour le lot 2 ; Sénégal et Côte d'Ivoire vers la **fin février 2028**.

### 15.4 Équipe proposée

| Équipe | Périmètre | Composition indicative |
|---|---|---|
| **Produit** | Usine à produits, tarification, packs juridictionnels, visa de l'assureur porteur, contenus bilingues | Responsable produit, référent technique, 3 développeurs backend, 2 frontend, 1 testeur ; un analyste tarifaire de la Direction Technique associé |
| **Distribution** | Clients, devis, transmission, pièces, paiements Orange Money, caisse, virement et chèque, émission | Responsable produit, référent technique, 3 backend, 2 frontend, 1 testeur, 1 designer UX |
| **Gestion et Sinistres** | Contrats, quittancement, commissions, mandats d'encaissement, reversements et bordereaux de l'assureur porteur, sinistres et calculateur du corporel, réclamations | Responsable produit, référent technique, 3 backend, 2 frontend, 1 testeur |
| **Canaux et intégrations** | Espace client et souscription en ligne ; carte bancaire, prélèvement et autres portefeuilles ; intégrations d'Odoo (comptabilité, ERP, CRM) et d'Alfresco (GED) ; plateforme nationale d'attestation | Responsable produit, référent technique, 2 backend, 2 frontend, 1 testeur |
| **Plateforme et IA** | Infrastructure (site local et secours dans le cloud), sécurité, identités, multi-locataire et marques, observabilité, IA documentaire, passerelle agents et MCP, hébergement et administration des logiciels de gestion | Référent technique, 2 ingénieurs plateforme, 2 ingénieurs IA, 1 backend, 1 administrateur des applications de gestion |
| **Transverse** | Cohérence d'ensemble et conduite du changement | Directeur de programme, architecte, designer UI, expert métier IARD, référent conformité et protection des données, responsable sécurité, responsable formation et accompagnement |

Environ 46 personnes : cinq équipes (décision n°15) et un administrateur des applications de gestion. Côté métier, la conception des nouveaux produits mobilise dès la phase 0 la Direction Technique, un actuaire (interne ou conseil) et l'assureur porteur ; la traduction juridique des modèles de documents en anglais est confiée à un traducteur spécialisé ; un intégrateur Odoo local et l'expert-comptable de SkyRocket accompagnent le paramétrage de la comptabilité.

### 15.5 Gouvernance du programme

| Instance | Fréquence | Rôle |
|---|---|---|
| Comité de pilotage | Mensuel | Arbitrages de périmètre, budget, calendrier, risques |
| Comité produit (DT, DJ, Administration) | Toutes les deux semaines | Priorités du catalogue, visas, calendrier de publication |
| Comité de la convention (SkyRocket et assureur porteur) | Mensuel | Produits portés, délégations, reversements, bordereaux, sinistralité |
| Revue d'architecture | Hebdomadaire | ADR, contrats d'API, dette technique |
| Démonstration de fin d'itération | Toutes les deux semaines | Validation par les métiers, retours du terrain |
| Comité IA | Mensuel | Résultats des évaluations, seuils de décision, incidents, coûts |
| Comité sécurité et conformité | Mensuel | Vulnérabilités, accès, protection des données, exigences réglementaires |

---

## 16. Risques et mitigations

| # | Risque | Probabilité | Impact | Mitigation |
|---|---|---|---|---|
| 1 | Règles guinéennes mal documentées ou en évolution (prise d'effet, attestation, taxes, tarif RC) | Élevée | Élevé | Avis juridiques en phase 0 ; packs datés et modifiables sans développement ; veille réglementaire ; contact avec la DSA de la BCRG |
| 2 | Formalités de transfert hors du pays (IA, réplication dans le cloud) non obtenues à temps ou contestées par une autorité | Moyenne | Élevé | Usage autorisé par la direction (décisions n°3 et n°4) ; formalités lancées dès la phase 0 ; minimisation, contrat de sous-traitance, conservation nulle ; repli sur un OCR auto-hébergé et sauvegardes dans le pays si une autorité l'exige |
| 3 | Pièces de mauvaise qualité (photos floues, documents anciens ou manuscrits) | Élevée | Moyen | Contrôle qualité dès la capture avec guidage ; revue humaine par exception ; enrichissement continu du jeu d'évaluation |
| 4 | Fraude documentaire ou sinistres frauduleux | Élevée | Élevé | Contrôles d'authenticité et de cohérence croisée ; signaux de fraude ; audit par échantillonnage ; gel des règlements suspects |
| 5 | Faux acceptés de l'IA documentaire (pièce invalide validée) | Moyenne | Élevé | « Le modèle lit, les règles décident » ; seuils prudents au démarrage ; audit de 2 à 5 % des décisions ; arrêt d'urgence de l'automatisation par type de pièce |
| 6 | Dépendance à Orange Money (délais d'ouverture, indisponibilités) | Moyenne | Élevé | Démarches dès la phase 0 (comptes de l'assureur porteur et de SkyRocket) ; caisse agence, virement et chèque ; réconciliation automatique ; carte bancaire, prélèvement et autres portefeuilles dès le lot 1 |
| 7 | Réseau mobile instable et terminaux d'entrée de gamme | Élevée | Moyen | Application mobile légère, brouillons hors-ligne, budgets de poids, liens SMS de secours |
| 8 | Faible adoption par les agents et les courtiers | Moyenne | Élevé | Co-conception sur le terrain ; ambassadeurs ; formation ; parcours rapides (RC express) ; commissions visibles en temps réel |
| 9 | Référentiels absents ou incomplets (marques et modèles, découpage, zones) | Élevée | Moyen | Constitution dès les phases 0 et 1 ; imports Excel ; saisie libre contrôlée puis normalisation |
| 10 | Configuration produit trop complexe pour la Direction Technique | Moyenne | Moyen | Modèles prêts à l'emploi ; copilote IA ; contrôles automatiques avant soumission ; accompagnement |
| 11 | Dérive du périmètre, déjà élargi par les décisions de décembre 2026 (espace client, bilinguisme, intégrations, moyens de paiement, calculateur) | Élevée | Élevé | Cinquième équipe dédiée aux canaux et aux intégrations ; souscription en ligne au lot 2 ; comité produit ; toute demande nouvelle est chiffrée et arbitrée |
| 12 | Incident de sécurité (fuite de données, comptes compromis, agent IA malveillant) | Moyenne | Élevé | Authentification forte, ASVS, test d'intrusion ; portées minimales ; approbations ; quotas et révocation immédiate des agents IA ; journalisation |
| 13 | Coûts ou latence de l'IA supérieurs aux prévisions ; évolution des modèles et des prix | Moyenne | Moyen | Budget par dossier ; traitement par lots ; mise en cache ; routage par difficulté ; interfaces indépendantes du fournisseur |
| 14 | Compétences rares (Java, React, IA, assurance, Odoo) ; recrutement de la cinquième équipe à temps | Moyenne | Élevé | Recrutement lancé dès le GO ; mélange d'équipes locales et de partenaires ; intégrateur Odoo local ; binômage ; documentation et ADR ; formation continue |
| 15 | Nouveaux produits sans historique de sinistralité : tarif inadapté (sous-tarification ou prix non compétitifs) | Moyenne | Élevé | Étude de marché et note technique actuarielle ; validation par l'assureur porteur ; marges de prudence ; suivi mensuel du ratio sinistres/primes par produit dès le pilote ; révision rapide du tarif, qui est une donnée versionnée |
| 16 | Agent IA tiers qui interprète mal les APIs ou tente des actions interdites | Moyenne | Moyen | Validation côté serveur ; simulation ; idempotence ; approbations ; délégations appliquées à l'agent comme à l'humain ; évaluation agentique continue |
| 17 | Dépendance à l'assureur porteur (convention signée tardivement, conditions restrictives, retrait) | Moyenne | Élevé | Convention négociée dès la phase 0, avec durée, préavis et restitution des données ; plateforme capable de changer d'assureur porteur au renouvellement ; trajectoire vers le statut d'assureur agréé |
| 18 | Statut de SkyRocket en Guinée (agent général ou délégataire) soumis à conditions : agrément, garantie financière, exclusivité | Moyenne | Élevé | Avis juridique et échanges avec la DSA dès la phase 0 ; demande d'agrément anticipée ; activité d'éditeur SaaS juridiquement séparée de l'activité de distribution |
| 19 | Fuite de données entre assureurs clients de l'offre SaaS, ou conflit d'intérêts avec l'activité de distribution | Faible | Élevé | Isolation stricte (RLS, clés par locataire) ; tests automatisés d'isolation ; accès de support tracé et consenti ; gouvernance séparée des deux activités ; audits externes |
| 20 | Disponibilité de l'hébergement local (électricité, connectivité, compétences) | Moyenne | Élevé | Critères de choix exigeants ; réplication continue et bascule vers le cloud international testée chaque trimestre ; supervision 24 h/24 |
| 21 | Charge d'administration des logiciels de gestion auto-hébergés (correctifs, montées de version, sauvegardes) ; modules de l'OCA publiés avec retard après chaque version d'Odoo ; fonctions déplacées vers l'édition payante d'Odoo | Moyenne | Moyen | Administrateur dédié et contrat de support avec un intégrateur local ; version d'Odoo retenue seulement quand les modules nécessaires sont publiés ; montées de version testées en recette avec OpenUpgrade ; mêmes outils de sauvegarde et de supervision que la plateforme ; données accessibles par API et exports standard (réversibilité) ; ERPNext en solution de repli |

---

## 17. Décisions pour le GO

Les 22 décisions demandées dans la version 0.1 ont été prises le 18 décembre 2026, puis complétées le même jour (corporel, canal direct, cinquième équipe, logiciels de gestion open source). Le §17.1 les reprend avec leurs conséquences dans le plan ; le §17.2 regroupe les points qui restent à préciser, dont toutes les questions marquées ❓ dans le document. Le développement démarre au GO.

### 17.1 Décisions prises

| # | Sujet | Décision | Conséquences dans le plan |
|---|---|---|---|
| 1 | Modèle d'affaires | D'abord agent général ou délégataire adossé à un assureur, et éditeur SaaS pour plusieurs assureurs ; possibilité de devenir assureur agréé une fois la maturité et la réputation acquises | Convention de délégation, visa de l'assureur porteur, bordereaux et reversements, locataires SaaS isolés ; le futur statut d'assureur agréé se traduira par une nouvelle entité, sans refonte (§2.2, §3.3, §4.4, §5.8) |
| 2 | Entités porteuses et agréments | Assureur porteur en Guinée ; partenaires au Sénégal et en Côte d'Ivoire | Assureur porteur mentionné sur tous les documents ; numérotation, comptabilité et reporting par entité (§3.3, §11.3, §11.4) |
| 3 | Hébergement | Hébergement local (ou régional) en premier, avec réplication dans un cloud international | Critères de choix du datacenter ; secours et sauvegardes dans le cloud (§8.6, §8.9, §16) |
| 4 | Modèle d'IA hébergé hors du pays | Autorisé pour l'ensemble des pièces et des données | Objectifs d'automatisation maintenus ; formalités légales toujours requises (§7.9, §16) |
| 5 | Produits et tarifs existants | Aucun : tous les produits sont nouveaux ; données de configuration et devis de référence à générer | Conception actuarielle dès la phase 0 ; devis de référence générés depuis la note technique (§4.3, §4.6, §15.2) |
| 6 | Reprise du portefeuille existant | Aucune | Pas de migration ; phase 4 allégée (§15.2) |
| 7 | Attestation automobile en Guinée | Papier sécurisé prénuméroté, numérique à QR code et plateforme nationale | Stocks papier, QR code, adaptateur de la plateforme nationale (§5.9, §8.7, §11.3) |
| 8 | Comptes marchands Orange Money | Portés par l'assureur, et par le distributeur en cas d'agrégation | Routage des paiements par compte, reversements, rapprochement (§5.4, §5.8) |
| 9 | Encaissement par les courtiers | Le client paie toujours l'assureur ; mandat d'encaissement pour certains courtiers | Comptes des courtiers mandatés, délais de reversement, plafonds d'encours (§3.1, §5.8) |
| 10 | Bonus-malus et antécédents | Remise commerciale simple | Ni bonus-malus ni relevé d'antécédents au P0 (§4.3, §4.6, §7.2) |
| 11 | Signature électronique | Code à usage unique et dossier de preuve au P0 ; signature qualifiée au P1 | Conforme au plan (§5.5) |
| 12 | Indemnisation du corporel | Gestion simple et calculateur au lot 1 ; règles du Code CIMA pour le Sénégal et la Côte d'Ivoire au P1 (confirmé) | Calculateur paramétrable alimenté par le régime guinéen ⚠️ dès le lot 1, paramètres du Livre II du Code CIMA au P1 (§6.6, §15.2) |
| 13 | Canal client direct | Espace client au lot 1, souscription en ligne au lot 2, WhatsApp conversationnel au P1 (confirmé) | Espace client sécurisé, souscription en ligne limitée aux produits ouverts au canal direct, assistant WhatsApp au P1 (§2.3, §5.1, §8.5) |
| 14 | Langues | Français et anglais | Écrans, notifications et documents bilingues dès le P0 ; version française de référence ⚠️ (§4.5, §5.5, §12) |
| 15 | Budget, équipe et date cible | Environ 9 mois ; cinq équipes (cinquième équipe confirmée) | Équipe « Canaux et intégrations » ; tout le P0 au lot 1 sauf la souscription en ligne ; environ 46 personnes ; Sénégal et Côte d'Ivoire vers fin février 2028 (§15.1 à §15.4) |
| 16 | Identité visuelle | Marque SkyRocket, et marque de l'assureur dans l'offre SaaS multi-assureurs | Thèmes par locataire, documents à double marque (§3.3, §5.5, §8.5) |
| 17 | Systèmes à intégrer | Comptabilité, ERP, CRM, gestion documentaire ; meilleures solutions open source, hébergées et administrées en interne | Odoo Community et modules de l'OCA (comptabilité SYSCOHADA, ERP, CRM), Alfresco Community (GED), preuve de concept en phase 0, intégrations au lot 1 (§8.7, §8.10) |
| 18 | Taxi-moto sans permis de catégorie A | Acceptation avec surprime ou franchise, avec engagement de régularisation sous un an | Règle d'ajustement, engagement signé, suivi à 12 mois, pas de renouvellement sans régularisation (§4.6, §5.7) |
| 19 | Moyens de paiement complémentaires | Carte bancaire, virement, chèque, prélèvement, autres portefeuilles | Tous ces moyens au lot 1 (§5.4, §5.8, §8.7) |
| 20 | Niveaux de service internes | Prise en charge d'un dossier transmis par un courtier : 72 h ; revue humaine des pièces : 72 h ; traitement des réclamations : 96 h | Délais des tâches, relances et escalades (§5.3, §5.10, §7.7, §12) |
| 21 | Arrondi des montants en GNF | À la centaine, sur le total | Total de chaque quittance arrondi, écart sur une ligne d'arrondi (§4.3, §5.8, §11.3) |
| 22 | Volumes cibles | Hypothèses du §12 confirmées (≈ 500 utilisateurs, 50 000 contrats et 200 000 pièces par an) | Dimensionnement confirmé (§12) |

### 17.2 Points à préciser

| # | Point | Pourquoi c'est important | Échéance |
|---|---|---|---|
| 1 | **Assureur porteur en Guinée** : identité et convention de délégation (produits, plafonds, rémunération, reversements, bordereaux, audit) | Visa des produits, flux financiers, mentions légales | S4 |
| 2 | **Statut de SkyRocket en Guinée** (agent général ou délégataire, agrément, garantie financière) ⚠️ | Conditions d'exercice | S4 |
| 3 | **Logiciels de gestion** : confirmer Odoo Community et Alfresco Community après la preuve de concept (plan SYSCOHADA et états financiers validés par l'expert-comptable, connexion Keycloak, API, restauration) ; choisir l'intégrateur local ; décider de la paie (module de l'OCA ou cabinet) | Intégrations du lot 1, recrutement de l'administrateur | S4 |
| 4 | **Datacenter local ou régional et cloud de secours** | Contrats, délais de mise à disposition | S4 |
| 5 | **Assureurs partenaires au Sénégal et en Côte d'Ivoire** : porteurs de risque pour SkyRocket ou clients SaaS | Packs et calendrier de la phase 5 | Avant la phase 5 |
| 6 | **Arrondi en GNF** : à la centaine la plus proche ou supérieure ; traitement comptable de l'écart | Tarification, comptabilité | S4 |
| 7 | **Décompte des délais de service** : heures ouvrées ou calendaires | Paramétrage des tâches et des escalades | S4 |
| 8 | **Documents en anglais** : langue qui fait foi et traduction juridique des modèles ⚠️ | Valeur des documents | S6 |
| 9 | **Prestataire de paiement par carte et banques partenaires** (virement, chèque, prélèvement) | Intégrations du lot 1 | S8 |
| 10 | **Plateforme nationale de l'attestation en Guinée** : existence, calendrier, API ⚠️ | Adaptateur | S6 |

---

## Annexes

### A. Glossaire et correspondance français ↔ anglais

Les APIs sont en anglais (noms de champs et de ressources) ; les écrans, documents et messages sont en français et en anglais (décision n°14). Le glossaire est aussi servi par `GET /api/v1/glossary`.

| Français | Anglais (API) | Remarque |
|---|---|---|
| Produit, version de produit | `product`, `productVersion` | |
| Formule | `plan` | Tiers, Tiers Plus, Tous Risques |
| Garantie | `coverage` | |
| Plafond, sous-plafond | `limit`, `subLimit` | |
| Franchise | `deductible` | |
| Clause, exclusion | `clause`, `exclusion` | |
| Règle de souscription | `underwritingRule` | |
| Renvoi (pour arbitrage) | `referral` | |
| Modèle tarifaire, table | `ratingModel`, `rateTable` | |
| Prime nette, accessoires, taxes, prime TTC | `netPremium`, `policyFee`, `taxes`, `totalPremium` | |
| Devis, révision de devis | `quote`, `quoteRevision` | |
| Émission | `issuance` (`issue`, `bind`) | Émettre un devis : `issue` ; émettre le contrat : `bind` |
| Contrat (police) | `policy` | |
| Période d'assurance | `policyTerm` | |
| Avenant | `endorsement` | |
| Suspension, remise en vigueur | `suspension`, `reinstatement` | |
| Résiliation | `cancellation` | |
| Renouvellement, échéance | `renewal`, `expiryDate` | |
| Quittance | `invoice` | Avis d'échéance et quittance |
| Encaissement | `payment` | |
| Commission | `commission` | |
| Attestation d'assurance | `attestation` | Certificat d'assurance automobile |
| Carte Brune CEDEAO | `brownCard` | |
| Souscripteur (preneur d'assurance) | `policyholder` | À ne pas confondre avec l'**agent souscripteur** (`underwriter`) |
| Assuré, bénéficiaire | `insured`, `beneficiary` | |
| Partie (personne physique ou morale) | `party` | |
| Intermédiaire, courtier | `intermediary`, `broker` | |
| Agent général, délégataire | `agent`, `delegatedUnderwriter` | |
| Pièce justificative | `document` | |
| Sinistre, déclaration de sinistre | `claim`, `firstNoticeOfLoss` | |
| Ligne de préjudice | `exposure` | Par victime ou par bien endommagé |
| Provision (réserve) | `reserve` | |
| Expertise, expert | `appraisal`, `appraiser` | |
| Règlement | `claimPayment` | |
| Recours | `recovery` | Subrogation |
| Coassurance, réassurance | `coinsurance`, `reinsurance` | |
| Pack juridictionnel | `jurisdictionPack` | |
| Délégation | `delegation` | Plafonds de pouvoir par utilisateur |
| Assureur porteur | `riskCarrier` | Assureur qui porte le risque des produits distribués par délégation |
| Convention de délégation | `delegationAgreement` | Mandat de souscription et de gestion confié par l'assureur porteur |
| Bordereau (de primes, de sinistres) | `bordereau` | Relevé périodique transmis à l'assureur porteur |
| Reversement | `remittance` | Primes reversées à l'assureur, nettes des commissions |
| Mandat d'encaissement | `collectionMandate` | Droit d'un courtier d'encaisser pour le compte de l'assureur |
| Compte marchand | `merchantAccount` | Compte de paiement mobile money ou carte d'une entité |
| Locataire | `tenant` | Client de la plateforme : SkyRocket ou un assureur de l'offre SaaS |
| Espace client | `customerPortal` | Libre-service et souscription en ligne |
| Engagement de régularisation | `policyCommitment` | Par exemple, obtenir un permis de catégorie A sous 12 mois |
| Écriture comptable | `journalEntry` | Envoyée à la comptabilité de SkyRocket (Odoo) par l'adaptateur |
| Versement en GED (archivage) | `archiveTransfer` | Document versé dans Alfresco avec sa durée de conservation |

### B. Exemple de configuration produit (Auto particulier, Guinée)

Extrait **illustratif** : la structure est celle proposée, les valeurs sont fictives et seront remplacées par celles de la note technique (décision n°5).

```yaml
product:
  code: AUTO-PART-GN
  name: Auto Particulier Guinée
  lineOfBusiness: AUTOMOBILE
  jurisdiction: GN
  legalEntity: ASSUREUR-GN            # entité porteuse (décision n°2)
  distributor: SKYROCKET-GN           # distributeur délégataire (décision n°1)
  carrierApprovalRequired: true       # visa de l'assureur porteur (§4.4)
  currency: GNF
  languages: [fr, en]                 # décision n°14
  durations: [P1M, P3M, P6M, P1Y]
  tacitRenewal: false
  installments: [ANNUAL, SEMI_ANNUAL, QUARTERLY]
version:
  number: "1.0"
  commercialStart: 2027-09-01
  quoteValidityDays: 30
target:
  segments: [PARTICULIER]
  channels: [AGENT, BROKER, DIRECT_ONLINE]   # souscription en ligne au lot 2
  zones: [GN-CONAKRY, GN-INTERIEUR]
riskObjectTypes:
  - code: VEHICLE
    schema: schemas/vehicle-gn.json
  - code: DRIVER
    schema: schemas/driver.json
plans:
  - code: TIERS
    coverages: { included: [RC, DEFENSE_RECOURS], optional: [INDIVIDUELLE_CONDUCTEUR, ASSISTANCE, PERSONNES_TRANSPORTEES, CARTE_BRUNE] }
  - code: TIERS_PLUS
    coverages: { included: [RC, DEFENSE_RECOURS, INDIVIDUELLE_CONDUCTEUR, BRIS_GLACES, INCENDIE, VOL], optional: [AVANCE_RECOURS, ASSISTANCE, PERSONNES_TRANSPORTEES, CARTE_BRUNE] }
  - code: TOUS_RISQUES
    coverages: { included: [RC, DEFENSE_RECOURS, INDIVIDUELLE_CONDUCTEUR, BRIS_GLACES, INCENDIE, VOL, DOMMAGES_TOUS_ACCIDENTS, AVANCE_RECOURS, ASSISTANCE], optional: [PERSONNES_TRANSPORTEES, CARTE_BRUNE] }
coverages:
  - code: VOL
    label: Vol et tentative de vol
    indemnityBasis: VALEUR_VENALE
    limits:
      - { kind: PER_CLAIM, expression: "risk.vehicle.marketValue" }
      - { kind: SUB_LIMIT, label: Accessoires, amount: "2000000" }
    deductibles:
      - { kind: PERCENT_OF_LOSS, rate: 0.10, min: "250000" }
    conditions: [ANTIVOL_SI_VALEUR_SUPERIEURE_AU_SEUIL]
    taxCategory: AUTO_DOMMAGES
    clauses: [CL-VOL-001, CL-EXCL-CLES-SUR-CONTACT]
underwritingRules:
  - code: DRIVER_MINOR
    effect: EXCLUSION
    when: "driver.age < 18"
    message: "Le conducteur doit être majeur."
  - code: HIGH_VALUE_REFERRAL
    effect: RENVOI
    when: "risk.vehicle.marketValue > 150000000"
    delegationLevel: 2
    message: "Véhicule de forte valeur : arbitrage d'un souscripteur de niveau 2."
  - code: NOVICE_DRIVER
    effect: AJUSTEMENT
    when: "driver.licenseYears < 2"
    action: { addDeductible: FRANCHISE_CONDUCTEUR_NOVICE }
  - code: OLD_VEHICLE_ALL_RISKS
    effect: EXCLUSION
    when: "plan.code == 'TOUS_RISQUES' && risk.vehicle.ageYears > 10"
    message: "Tous Risques réservé aux véhicules de 10 ans au plus."
documentRequirements:
  - { type: IDENTITY, alternatives: [CNI_GN, PASSPORT, CARTE_ELECTEUR_GN], for: POLICYHOLDER, at: BEFORE_ISSUE }  # carte d'électeur : à confirmer ⚠️
  - { type: VEHICLE_REGISTRATION, for: VEHICLE, at: BEFORE_ISSUE }
  - { type: DRIVING_LICENCE, for: DRIVER, at: BEFORE_ISSUE }
  - { type: VEHICLE_PHOTOS, for: VEHICLE, at: BEFORE_ISSUE, when: "plan.code != 'TIERS'" }
rating:
  steps:
    - { type: TABLE, id: rc_base, table: RC_BASE_GN, keys: [usageCategory, fiscalPower, energy] }
    - { type: COEFFICIENTS, id: rc_factors, factors: [zone, driverAge, licenseYears] }
    - { type: FORMULE, id: vol, expression: "risk.vehicle.marketValue * rates.vol" }
    - { type: AJUSTEMENT, id: discount, maxRateFromDelegation: true }
    - { type: PLANCHER, id: rc_minimum, source: JURISDICTION_PACK }
    - { type: DUREE, id: short_term, table: COURT_TERME_GN }
    - { type: FRAIS, id: policy_fee, source: JURISDICTION_PACK }
    - { type: TAXES, id: taxes, source: JURISDICTION_PACK }
    - { type: ARRONDI, id: rounding, source: JURISDICTION_PACK }
  goldenTests: tests/auto-part-gn/*.yaml
```

### C. Exemple d'appels par un agent IA

Un agent IA agissant pour un agent souscripteur (mode B) prépare un devis. Les identifiants et montants sont fictifs.

**1. Découverte**

```http
GET /.well-known/api-catalog HTTP/1.1
Host: api.skyrocket.example
Accept: application/linkset+json
```

```json
{
  "linkset": [
    {
      "anchor": "https://api.skyrocket.example/api/v1",
      "service-desc": [ { "href": "https://api.skyrocket.example/openapi/all.json", "type": "application/vnd.oai.openapi+json" } ],
      "service-doc":  [ { "href": "https://api.skyrocket.example/llms.txt", "type": "text/markdown" } ]
    }
  ]
}
```

**2. Création du devis**

```http
POST /api/v1/quotes HTTP/1.1
Host: api.skyrocket.example
Authorization: Bearer <jeton délégué>
Idempotency-Key: 0193f6d4-1a2b-7c3d-8e4f-5a6b7c8d9e0f
X-Agent-Intent: Devis auto Tiers Plus demandé par le client au guichet
Content-Type: application/json

{
  "partyId": "0193f6d1-0b2c-7d3e-9f40-a1b2c3d4e5f6",
  "productCode": "AUTO-PART-GN",
  "plan": "TIERS_PLUS",
  "effectiveDate": "2027-05-01",
  "duration": "P1Y",
  "riskObjects": [
    { "type": "VEHICLE", "data": { "plate": "RC-1234-A", "make": "TOYOTA", "model": "COROLLA", "firstRegistration": "2019-03-15", "fiscalPower": 7, "energy": "ESSENCE", "usageCategory": "PROMENADE_AFFAIRES", "marketValue": { "amount": "95000000", "currency": "GNF" } } },
    { "type": "DRIVER", "data": { "partyRef": "0193f6d1-0b2c-7d3e-9f40-a1b2c3d4e5f6", "licenseDate": "2014-06-02", "licenseCategory": "B" } }
  ]
}
```

Réponse `201 Created` avec l'en-tête `Location` et un corps qui expose l'action suivante disponible (`_templates.price`).

**3. Tarification** : `POST /api/v1/quotes/{id}/price` renvoie la prime détaillée ([§9.4](#94-réponses-auto-descriptives)) et le lien vers la trace de calcul.

**4. Émission du devis (action `high`)**

```http
POST /api/v1/quotes/0193f6d2-7c4e-7a1b-9e43-5c2d8f0a9b11/issue HTTP/1.1
Authorization: Bearer <jeton délégué>
Idempotency-Key: 0193f6d5-2b3c-7d4e-9f50-6a7b8c9d0e1f
If-Match: "rev-3"
```

```http
HTTP/1.1 202 Accepted
Location: /api/v1/approvals/0193f6d6-3c4d-7e5f-8a61-7b8c9d0e1f2a
Content-Type: application/json

{
  "code": "APPROVAL_REQUIRED",
  "message": "L'émission du devis doit être confirmée par l'agent souscripteur mandant.",
  "approval": {
    "id": "0193f6d6-3c4d-7e5f-8a61-7b8c9d0e1f2a",
    "status": "PENDING",
    "action": "issueQuote",
    "expiresAt": "2027-04-12T10:15:00Z",
    "_links": { "self": { "href": "/api/v1/approvals/0193f6d6-3c4d-7e5f-8a61-7b8c9d0e1f2a" } }
  }
}
```

L'agent IA suit l'approbation (lecture de la ressource ou flux SSE). Une fois l'émission confirmée, il propose l'étape suivante lue dans `_templates` : demander l'acceptation du client, qui la donnera lui-même par code à usage unique.

### D. Exemple de définition d'outil MCP

```json
{
  "name": "price_quote",
  "title": "Tarifer un devis",
  "description": "Calcule la prime d'un devis existant à partir du risque déclaré et de la formule choisie. À appeler après toute modification du risque ou des options. Ne crée aucune obligation pour le client. Renvoie la prime nette, les frais, les taxes, la prime totale en GNF ou XOF, les règles déclenchées (renvoi, ajustement) et la liste des pièces encore exigées.",
  "inputSchema": {
    "type": "object",
    "properties": {
      "quoteId": { "type": "string", "format": "uuid", "description": "Identifiant du devis" },
      "discountRate": { "type": "number", "minimum": 0, "maximum": 1, "description": "Remise commerciale souhaitée, bornée par la délégation de l'utilisateur mandant" }
    },
    "required": ["quoteId"]
  },
  "annotations": {
    "title": "Tarifer un devis",
    "readOnlyHint": false,
    "destructiveHint": false,
    "idempotentHint": true,
    "openWorldHint": false
  },
  "_meta": {
    "com.skyrocket/risk": "low",
    "com.skyrocket/requiresApproval": false,
    "com.skyrocket/operationId": "priceQuote"
  }
}
```

Pour `bind_policy` (P1), les mêmes champs portent `"com.skyrocket/risk": "critical"` et `"com.skyrocket/requiresApproval": true`, avec `openWorldHint: true` puisque l'outil déclenche l'envoi de documents au client et, selon le pays, l'enregistrement de l'attestation sur une plateforme externe.

### E. Traçabilité des exigences

| Exigence exprimée | Où elle est traitée |
|---|---|
| Deux concepts dans le même dépôt et la même application | §0.2, §2.1, §8.1, §14 |
| Six profils (DT, DJ, Administration, agents, courtiers, gestionnaires de sinistres) | §3.1 à §3.6 |
| Concevoir, construire, configurer et assembler des produits (marché, cible, garanties, franchises, limites, clauses) | §4.1 à §4.8 |
| Validation juridique après soumission, publication par l'Administration | §4.4, §4.5, §3.6 |
| Souscription : besoin, risque, informations complémentaires, tarification, devis, validation, reprise, contractualisation | §5.1 à §5.6 |
| Courtier jusqu'à la contractualisation, puis transmission à un agent | §5.1, §5.3 |
| Mise en gestion et cycle de vie complet du devis et du contrat | §5.2, §5.6 à §5.11 |
| Gestion des sinistres déclarés sur le contrat | §6 |
| Pièces, lecture automatique et validation par des agents IA sans intervention humaine | §7 |
| IARD Particuliers (auto, moto, habitation) d'abord, IARD Entreprises ensuite sans choix bloquant | §2.2, §2.4, §4.6, §10.2, §15 |
| Frontend React en microfrontends | §8.5 |
| Backend Java, Spring, Spring Boot | §8.3, §8.4 |
| PostgreSQL | §8.6, §10 |
| APIs autoportantes, découvrables et utilisables par des agents IA | §9 |
| Guinée en P0, Sénégal et Côte d'Ivoire ensuite | §1, §11, §15 |
| Commits réguliers sur une branche dédiée | Branche `claude/peaceful-hypatia-xu5w9m` |
| Plan publié sur une page GitHub par une action GitHub | §14 (`tools/docs-site`, `.github/workflows/pages.yml`) |
| Décisions de la direction du 18 décembre 2026 et leurs confirmations | §17.1, puis les sections citées dans le tableau |
| Comptabilité, ERP, CRM et GED open source, hébergés et administrés en interne | §8.10, §8.7, §16, §17.1 |

### F. ADR initiales

| N° | Décision d'architecture |
|---|---|
| ADR-0001 | Monolithe modulaire (Spring Modulith) et deux processus spécialisés |
| ADR-0002 | Contract-first OpenAPI 3.1, règles Spectral et extensions `x-agent-*` |
| ADR-0003 | Produit configuré comme une donnée versionnée et immuable |
| ADR-0004 | CEL pour les expressions et tables de décision inspirées de DMN (rédigée avec l'incrément 1B) |
| ADR-0005 | Packs juridictionnels datés (rédigée avec l'incrément 1C) |
| ADR-0006 | Contrats bi-temporels et transactions immuables (rédigée avec l'incrément 3A) |
| ADR-0007 | Multi-locataire par colonne et sécurité au niveau des lignes de PostgreSQL |
| ADR-0008 | Keycloak pour l'identité, OAuth 2.1, échange de jetons et CIBA |
| ADR-0009 | HAL-FORMS pour les actions possibles et RFC 9457 pour les erreurs |
| ADR-0010 | Idempotence, ETag et opérations longues |
| ADR-0011 | Serveur MCP dans une passerelle dédiée, sans droits propres |
| ADR-0012 | Chaîne d'IA documentaire : « le modèle lit, les règles décident » |
| ADR-0013 | Abstraction du fournisseur de modèles et politique de données |
| ADR-0014 | Microfrontends avec Module Federation 2 et design system partagé |
| ADR-0015 | Messagerie RabbitMQ, CloudEvents et boîte d'envoi transactionnelle |
| ADR-0016 | Moteur de tâches interne plutôt qu'un moteur BPMN au P0 |
| ADR-0017 | Génération des documents en PDF/A et dossier de preuve |
| ADR-0018 | Hébergement local et réplication continue dans un cloud international |
| ADR-0019 | Distribution déléguée : convention, visa de l'assureur porteur, bordereaux et reversements |
| ADR-0020 | Thèmes et double marque par locataire |
| ADR-0021 | Internationalisation français-anglais des écrans, des notifications et des documents |
| ADR-0022 | Logiciels de gestion open source hébergés en interne : Odoo Community et modules de l'OCA (comptabilité, ERP, CRM), Alfresco Community (GED) |
| ADR-0023 | Maven pour le build du backend (remplace Gradle) |
| ADR-0024 | Journal d'audit chaîné par locataire |
| ADR-0025 | Tables de décision en Excel et non-régression entre versions |
| ADR-0026 | Référentiels communs en listes de codes, tenus par classeur Excel |
| ADR-0027 | Remises bornées, court terme, fractionnement et échéancier dans le modèle tarifaire |

Les ADR rédigées sont dans `docs/adr/` (index et modèle).

### G. Indicateurs de pilotage

| Domaine | Indicateurs |
|---|---|
| Usine à produits | Délai de conception à publication ; nombre d'allers-retours avec la Direction Juridique ; couverture des tests tarifaires |
| Souscription | Délai du premier contact à l'émission ; taux de transformation des devis ; part des souscriptions sans ressaisie ; part réalisée par les courtiers |
| IA documentaire | Taux de décisions automatiques ; faux acceptés et faux rejets ; délai de décision ; coût par dossier |
| Paiements | Délai de confirmation ; taux d'échec ; écarts de réconciliation |
| Portefeuille | Primes émises ; taux de renouvellement ; résiliations pour non-paiement |
| Sinistres | Délai de déclaration à règlement ; coût moyen ; part des sinistres réglés sans expertise ; taux de réouverture ; fraude détectée |
| Clients | Réclamations et délais de traitement ; satisfaction après souscription et après sinistre |
| Agents IA | Taux de réussite des scénarios ; appels refusés ; approbations demandées et accordées |
| Distribution déléguée | Respect des plafonds de délégation ; délais de reversement à l'assureur porteur ; écarts sur les bordereaux |
| Niveaux de service | Part des dossiers de courtiers pris en charge et des pièces revues en moins de 72 h ; part des réclamations traitées en moins de 96 h |
| Canal direct | Part des souscriptions en ligne ; taux d'abandon par étape du parcours |
| Logiciels de gestion | Écritures rejetées par la comptabilité ; délai de clôture mensuelle ; documents en attente de versement dans la GED |
| Exploitation | Disponibilité ; temps de réponse ; incidents ; coûts d'infrastructure et d'IA |

### H. Sources consultées

Les points réglementaires et de marché de ce plan ont été recherchés dans les sources ci-dessous à la date du document. Ce qui reste marqué ⚠️ doit être confirmé par la Direction Juridique ou un conseil local avant tout paramétrage.

**Guinée**

- [Code des assurances de la République de Guinée, loi L/2016/034/AN (BCRG)](https://www.bcrg-guinee.org/wp-content/uploads/2025/02/Code-des-assurances.pdf)
- [Communiqué de la BCRG concernant SONAG et MUTRAGUI (février 2025)](https://www.bcrg-guinee.org/wp-content/uploads/2025/02/Communique-SONAG-MUTRAGUI.pdf)
- [L'obligation d'assurance en Guinée (Guinéenews, février 2019)](https://guineenews.org/2019/02/28/pourquoi-sassure-t-on-que-de-recriminations-a-lencontre-de-cette-obligation/)
- [Loi L/2016/037/AN relative à la cybersécurité et à la protection des données à caractère personnel (base législative de l'OMS)](https://extranet.who.int/cpcd/health-legislation/loi-2016037an-relative-la-cyber-securite-et-la-protection-des-donnees-caractere)
- [Protection des données en Guinée (DLA Piper)](https://www.dlapiperdataprotection.com/index.html?c=GN&t=law)
- [Protection des données en Guinée (DataGuidance)](https://www.dataguidance.com/jurisdiction/guinea)
- [Carte d'identité biométrique gratuite : les nouvelles règles (Guinéenews, mars 2025)](https://guineenews.org/2025/03/27/carte-didentite-gratuite-en-guinee-ce-quil-faut-savoir-sur-les-nouvelles-regles/)
- [Gratuité de la carte nationale biométrique décrétée (AllAfrica, février 2025)](https://fr.allafrica.com/stories/202502030414.html)
- [Orange Finances Mobiles Guinée (GSMA)](https://www.gsma.com/mobilefordevelopment/m/orange-finances-mobiles-guinee/)
- [Coris rejoint le marché du mobile money en Guinée (Osiris)](https://www.osiris.sn/guinee-coris-rejoint-le-marche-du-mobile-money.html)
- [Marché des opérateurs mobiles en Guinée (Mordor Intelligence)](https://www.mordorintelligence.com/fr/industry-reports/guinea-telecom-mno-market)

**Zone CIMA (Sénégal, Côte d'Ivoire)**

- [Code des assurances CIMA, édition 2019](https://cima-afrique.org/wp-content/uploads/2023/06/CODE-CIMA-2019.pdf)
- [Modalités d'application de l'article 13 du Code CIMA, séminaire de 2011 (FANAF)](https://fanaf.org//article_ressources/file/2011_support_seminaire_modalites_application_article-13_bis.pdf)
- [La CIMA adopte un règlement sur la distribution et la gestion du contrat d'assurance par voie numérique (Droit Médias Finance)](https://droitmediasfinance.com/index.php/actualites/droit-des-assurances/716-assurtech-cima-la-cima-adopte-enfin-un-reglement-sur-la-distribution-et-la-gestion-du-contrat-dassurance-par-voie-numerique-et-electronique)
- [Note de la CIMA sur l'assurance électronique (février 2023)](https://cima-afrique.org/wp-content/uploads/2023/02/Note_Electronic_Insurance_022023.pdf)
- [Contrats d'assurance : la dématérialisation en marche (L'Essentiel Droits africains des affaires, 2024)](https://www.labase-lextenso.fr/l-essentiel-droits-africains-des-affaires/2024-n8/contrats-d-assurance-la-dematerialisation-en-marche-DAA202m8)
- [Catégories d'assurance automobile et principes de tarification en zone CIMA (Mémoire Online)](https://www.memoireonline.com/01/19/10550/m_Categories-d-assurances-automobiles-et-principes-de-tarification--l-Ugan-agence-de-Maradi14.html)
- [Accidents de la circulation : préjudices indemnisables (Trésor public de Côte d'Ivoire)](https://tresor.gouv.ci/tres/wp-content/uploads/2018/01/ACCIDENT-DE-LA-CIRCULATION-PREJUDICES-INDEMNISABLES-v3.pdf)

**Carte Brune CEDEAO**

- [Carte Brune : Dakar accélère la réforme et le passage au numérique dès janvier 2027 (Financial Afrik, octobre 2026)](https://www.financialafrik.com/2026/10/20/carte-brune-de-la-cedeao-dakar-accelere-la-reforme-et-le-passage-au-numerique-des-janvier-2027/)
- [Deuxième réunion de zone 2025 de la Carte Brune à Dakar (AllAfrica, août 2025)](https://fr.allafrica.com/stories/202508070527.html)
- [Entrée en vigueur de la Carte Brune au Sénégal (Financial Afrik, 2016)](https://www.financialafrik.com/2016/11/09/entretien-avec-mouhamadou-moustapha-noba-sur-lentree-en-vigueur-de-la-carte-brune-de-la-cedeao/)

**Côte d'Ivoire**

- [Digitalisation de l'attestation d'assurance automobile en Côte d'Ivoire (Atlas Magazine)](https://atlas-mag.net/fr/articles/digitalisation-de-lattestation-dassurance-automobile-en-cote-divoire)
- [Plateforme de gestion des attestations d'assurance automobile en Côte d'Ivoire (Atlas Magazine)](https://atlas-mag.net/fr/articles/developpement-dune-plateforme-de-gestion-des-attestations-dassurance-automobile-en-cote)
- [Digitalisation de l'assurance automobile : impacts et avantages (Digital Mag CI)](https://digitalmag.ci/cote-divoire-digitalisation-de-lassurance-automobile-impacts-et-avantages/)
- [Numérisation des attestations d'assurance automobile au 1er janvier 2023 (KOACI)](https://www.koaci.com/article/2022/10/18/cote-divoire/societe/cote-divoire-comment-va-se-faire-la-numerisation-des-attestations-dassurance-automobile-a-partir-du-1er-janvier-2023_164018.html)
- [Communication de l'ASACI sur la digitalisation (FANAF, 2024)](https://fanaf.org/wp-content/uploads/2024/11/ASACI_COMMUNICATION-SUR-LA-DIGITALISATION.pdf)
- [Refus d'assurance pour des véhicules non mutés (Abidjan.net)](https://news.abidjan.net/articles/721506/cote-divoire-interdiction-de-lassurance-automobile-a-un-millier-de-vehicules-pour-refus-de-mutation)
- [Hausse des primes et nouvelle plateforme de souscription (Afrique-sur7 ; source unique, à confirmer ⚠️)](https://www.afrique-sur7.fr/assurance-auto-cote-divoire-hausse-prime-asa-ci)
- [Loi n°2013-450 relative à la protection des données à caractère personnel (AFAPDP)](https://www.afapdp.org/wp-content/uploads/2018/05/Cote-Ivoire-LOI-SUR-LA-PROTECTION-DES-DONNEES-A-CARACTERE-PERSONNEL.pdf)
- [Orange intègre l'assurance automobile Baloon dans Max it (Capmad)](https://www.capmad.com/article/orange-integre-lassurance-automobile-baloon-dans-sa-super-app-max-it-en-cote-divoire)

**Sénégal**

- [Le Sénégal va réviser la loi sur la protection des données personnelles (Osiris)](https://www.osiris.sn/le-senegal-va-reviser-la-loi-sur-la-protection-des-donnees-personnelles.html)
- [La CDP resserre l'étau sur la conformité des entreprises et la finance digitale (AllAfrica, novembre 2026)](https://fr.allafrica.com/stories/202611240540.html)
- [Usage de l'intelligence artificielle : la CDP met en garde (AllAfrica, octobre 2025)](https://fr.allafrica.com/stories/202510080510.html)

**Logiciels de gestion open source**

- [Module OHADA d'Odoo 19 : plan SYSCOHADA révisé pour les 17 pays de l'OHADA (`l10n_syscohada`)](https://github.com/odoo/odoo/blob/19.0/addons/l10n_syscohada/__manifest__.py)
- [Localisations fiscales d'Odoo 19](https://www.odoo.com/documentation/19.0/fr/applications/finance/fiscal_localizations.html)
- [API externe JSON-2 d'Odoo 19](https://www.odoo.com/documentation/19.0/developer/reference/external_api.html)
- [Notes de version d'Odoo 20 (septembre 2026)](https://www.odoo.com/odoo-20-release-notes)
- [Modules d'authentification de l'OCA, dont `auth_oidc`](https://github.com/OCA/server-auth)
- [États comptables de l'OCA (`account_financial_report`)](https://github.com/OCA/account-financial-reporting)
- [OpenUpgrade, montées de version d'Odoo Community (OCA)](https://github.com/OCA/OpenUpgrade)
- [Plan SYSCOHADA de la Guinée dans ERPNext 16](https://github.com/frappe/erpnext/blob/version-16/erpnext/accounts/doctype/account/chart_of_accounts/verified/gn_plan_comptable.json)
- [ERPNext et PostgreSQL : état de la prise en charge (forum Frappe)](https://discuss.frappe.io/t/is-erpnext-officially-supported-with-postgresql/163329)
- [Plan SYSCOHADA du Sénégal dans Dolibarr](https://github.com/Dolibarr/dolibarr/blob/develop/htdocs/install/mysql/data/llx_accounting_account_sn.sql)
- [Authentification OIDC dans EspoCRM](https://docs.espocrm.com/administration/oidc)
- [Authentification unique dans Twenty](https://docs.twenty.com/user-guide/permissions-access/capabilities/sso-configuration)
- [Notes de version d'Alfresco Community 26.1 (Hyland)](https://connect.hyland.com/t5/alfresco-blog/alfresco-community-edition-26-1-release-notes/ba-p/497107)
- [Alfresco Governance Services Community 26.1 (Hyland)](https://support.hyland.com/r/Alfresco/Alfresco-Governance-Services-Community-Edition/26.1/Alfresco-Governance-Services-Community-Edition)
- [Licence de Mayan EDMS (GPL 2.0)](https://gitlab.com/mayan-edms/mayan-edms/-/blob/master/LICENSE)
- [Journal des versions de Paperless-ngx](https://docs.paperless-ngx.com/changelog/)

**Références techniques citées**

- [RFC 9727 — api-catalog](https://www.rfc-editor.org/rfc/rfc9727) · [RFC 9457 — Problem Details](https://www.rfc-editor.org/rfc/rfc9457) · [RFC 9728 — métadonnées de ressource protégée OAuth](https://www.rfc-editor.org/rfc/rfc9728) · [RFC 8693 — échange de jetons OAuth](https://www.rfc-editor.org/rfc/rfc8693) · [RFC 9745 — en-tête Deprecation](https://www.rfc-editor.org/rfc/rfc9745) · [RFC 8594 — en-tête Sunset](https://www.rfc-editor.org/rfc/rfc8594)
- [Spécification Arazzo](https://spec.openapis.org/arazzo/latest.html) · [Spécification AsyncAPI 3](https://www.asyncapi.com/docs/reference/specification/v3.0.0) · [CloudEvents](https://cloudevents.io/) · [Standard Webhooks](https://www.standardwebhooks.com/) · [HAL-FORMS](https://rwcbook.github.io/hal-forms/)
- [Model Context Protocol](https://modelcontextprotocol.io/specification) · [llms.txt](https://llmstxt.org/) · [Common Expression Language](https://cel.dev/) · [Spring Modulith](https://spring.io/projects/spring-modulith) · [SDK Java d'Anthropic](https://github.com/anthropics/anthropic-sdk-java)

### I. Historique des versions

| Version | Date | Changements |
|---|---|---|
| 0.1 | 18 décembre 2026 | Première version du plan, soumise à validation |
| 0.2 | 18 décembre 2026 | Intégration des 22 décisions de la direction (§17.1) : distribution déléguée pour un assureur porteur et offre SaaS multi-assureurs, hébergement local avec réplication dans le cloud, IA hors du pays autorisée, produits entièrement nouveaux sans reprise de portefeuille, attestations, comptes marchands et mandats d'encaissement, espace client et souscription en ligne, français et anglais, moyens de paiement, délais de service, arrondi en GNF ; P0 livré en deux lots ; nouveaux risques ; points à préciser (§17.2) |
| 0.3 | 18 décembre 2026 | Confirmations de la direction : corporel (gestion simple et calculateur au lot 1, règles du Code CIMA au P1), canal direct (espace client au lot 1, souscription en ligne au lot 2, WhatsApp conversationnel au P1), cinquième équipe « Canaux et intégrations » (tout le P0 au lot 1 sauf la souscription en ligne ; Sénégal et Côte d'Ivoire vers fin février 2028) ; logiciels de gestion open source hébergés en interne : Odoo Community et modules de l'OCA, Alfresco Community (§8.10, ADR-0022) ; nouveau risque ; points à préciser mis à jour (§17.2) |
| 0.4 | 19 décembre 2026 | Début de la phase 0 : build du backend avec Maven au lieu de Gradle (§8.4, §14, ADR-0023) ; routage des microfrontends précisé (§8.5, ADR-0014) ; premières ADR rédigées dans `docs/adr/` (0001, 0002, 0007, 0008, 0009, 0014, 0021, 0023) |
| 0.5 | 19 décembre 2026 | Phase 1, incrément A : définition d'une version de produit et circuit de validation DT → DJ → assureur porteur → Administration (§4.4, §4.5), actions HAL-FORMS, `Idempotency-Key` et `ETag`/`If-Match` (ADR-0010), journal d'audit chaîné par locataire (§8.6, nouvel ADR-0024), écrans de l'atelier du Product Studio ; parcours de bout en bout vérifié en intégration continue |
| 0.6 | 19 décembre 2026 | Phase 1, incrément B : modèle tarifaire d'une version de produit (§4.2, §4.3) — variables typées, tables de décision (`UNIQUE`, `FIRST`, `SUM`), étapes `TABLE`, `FORMULA`, `COEFFICIENTS` et `FLOOR` par garantie, expressions CEL compilées (ADR-0004 rédigé) ; jeux de tests et couverture exigés pour soumettre (contrôles `PRICING` et `TESTS`) ; API des résultats de tests et de simulation avec trace (§9.6) ; onglets Tarification, Tests et Simulateur et éditeur du modèle dans l'atelier ; tarifs de démonstration pour les trois produits publiés ; parcours de bout en bout étendu. Reportés à l'incrément 1C : étapes de quittance (ajustement, durée, fractionnement, frais, taxes, arrondi), import et export Excel, tests de propriétés, non-régression et simulation d'impact |
| 0.7 | 19 décembre 2026 | Phase 1, incrément C : packs juridictionnels datés et immuables, fichiers versionnés du dépôt chargés et validés au démarrage, pack en vigueur à une date exposé par `GET /api/v1/jurisdiction-packs/{jurisdiction}` (§11, ADR-0005 rédigé) ; pack Guinée v0 de production limité à l'identité connue (régime, GNF, arrondi à la centaine, langues), aucune valeur présumée (§11.3) ; pack de développement aux valeurs fictives ; quittance au comptant (coût de police par barème de branche, taxes par catégorie fiscale, arrondi hors assiette, prime TTC) et tarif minimum RC du pack appliqué en dernier par l'étape `FLOOR` de source `JURISDICTION_PACK` (§4.3, annexe B) ; contrôles bloquants `REGULATORY_FLOOR` et `TAXES_AND_FEES` (§4.5 n°4 et n°5) ; prime TTC attendue dans les jeux de tests ; simulation datée avec quittance et trace du plancher ; quittance, panneau du pack et éditeur de l'origine du plancher dans l'atelier ; parcours de bout en bout jusqu'à la prime TTC. Reportés : étapes d'ajustement, de durée et de fractionnement, échéancier, frais Carte Brune, import et export Excel, tests de propriétés, non-régression et simulation d'impact, gouvernance des packs en base (circuit de visa, écran d'édition), ressource MCP `jurisdiction://` ; valeurs réelles du pack Guinée à collecter et à faire valider (⚠️) |
| 0.8 | 19 décembre 2026 | Phase 1, incrément D : export et import Excel d'une table de décision, représentation XLSX de la ressource `…/pricing/tables/{table}` (`GET` à tout statut, `PUT` avec `If-Match` sur un brouillon), classeur de deux feuilles lues par position (table, propriétés), cellules Excel ramenées au format des tables (formules, nombres, virgule décimale ; dates refusées), fautes rendues par feuille et cellule, corps limité à 1 Mio et bombes ZIP refusées (§4.3, ADR-0025 rédigé) ; non-régression entre deux versions d'un produit (`GET …/regression?against=`), jeux de tests des deux versions tarifés à la même date et avec le même pack, statut, écart et écart relatif par cas, plus fortes hausse et baisse (§4.4) ; boutons Excel dans l'onglet Tarification et onglet Comparaison dans l'atelier ; parcours de bout en bout avec aller-retour Excel et comparaison de la version suivante. Reportés : simulation d'impact sur un portefeuille (attend les contrats de la phase 2), commentaire obligatoire de la DT au-delà d'un seuil d'écart (seuil à fixer), tests de propriétés, étapes d'ajustement, de durée et de fractionnement, échéancier, frais Carte Brune, gouvernance des packs en base ; valeurs réelles du pack Guinée à collecter et à faire valider (⚠️) |
| 0.9 | 20 décembre 2026 | Phase 1, incrément E : référentiels communs du §11.5 sous une forme unique (schéma `referential` : listes, portées par juridiction avec statut, source et révision, éléments bilingues avec parent, attributs typés et validité) ; contenu initial au statut « à valider » (découpage administratif de la Guinée : 8 régions, 33 préfectures, 5 communes de Conakry ; usages et genres de véhicules ; marques ; types de pièces ; fêtes à date fixe de 2027) ; API publique de lecture (`/api/v1/referentials`, éléments filtrés par juridiction, parent, racine ou texte) ; export et import Excel d'une portée (`…/workbook`, `PUT` réservé à `PLATFORM_ADMIN` avec `If-Match`, fautes par feuille et cellule, parent encore utilisé refusé en 409 `RESOURCE_IN_USE`, import journalisé) ; garde commune des classeurs (1 Mio, 4 Mio décompressé) ; microfrontend `mfe-admin` monté sous `/administration` (listes, éléments, hiérarchie, recherche, Excel) et rôles transmis par le shell aux microfrontends ; utilisateur de démonstration `plateforme` ; parcours de bout en bout (ADR-0026 rédigé). Reportés : lien des variables de produit aux référentiels (phase 2), circuit de visa des référentiels, historique des révisions, fêtes à date lunaire, référentiels du Sénégal et de la Côte d'Ivoire ; contenu officiel à collecter et à faire valider (⚠️) |
| 0.10 | 20 décembre 2026 | Phase 1, incrément F : étapes du §4.3 qui manquaient au modèle tarifaire — ajustement en pourcentage lu dans une variable bornée (`ADJUSTMENT`, avant les planchers), durée en mois (`pricing.term`, 1 à 12, 12 par défaut) et court terme (`DURATION`, table de court terme ou prorata, après le dernier plancher), fractionnement (`pricing.instalments` : options d'une variable texte avec période diviseur de 12 et majoration, appliquée à chaque garantie et tracée `INSTALMENT`) ; contrôles `PRICING` et tarif minimum RC adaptés (seule une étape de durée peut suivre le plancher du pack) ; échéancier de la simulation (`termMonths`, `schedule` : la première échéance porte le coût de police et les restes, la somme est exactement la prime TTC) ; atelier : lecture, trace des coefficients, tableau « Échéancier », éditeur des nouvelles étapes, de la durée et des options ; parcours de bout en bout (ADR-0027 rédigé). Reportés : borne de remise par délégation (1G), frais Carte Brune (phase 5), relances et prélèvements des échéances (phase 3) |
| 0.11 | 23 décembre 2026 | Phase 1, incrément G : organisation du locataire (§3.3) — entités légales, arbre d'organisations (siège, directions, agents généraux, agences, points de vente, courtiers ; cycles refusés), marque ; utilisateurs gérés dans Keycloak derrière le port `IdentityDirectory` (client de service `skyrocket-admin-api`, attribut `tenant_id` revérifié, 503 `IDENTITY_PROVIDER_UNAVAILABLE`), rattachement à une organisation, rôles attribuables par `TENANT_ADMIN` hors `PLATFORM_ADMIN`, mot de passe temporaire rendu une fois, administrateur qui ne peut ni se retirer l'administration ni se désactiver ; `/me` ; délégations datées et immuables par utilisateur, organisation ou convention (produits, valeur assurée, remise, niveau de renvoi, émission, résiliation, règlement de sinistre), proposées puis approuvées ou rejetées par un second administrateur (403 `SEPARATION_OF_DUTIES`), journalisées ; convention de délégation porteur–distributeur ; vérification « puis-je ? » (`GET /api/v1/permissions/check`) au plus restrictif entre délégation propre, organisation la plus proche et convention, avec source et plafond (§3.4, §3.5) ; écrans Organisation, Marque, Utilisateurs et Délégations dans l'administration ; second administrateur de démonstration `adm2` ; parcours de bout en bout sur le vrai Keycloak (ADR-0028 rédigé). Reportés : notifications des propositions (1H), délégations de sinistres par garantie et comptes d'encaissement, reversements et bordereaux de la convention (phase 3), borne de remise appliquée au devis (phase 2) |
| 0.12 | 23 décembre 2026 | Phase 1, incrément H : corbeille de tâches (§8.2, ADR-0016) — module `task` (schéma `task`, RLS) appelé par le port `Tasks` dans la transaction de la décision : l'atelier ouvre et ferme la revue juridique, le visa du porteur, la publication et les corrections, les délégations ouvrent et ferment leur approbation ; files par rôle sans attribution, exclusions de l'auteur et des viseurs (403 `SEPARATION_OF_DUTIES`), prise concurrente arbitrée (409), tâche du circuit terminée seulement depuis son objet (409 nommant l'action), tâches libres de l'administrateur ; délais configurables en heures calendaires (120 h revues et corrections, 48 h publication et délégation, 72 h tâche libre), retard calculé à la lecture ; création, prise, rendu et fin journalisés ; contrat `task` (corbeille, résumé, prise, rendu, fin, création) ; microfrontend `mfe-tasks` sous `/taches` pour tous les rôles métier et compteur « Tâches (n) » du shell ; parcours de bout en bout étendus (revue de `dj`, approbation de `adm2`). Reportés : escalades et relances planifiées, notifications, réattribution par un responsable, heures ouvrées (§17.2 n°7), annulation d'une tâche sans objet |
| 0.13 | 24 décembre 2026 | Phase 1, incrément I, réduit à l'outillage : devis de référence en Excel (§4.3 « Tests et simulations », §4.6) — export des jeux de tests d'une version (feuille « Devis » : code, libellés, formule, options, une colonne par variable, primes attendues par garantie, total, TTC, tolérance ; feuille « Variables » documentée) et import sous `If-Match` qui remplace tous les jeux de tests du brouillon, refusé en entier avec une erreur par cellule (`/workbook/{feuille}/{cellule}`) ; tests de propriétés monotones (`pricing.properties` : jeu de base, variable numérique, valeurs croissantes, prime totale ou d'une garantie, sens « ne diminue pas » ou « n'augmente pas ») joués avec les jeux de tests, chaque paire en défaut nommée avec ses deux primes, dans le contrôle `TESTS` ; atelier : export et import dans l'onglet Tests, bilan des propriétés, éditeur des propriétés ; parcours de bout en bout étendu (ADR-0029 rédigé). La configuration des trois produits réels reste bloquée par les notes techniques et les devis de l'actuariat. Reportés : propriétés d'autres formes (convexité, bornes), génération aléatoire de valeurs, devis datés |
| 0.14 | 24 décembre 2026 | Phase 2, incrément A : clients et KYC (§5.1, « identification du client ») — module `party` (schéma `party`, RLS) : personnes physiques et organisations dans une même table avec une adresse unique au P0, pièces d'identité (carte d'identité, passeport, permis, RCCM, NIF) uniques par locataire, téléphones normalisés en E.164 (+224 par défaut, formes nationales du Sénégal et de la Côte d'Ivoire reconnues) et e-mails ; recherche tolérante (`POST /api/v1/parties/search`) par téléphone, pièce, trigrammes du nom plié (`pg_trgm`, `unaccent`) et clés phonétiques (`dmetaphone`), avec les raisons de chaque correspondance ; vérification des doublons (`POST /api/v1/parties/duplicate-checks`) et création refusée (409 `PARTY_DUPLICATE_SUSPECTED`) tant que les candidats ne sont pas reconnus (`acknowledgedDuplicates`, journalisés) ; modification sous `If-Match` ; consentements en ajout seul (traitement des données obligatoire, communications commerciales, traitement automatisé des pièces ; canal et auteur) ; niveau de KYC calculé à la lecture (aucun, basique, identifié) ; journal sans téléphones ni numéros de pièce ; microfrontend `mfe-subscription` sous `/souscription` (recherche, fiche, création avec alerte « Ce client existe peut-être déjà », modification) pour les souscripteurs, courtiers et administrateurs du locataire ; parcours de bout en bout `agent` puis `courtier` (ADR-0030 rédigé). Reportés : fusion de fiches, périmètre par organisation, plusieurs adresses, liste des divisions dans le formulaire, phonétique adaptée aux langues de la région, niveau « vérifié » (IA documentaire), droits des personnes et rétention |
| 0.15 | 24 décembre 2026 | Phase 2, incrément B : devis et révisions (§5.1, étapes « devis » et « comparaison ») — port de vente `ProductOffers` du module produit (offre d'une version publiée : formules, garanties, variables ; prix d'une saisie avec le pack juridictionnel en vigueur à la date d'effet, 422 `PRICING_FAILED` sans pack ; 409 `PRODUCT_NOT_SELLABLE` hors `PUBLISHED`) ; module `quote` (schéma `quote`, RLS) : numéro `DEV-<année>-<000001>` par locataire et par année, une ligne par révision (R1, R2… ; la précédente passe à « Remplacé »), saisie modifiable sous `If-Match` tant que le devis n'est pas émis, instantané du prix figé (prime par garantie, quittance, échéancier, pack), comparaison des formules sans enregistrement, émission qui re-tarifie et refuse un prix changé (409 `QUOTE_PRICE_CHANGED`, nouveau prix enregistré), validité de `skyrocket.quotes.validity-days` jours (30) et expiration déduite à la lecture, abandon, historique ; contrat `quote` ; `mfe-subscription` : « Nouveau devis » depuis la fiche du client, éditeur généré à partir des variables de l'offre, actions selon les liens du devis, panneau du prix et de l'échéancier, comparaison, liste `/souscription/devis` filtrée par état et « Mes devis », devis du client sur sa fiche, historique et révisions ; parcours de bout en bout étendu (ADR-0031 rédigé). Reportés : PDF, lien de consultation, QR code et envoi du devis ; acceptation par code à usage unique ; règles de souscription, renvois et remise bornée ; date de début de commercialisation imposée à la date d'effet |
| 0.16 | 24 décembre 2026 | Phase 2, incrément C : règles de souscription, renvois et remise bornée (§4.2, §3.6.3) — règles dans le modèle tarifaire (`rules` : code, effet `EXCLUSION`, `REFERRAL` de niveau 1 à 3 ou `WARNING`, condition CEL booléenne sur les variables et `plan`, message bilingue), compilées avec le modèle (constats PRICING) et évaluées à chaque tarification ; règles déclenchées dans la simulation et le prix de vente ; variables de remise signalées dans l'offre (`adjustment`) ; devis `REFERRED` (tâche `QUOTE_REFERRAL` de 24 h dans la file `UNDERWRITER`) ou `DECLINED` (exclusion, saisie corrigeable) ; accord et refus du renvoi (`POST …/referral-approval`, `…/referral-rejection`, sous `If-Match`) selon « puis-je ? » `ARBITRATE_REFERRAL` au niveau du renvoi (403 `DELEGATION_EXCEEDED`), motif obligatoire au refus, renvoi accordé conservé jusqu'à l'émission ; remise au-delà de la délégation refusée à la tarification (400 `DISCOUNT_ABOVE_DELEGATION` sous la variable) ; atelier : règles en lecture, dans l'éditeur et le simulateur ; souscription : règles déclenchées, état du renvoi, arbitrage ; corbeille : renvoi de devis ; données de démonstration (remise de −25 à 0 % et trois règles sur Auto Particulier Guinée 0.1, utilisateur `souscripteur`) ; parcours de bout en bout étendu (ADR-0032 rédigé). Reportés : accord avec ajustements imposés, pièces exigées, cotation manuelle, questionnaire dynamique, files par niveau ou par organisation |
| 0.17 | 24 décembre 2026 | Phase 2, incrément D : questionnaire dynamique (§5.1) — questionnaire facultatif dans la définition (étapes `NEED`, `RISK` ou `SALE` ; questions `TEXT`, `NUMBER`, `AMOUNT`, `DATE`, `LIST` ou `BOOLEAN`, libellé et aide bilingues, obligatoire, portée contractuelle, options, bornes, longueur ; « poser seulement si » par conditions structurées sur une question posée avant) ; liaison des questions aux variables tarifaires ; contrôle n°8 `QUESTIONNAIRE` (chaque variable demandée une seule fois, liaisons compatibles, conditions valides) ; questionnaire dans l'offre de vente ; devis déclaré par `answers` (réponses contrôlées, réponses masquées écartées, variables déduites, 400 `REQUIRED` sous `/answers/<code>` avant la tarification) ; déclaration archivée à l'émission (libellé exact, réponse, nature, portée contractuelle) ; paquet partagé `@skyrocket/questionnaire` ; atelier : onglet Questionnaire, aperçu mobile, éditeur depuis les variables ; souscription : saisie par questionnaire et déclaration du devis émis ; données de démonstration (Auto Particulier Guinée 0.1 : quatre étapes, dix questions) ; parcours de bout en bout étendus (ADR-0033 rédigé). Reportés : types photo, géolocalisation et signature, préremplissage, glisser-déposer, questionnaire obligatoire, bibliothèque de questionnaires, recommandation de produit à l'étape « besoin » |
| 0.18 | 24 décembre 2026 | Phase 2, incrément E : acceptation du devis par code à usage unique et dossier de preuve (§5.1 étape 8, §5.5) — code de six chiffres envoyé par SMS ou WhatsApp au téléphone du client, gardé en empreinte HMAC-SHA256 seulement ; validité 10 minutes, 5 essais (chaque essai faux compté, 400 sous `/code`), nouveau code après 60 secondes et 3 par heure (429 `TOO_MANY_REQUESTS` avec `Retry-After` et `retryAfterSeconds`), code périmé 409 `ACCEPTANCE_CODE_EXPIRED`, client sans téléphone 409 `CONTACT_CHANNEL_UNAVAILABLE` ; état `ACCEPTED` et trace `acceptance` du devis ; module `evidence` : étapes `DOCUMENTS_PRESENTED` (empreintes SHA-256 du devis, de la déclaration et des conditions), `CODE_SENT` et `CONSENT_GIVEN` avec instant, auteur, adresse IP et appareil, chaînées par empreinte et cachetées Ed25519, intégrité recalculée à la lecture ; module `messaging` : port d'envoi, fournisseur `none` ou boîte de développement `memory` (`GET /dev/messages`) ; API `requestQuoteAcceptance`, `acceptQuote` et `getQuoteEvidence` ; souscription : panneaux « Acceptation du client » et « Dossier de preuve » ; parcours de bout en bout étendu (ADR-0034 rédigé). Reportés : PDF/A et cachet X.509 PAdES, stockage à verrouillage d'objets (Alfresco), envoi réel SMS et WhatsApp, géolocalisation, acceptation depuis l'espace client ou par lien, refus explicite du client, signature qualifiée (P1) |
| 0.19 | 24 décembre 2026 | Phase 2, incrément F : transmission du devis accepté du courtier vers l'agent souscripteur (§5.1 étape 9, §5.3) — états `TRANSFERRED` (transmis, n'expire pas) et `READY_TO_BIND` (pris en charge, prêt à émettre) ; trace `transfer` du devis : auteur, date et mot du courtier, échanges de compléments (demande de l'agent, réponse du courtier), prise en charge ou refus motivé (`DECLINED` définitif) ; tâche `QUOTE_TRANSFER` dans la file `UNDERWRITER` (corbeille d'agence, sans l'auteur, 72 heures, décision n°20) et tâche `QUOTE_COMPLEMENT` confiée au courtier ; transmission par le courtier ou l'administrateur, traitement par un agent qui n'en est pas l'auteur, pas de prise en charge pendant un complément attendu (409) ; API `transferQuote`, `requestQuoteComplement`, `sendQuoteComplement`, `claimQuoteTransfer` et `rejectQuoteTransfer`, résumé `complementRequested` ; souscription : panneau « Transmission », filtres « Transmis » et « Prêt à émettre », signal « Complément demandé » ; corbeille : « Dossier transmis » et « Complément demandé » ; parcours de bout en bout étendu (ADR-0035 rédigé). Reportés : agent nommé et routage automatique (convention de distribution), transmission à un confrère, relance à mi-délai et escalade, périmètre par organisation, pièces, mandat et preuve de paiement dans le dossier, rémunération |
| 0.20 | 24 décembre 2026 | Phase 2, incrément G : demande de paiement Orange Money du devis prêt à émettre (§5.1 étape 10, §5.4, décisions n°8, 12 et 19) — contrôle final du devis accepté par l'agent seul (`completeQuoteFinalCheck`, `READY_TO_BIND`) ; module `billing` : demande à référence `PAI-…`, états créée, en attente, confirmée, échouée, expirée, annulée, une demande active par devis, montant tiré du devis figé (première échéance), téléphone du payeur, compte marchand du locataire (assureur ou distributeur ; 409 `MERCHANT_ACCOUNT_MISSING`) ; port `MobileMoneyGateway`, simulateur en développement (503 `PAYMENT_UNAVAILABLE` si l'opérateur refuse) ; notifications signées HMAC-SHA256 avec horodatage, sans jeton, locataire retrouvé par la référence, rejeu sans effet, orphelines gardées ; interrogation de secours et expiration à 15 minutes ; verrou de ligne entre notification et interrogation ; anomalies tardive, en double ou de montant : tâche `PAYMENT_ANOMALY` de l'administrateur (72 heures) ; API `getQuotePaymentRequests`, `requestPayment`, `getPaymentRequest`, `cancelPaymentRequest` et `checkPaymentRequest` ; souscription : panneau « Paiement » relu toutes les 3 s ; corbeille : « Anomalie de paiement » ; parcours de bout en bout étendu (ADR-0036 rédigé). Reportés : adaptateur Orange Money réel (contrat marchand), caisse agence, virement et chèque (incrément suivant), carte, prélèvement, remboursements, rapprochement quotidien, reversements et bordereaux, mandat d'encaissement du courtier, rôle Finance, écran des comptes marchands |
| 0.21 | 24 décembre 2026 | Phase 2, incrément H : caisse agence, virement et chèque (§5.4, décision n°19) — moyens `CASH`, `BANK_TRANSFER` et `CHEQUE` dans les demandes de paiement (un historique par devis, une demande active, montant du devis figé), compte bancaire du locataire (`BANK`) et proposition par moyen avec son compte ; caisse : session par caissier (fonds, une seule ouverte), encaissement exigeant une caisse ouverte (409 `CASH_SESSION_REQUIRED`) sous un plafond par session (409 `CASH_CEILING_EXCEEDED`), demande confirmée aussitôt avec un reçu `REC-année-numéro`, reçu non annulable ; clôture par le caissier avec le montant compté, écart calculé par le serveur, justification obligatoire si l'écart n'est pas nul, bordereau de dépôt ; tâche `CASH_CLOSING` (24 heures) et approbation par un administrateur qui n'est pas le caissier ; virement et chèque déclarés en attente d'une tâche `PAYMENT_VALIDATION` (72 heures), confirmés (référence du relevé) ou rejetés (motif) par un administrateur qui n'est pas le déclarant ; verrou par devis contre le double encaissement ; API `confirmPaymentRequest`, `rejectPaymentRequest`, `listCashSessions`, `createCashSession`, `getCashSession`, `closeCashSession` et `approveCashSession` ; souscription : choix du moyen, reçu, validation, page « Caisse » ; corbeille : « Paiement à valider » et « Clôture de caisse » ; parcours de bout en bout étendu (ADR-0037 rédigé). Reportés : import des relevés et rapprochement automatique, annulation de reçu, impression du reçu, dépôt rapproché, plafond par agent ou agence, carte et prélèvement, prise d'effet du chèque selon le pack, rôles Finance et superviseur |
| 0.22 | 24 décembre 2026 | Phase 2, incrément I : émission du contrat (§5.4, §8.2) — `POST /api/v1/quotes/{id}/bind` sous `If-Match` du devis : un devis `READY_TO_BIND` dont la première échéance est payée (409 `PAYMENT_REQUIRED` sinon) devient `BOUND` et donne un contrat `POL-année-numéro` (module `policy`), émis par l'agent ou l'administrateur, lu aussi par le courtier ; verrou et état du devis gardés par `quote`, qui appelle l'émetteur du contrat dans la même transaction ; prise d'effet au plus tard de la date d'effet et de la confirmation du paiement, dernier jour couvert la veille de l'anniversaire, état `IN_FORCE` puis `EXPIRED` à la lecture ; quittance payée `QUI-année-numéro` de la première échéance (module `billing`), montant et taxes tirés du prix figé et comparés au paiement ; module `document` : PDF rendus par PDFBox et stockés en base, immuables, taille et empreinte SHA-256 contrôlées ; conditions particulières et quittance dans la langue du client, à la marque du distributeur, empreintes versées au dossier de preuve (étape `POLICY_ISSUED`) ; journal `policy.issued` ; API `bindQuote`, `listPolicies`, `getPolicy` et `getPolicyDocument` ; souscription : panneau « Émission » avec confirmation, page du contrat (période, prime, quittances, documents à télécharger), liste « Contrats » et section de la fiche client ; parcours de bout en bout étendu (ADR-0038 rédigé). Reportés : attestation à QR code et vérification publique (incrément suivant), quittancement des échéances suivantes, avenants et résiliation, envoi des documents au client, PDF/A et police embarquée, stockage objet, règle de prise d'effet guinéenne confirmée |
| 0.23 | 24 décembre 2026 | Phase 2, incrément J : attestation d'assurance (§5.9, §8.2) — bloc QR code dans les PDF du module `document` (ZXing, correction M, dessin vectoriel) ; module `attestation` : à l'émission, dans la même transaction, attestation `ATT-année-numéro` (assuré, plaque tirée de la réponse `immatriculation` du questionnaire, produit, période, assureur), PDF bilingue rangé parmi les documents du contrat (type `ATTESTATION`) et empreinte au dossier de preuve ; adresse de vérification `/verify/attestations/{id}?s=` signée HMAC-SHA256 (clé `SKYROCKET_ATTESTATION_VERIFICATION_KEY`, 503 `ATTESTATION_UNAVAILABLE` sans clé) ; vérification publique sans jeton par une table de correspondance hors RLS : état à l'instant (valide, pas encore en vigueur, expirée, annulée), numéro, plaque, période, assureur, jamais l'assuré ni le motif ; page HTML autonome bilingue ou JSON, `no-store`, `noindex`, `no-referrer`, CSP stricte ; 404 identique sans la bonne signature ; annulation par l'administrateur sous `If-Match` avec motif (409 si déjà annulée) ; journal `attestation.issued` et `attestation.revoked` ; contrat `attestation.yaml` (`getPolicyAttestation`, `getAttestation`, `revokeAttestation`, `verifyAttestation`) et client front ; souscription : section « Attestation d'assurance » de la page du contrat avec lien « Vérifier en ligne » et annulation ; question facultative « Immatriculation » dans les données de développement ; parcours de bout en bout étendu (ADR-0039 rédigé). Reportés : attestations papier et cartes brunes CEDEAO, plateforme nationale, duplicata et annulation à la résiliation (phase 3), limitation de débit et rotation de la clé de vérification |
| 0.24 | 25 décembre 2026 | Phase 2, incrément K : pièces du dossier et IA documentaire v1 (§7.3 à §7.5, §8.2) — module `docai` dans `core-platform` (schéma `docai`, RLS) : pièces rattachées au dossier du devis (pièce d'identité, permis, carte grise), dépôt multipart `uploadQuoteDocument` (JPEG, PNG ou PDF de 10 Mo au plus, non vide) tant que le devis est ouvert, une pièce courante par type, verrou consultatif du dossier ; file `docai.piece_queue` traitée par un worker planifié (bail de 5 minutes, `FOR UPDATE SKIP LOCKED`, appel au modèle hors transaction, reprises exponentielles, revue après 5 échecs) ; qualité d'image (taille, netteté), consentement au traitement automatisé, lecture par le port `DocumentUnderstandingPort` (adaptateur Claude par le SDK Java officiel : sortie contrainte par un JSON Schema par type, prompt système en cache, repli côté serveur en cas de refus, modèle configurable, `claude-opus-5-6` par défaut et `claude-opus-5-5` sous non-conservation ; adaptateur de spécimens en développement), image normalisée seule envoyée ; contrôles déterministes (lisibilité, type, champs, confiance, validité, majorité, MRZ, rapprochement des noms du §7.5, catégorie de permis, plaque, puissance fiscale, VIN, titulaire) et politique de décision JSON versionnée par produit (`BLOCKING` → refusée, `REVIEW` → à vérifier) ; consignes bilingues déterministes ; journal des versions de modèle, prompt, schéma et politique ; tâche `DOCUMENT_REVIEW` (72 heures) et décision motivée d'un agent sous `If-Match` (`decideQuoteDocument`) ; émission refusée tant qu'une pièce obligatoire n'est pas validée (409 `DOCUMENTS_INCOMPLETE`) ; empreinte d'idempotence calculée sur les parties d'un envoi multipart ; contrat `docai.yaml` (`getQuoteDocuments`, `uploadQuoteDocument`, `getQuoteDocument`, `decideQuoteDocument`) et client front ; souscription : section « Pièces du dossier » relue pendant l'analyse, émission verrouillée ; spécimens et politique de développement ; parcours de bout en bout étendu (ADR-0012 et ADR-0013 rédigés). Reportés : console de revue (incrément suivant), processus `docai-worker`, photos du véhicule, anti-fraude, jeu d'évaluation, stockage objet
| 0.25 | 26 décembre 2026 | Phase 2, incrément L : console de revue des pièces et audit par échantillonnage (§7.6 à §7.9, décision n°20) — zones des champs lus en pixels de l'image normalisée (schéma d'extraction 2026.2 ; zone vide ou hors de l'image ignorée) ; image de revue `getQuoteDocumentImage` (JPEG normalisé recalculé depuis l'original, jamais le fichier du client ; `no-store`, `nosniff` ; réservée au souscripteur et à l'administrateur, lecture journalisée `document.viewed`) ; file `listDocumentReviews` (`REVIEW` ou `AUDIT`, triée par échéance, retard signalé) et délai de revue par produit (`reviewDelay` de la politique, 72 heures par défaut, de 1 heure à 30 jours) ; vérification sans effet des corrections (`checkQuoteDocument` : mêmes contrôles déterministes rejoués sous la politique enregistrée) ; corrections portées par la décision motivée (`decideQuoteDocument`), valeurs corrigées gardées et table `docai.correction` pour le jeu d'évaluation ; audit par échantillonnage déterministe (`auditRate` de 0 à 1, tirage par hachage de l'identifiant), tâche `DOCUMENT_AUDIT` (7 jours) et audit motivé sous `If-Match` (`auditQuoteDocument` : infirmation avant l'émission = pièce refusée, après l'émission = tracée sans toucher au contrat) ; client front ; microfrontend `mfe-docai-review` sous `/revue-pieces` (file à deux onglets, image et calque SVG des zones surlignées au survol, champs corrigeables avec leur confiance, contrôles rejoués, décision et audit motivés, décision concurrente signalée) ; spécimen de carte grise au VIN mal lu et politique de développement auditant toutes les validations ; parcours de bout en bout étendu (ADR-0040 rédigé). Reportés : jeu d'évaluation `docai-evals` et mesures en intégration continue, recalibration des seuils, export des corrections, cellule centrale de revue, revue des photos du véhicule |
| 0.26 | 28 décembre 2026 | Phase 2, incrément M : SMS et WhatsApp (§5.5, §5.11, §8.2, §8.7, décision n°13) — file d'envoi persistante : message enregistré dans `messaging.message` (RLS) et la file `messaging.message_queue` dans la transaction de l'appelant, premier envoi après la validation, répartiteur planifié (bail par mise à jour conditionnelle, 5 essais à 30 s × 2ⁿ, disjoncteur par fournisseur de 5 échecs pour 60 s) ; échecs reprenables ou définitifs, bascule en SMS d'un WhatsApp en échec, à bout d'essais, derrière un disjoncteur ouvert ou signalé « failed » par Meta (état `FALLBACK`, `fallbackOf`) ; modèles versionnés bilingues `messaging/templates.json` (repli sur le français, langue servie enregistrée ; modèle WhatsApp approuvé et paramètres ; code d'acceptation `sensitive`, expurgé dès l'état final) ; adaptateurs de l'API SMS d'Orange (OAuth 2) et de l'API WhatsApp Business Cloud, secrets par variables d'environnement, démarrage refusé sans réglage obligatoire ; accusés hors de `/api/v1` : WhatsApp signé `X-Hub-Signature-256` et vérification de l'adresse, Orange par jeton secret dans l'adresse, table de correspondance sans RLS, états qui ne font qu'avancer ; module `notification` : devis émis, pièce refusée (consigne générique pour un refus humain), paiement confirmé et contrat émis (lien de vérification de l'attestation), enfilés avant la validation sous point de sauvegarde sans jamais faire échouer l'opération, routés selon le canal préféré du client (`preferredChannel`, WhatsApp par défaut, SMS à défaut de numéro WhatsApp ou de fournisseur) ; historique `listPartyMessages` (curseur, numéro masqué, texte expurgé absent, droits de la fiche) et client front ; souscription : canal préféré dans le formulaire et « Messages envoyés » sur la fiche ; parcours de bout en bout étendu (ADR-0041 rédigé). Reportés : enrôlement et recette avec les comptes Orange et Meta, courriel et push, second fournisseur SMS, notification « paiement demandé » et relances d'échéance, validation des modèles par la Direction Juridique, langues nationales, préférences par type de notification et désinscription, agent conversationnel WhatsApp (P1) |
| 0.27 | 29 décembre 2026 | Phase 2, incrément N : espace client (§5.12, §8.5, §8.8, décision n°13) — annuaire public des locataires (`org.tenant_directory`, sans RLS, tenu par déclencheur) et marque publique `getPortalBrand` (code, nom, couleur) ; connexion par code à usage unique au téléphone principal de la fiche : réponse identique pour un numéro inconnu, recherche du client et envoi en arrière-plan par la file d'envoi (modèle `PORTAL_SIGN_IN_CODE` expurgé, WhatsApp si canal préféré, sinon SMS), 10 min et 5 essais, nouveau code après 60 s, 5 codes par numéro et 20 demandes par adresse et par heure (429 avec `Retry-After`), code et adresse gardés en HMAC, défi inconnu ou épuisé indiscernable d'un code faux, défi expiré 409 ; jeton du client HS256 de 30 min (locataire et téléphone) sur une chaîne de sécurité propre à `/api/v1/portal/**` (droit `PORTAL_CUSTOMER`), refusé par le back-office dont le décodeur n'admet que RS256, fiches relues à chaque requête ; appareil de confiance (jeton aléatoire haché, 90 jours, révocable, réouverture sans code) ; exemption Spectral `x-authentication-step` des étapes de connexion (ni `Idempotency-Key` ni magasin d'idempotence pour des réponses porteuses de jetons) ; lectures `listPortalPolicies`, `getPortalPolicy` et `downloadPortalPolicyDocument` limitées aux fiches du téléphone (404 sinon, `no-store`) : contrat, plaque, période, prime, attestation et lien de vérification, documents, quittances, paiements confirmés ; client front `createPortalClient` ; application autonome `mfe-customer-portal` (Rsbuild sans Module Federation, port 3006, marque et couleur du locataire, français par défaut et anglais, 106 Ko sous un budget de 150 Ko) ; parcours de bout en bout étendu (ADR-0042 rédigé, renvoi depuis ADR-0008). Reportés : sinistres et paiement d'échéance depuis l'espace client, acceptation du devis par l'espace client, rotation du jeton d'appareil, domaine par assureur, langues nationales |
| 0.28 | 29 décembre 2026 | Phase 2, incrément O : parcours mobile hors ligne (§8.5, §5.1, décision n°6) — coffre chiffré `@skyrocket/offline` (IndexedDB `skyrocket-offline`, clé AES-GCM 256 non exportable par utilisateur, IV aléatoire de 12 octets, données associées « utilisateur\|type\|identifiant », pièces en blobs chiffrés, enregistrement illisible écarté) ; session hors ligne du shell (profil sans jeton gardé 7 jours, bandeau « Hors ligne », aucune API appelée) ; catalogue, offre et fiche client lus en ligne gardés au coffre, relus hors ligne ; brouillon de devis gardé sur l'appareil et repris ; pièces photographiées (`capture="environment"`) réencodées en JPEG 1600 px qualité 0,8 sauf JPEG ou PNG déjà dans les limites (1,5 Mo), PDF tel quel, 10 Mo au plus ; `capturedOfflineAt` à la création du devis (5 min dans le futur ou 30 jours au plus, historique, « Saisi hors ligne le … ») ; synchronisation au retour du réseau, toutes les 60 s et à la demande, clés d'idempotence du brouillon et de la pièce, arrêt sur 401 ou panne, brouillon « À corriger » ou pièce « Refusée » sur refus, envoi partiel ; page « Brouillons » (états, devis envoyés 7 jours, clients récents, suppression confirmée, compteur dans la navigation) ; service worker du shell inscrit en production (navigation réseau d'abord puis page gardée, `/static/` cache d'abord, manifestes des distants réseau d'abord, `/api/` et `/dev/` jamais gardés, `WARM` et retrait des fichiers d'une version précédente) ; parcours `e2e:offline` (ADR-0043 rédigé). Reportés : création d'un client hors ligne, tarification indicative hors ligne, Background Sync, verrou par code local, effacement à distance, application native (P2) |
| 0.29 | 29 décembre 2026 | Phase 2, incrément P : serveur MCP (§9.8, §9.1 à §9.7, §13) — application `agent-gateway` (module Maven, port 8081) : serveur MCP de Spring AI 2.1 (SDK Java MCP 2.2), HTTP « streamable » et synchrone, sessions MCP en mémoire, sans base ni secret ; jeton Keycloak de l'utilisateur à l'audience `skyrocket-agent-gateway` (RFC 8707), relayé tel quel au cœur ; 401 avec `resource_metadata` et métadonnées de ressource protégée (RFC 9728) désignant le realm ; client public `skyrocket-mcp` (code d'autorisation avec PKCE S256, retours `localhost` et `127.0.0.1`) ; limite des agents dans le cœur : `AgentAccessFilter` reconnaît le client à son `azp`, retrouve l'opération dans les contrats OpenAPI (gabarits de chemin) et compare son `x-agent-risk` au risque maximal du client (`low`), 403 `AGENT_ACTION_NOT_ALLOWED` (piste `ASK_A_HUMAN`) pour une opération plus risquée ou inconnue, 403 `AGENT_DISABLED`, journal de chaque appel (agent, utilisateur, outil, intention, opération, trace) ; 13 outils `read` et `low` (`search_products`, `get_product_details`, `find_customer`, `create_customer`, `create_quote`, `get_quote`, `update_quote_risk`, `price_quote`, `compare_plans`, `list_required_documents`, `get_document_status`, `get_policy`, `get_attestation`) avec annotations MCP, `_meta` du risque et de l'opération, résumé en français, `structuredContent`, actions de l'agent et actions réservées à un utilisateur, clé d'idempotence, `If-Match` et erreurs du cœur relayées avec leurs pistes ; ressources `glossary://terms`, `catalog://products/{code}` et `jurisdiction://{country}/rules` ; `llms.txt` annonce le serveur (`skyrocket.api.mcp-url`) ; parcours `e2e:mcp` avec le client MCP TypeScript officiel (découverte, connexion PKCE, refus d'un jeton d'une autre application, devis tarifé, émission refusée, glossaire) (ADR-0011 rédigé). Reportés : outils `high` et `critical` avec approbation (P1), échange de jetons RFC 8693, enregistrement dynamique des clients, prompts MCP (avec les workflows Arazzo), `explain_coverage`, `check_eligibility`, `create_document_upload_link`, ressource des conditions générales, registre des agents en base |
| 0.30 | 29 décembre 2026 | Phase 2, incrément Q : workflows Arazzo (§9.9, §9.8, §14) — documents Arazzo 1.0.1 dans `contracts/arazzo`, source `core` (`/openapi/all.json`) : `souscription-auto` (`preparerDevisAuto`, `comparerFormules`, `emettreEtDemanderAcceptation`, `accepterDevis`, `demanderPaiementVirement`, `validerVirement`, `emettreContrat`, qui attend les pièces validées avant l'émission) et `transmission-courtier` (`transmettreDevis`, `prendreEnCharge`) ; extensions `x-skyrocket-actors`, `x-agent-risk` (risque le plus élevé des étapes) et `x-mcp-prompt` (`name`, `then`) ; Spectral `spectral:arazzo` et quatre règles SkyRocket ; `tools/arazzo` : exécuteur (expressions `$inputs`, `$steps`, `$statusCode`, `$response.body#/…`, `$response.header`, critères simples, action `retry`, une clé d'idempotence par étape réutilisée à chaque essai, arrêt avec l'étape, le statut HTTP et le détail RFC 9457 ; `goto`, JSONPath, XPath et `regex` refusés explicitement) et contrôle des documents contre les contrats (opérations, paramètres obligatoires et inconnus, risque, `then`) en intégration continue ; le cœur sert `GET /arazzo` (catalogue : workflows, acteurs, risque, prompt) et `GET /arazzo/{name}` (`application/vnd.oai.workflows+yaml`), publics, annoncés par le catalogue des APIs (RFC 9727) et `llms.txt` ; la passerelle MCP publie les prompts `souscrire_assurance_auto` et `comparer_formules`, dérivés des workflows (arguments d'après `inputs.required`, -32602 si l'un manque ; chaque étape citée avec son outil, ou « À faire par un utilisateur dans l'application ») ; parcours `e2e:arazzo` qui exécute les documents servis avec les jetons d'agent, adm et courtier (devis tarifé, formules comparées, acceptation par code, pièces valides déposées, virement déclaré puis validé, contrat émis avec attestation valide à la plaque du devis, transmission prise en charge, arrêt sur un devis déjà accepté) ; `e2e:mcp` vérifie les prompts (ADR-0044 rédigé). Reportés : workflows Moto, MRH, renouvellement, sinistre et conception de produit et leurs prompts ; `goto`, workflows appelés en étape, JSONPath et XPath ; dépôt des pièces dans un workflow ; exécution des workflows par un agent IA avec approbation (P1) |
| 0.31 | 29 décembre 2026 | Phase 3, incrément A : suspension, remise en vigueur et résiliation (§5.6, §10, décision n°7) — le contrat devient une suite de transactions immuables (`policy.transaction`, ajout seul : affaire nouvelle, suspension, remise en vigueur, résiliation ; date d'effet, enregistrement, auteur, motif, note, ristourne, dernier jour couvert) et de versions bi-temporelles (`policy.version` : IN_FORCE, SUSPENDED ou CANCELLED sur une période d'effet `valid`, telle que connue sur une période d'enregistrement `recorded` ; contrainte d'exclusion GiST sur les deux périodes) ; la colonne `policy.status` disparaît, l'état du jour se lit dans les versions courantes, EXPIRED se calcule ; reprise des contrats existants ; frise pure `PolicyTimeline` (transitions refusées en 409, date d'effet d'aujourd'hui ou du début de la garantie au dernier jour couvert, 400 sinon) ; suspension (véhicule immobilisé, prime impayée), remise en vigueur avec report éventuel du terme du nombre de jours suspendus, résiliation (demande de l'assuré, vente du véhicule, décès ; non-paiement, après sinistre, aggravation refusée) précédée d'une simulation sans effet ; ristourne = prime nette × jours non courus ÷ jours du terme, nulle pour le non-paiement ⚠️ ; chaque acte produit un avenant PDF, une entrée du journal d'audit, un événement de domaine, et annule les attestations à minuit UTC de la date d'effet ou en délivre une nouvelle à la remise en vigueur ; agent souscripteur et administrateur ; les motifs de l'assureur demandent le pouvoir de résilier de la délégation (403 DELEGATION_EXCEEDED) ; API `listPolicyTransactions`, `getPolicyCoverage` (état à la date `on`, tel que connu à l'instant `asOf`), `simulatePolicyCancellation`, `cancelPolicy`, `suspendPolicy`, `reinstatePolicy` (sous `If-Match`, clé d'idempotence), gabarits HAL-FORMS des actions possibles ; écran Contrat : historique des transactions avec leurs avenants, actions de gestion selon les gabarits, simulation affichée avant confirmation ; espace client : états Suspendu et Résilié ; workflow Arazzo `gestion-contrat` (`suspendreContrat`, `remettreEnVigueur`, `resilierContrat`) joué par `e2e:arazzo` (suspension, remise en vigueur avec report, simulation puis résiliation, attestation REVOKED sur la page publique, couverture du jour IN_FORCE telle que connue avant la résiliation) ; ADR-0006 rédigé. Reportés : annulation et duplicata, avenants tarifés (3B) ; remboursement et quittance de ristourne (quittancement), écritures Odoo ; résiliation rétroactive, préavis et délai de grâce du pack, procédure de non-paiement ; demande du courtier ou de l'espace client, notification de l'assuré ; résiliation à l'échéance (renouvellements) |
| 0.32 | 29 décembre 2026 | Phase 3, incrément B : annulation et duplicata (§5.6, §10, ADR-0006 amendée) — transactions `ANNULMENT` et `DUPLICATE` (colonne `duplicate_of` : document dupliqué) et état `VOID` sur la même frise bi-temporelle ; l'annulation efface le contrat depuis son début (une version VOID de la date de début, sans fin) : VOID à toute date pour la couverture, plus aucun acte (409, aucun gabarit), même après une résiliation ; motifs : erreur d'émission (`ISSUANCE_ERROR`, seulement avant la prise d'effet, remboursement de la prime TTC ⚠️) et nullité pour fausse déclaration intentionnelle (`NULLITY`, motif de l'assureur qui demande le pouvoir de résilier de la délégation, sans remboursement ⚠️) ; simulation sans effet (`simulatePolicyAnnulment` : remboursement, instant d'annulation de l'attestation, état après), puis `annulPolicy` sous `If-Match` : avenant d'annulation, attestations annulées tout de suite, audit `policy.annulled`, événement `PolicyAnnulled` ; duplicata (`issuePolicyDuplicate`) des conditions particulières ou de l'attestation, perdues, volées ou détériorées : même contenu marqué « Duplicata » avec la date et le motif, l'attestation garde son numéro et son QR code, sans frais ni `If-Match` ni version nouvelle, inscrit à l'historique, 201 avec l'adresse du PDF, refusé pour un contrat annulé et une attestation annulée ou expirée (risque agent `low`) ; écran Contrat : « Annuler le contrat » (motif, simulation, confirmation) et « Délivrer un duplicata » selon les gabarits, historique avec les duplicatas et leur PDF, ligne « Annulé depuis son début » ; espace client : état Annulé, intitulés de l'avenant et des duplicatas ; workflows Arazzo `annulerContrat` et `delivrerDuplicata` joués par `e2e:arazzo` (duplicata des conditions particulières d'un contrat résilié ; contrat à J+5 annulé pour erreur d'émission : prime TTC remboursée, attestation REVOKED, couverture VOID à sa date d'effet). Reportés : remboursement effectif et quittance de remboursement (quittancement, 3C) ; avenants tarifés (3D) ; frais de duplicata selon le pack ; annulation ou duplicata demandés par le courtier ou l'espace client |
| 0.33 | 29 décembre 2026 | Phase 3, incrément C : quittancement (§5.8, §5.4, §5.6, ADR-0045) — quittances `PREMIUM` (avis de prime d'une échéance, rang `n/N`) et `REFUND` (quittance de remboursement, `refundOf` : résiliation ou annulation) dans le module `billing`, série unique `QUI-année-numéro` ⚠️ ; états `ISSUED`, `PAID`, `CANCELLED`, `REFUNDED`, « en retard » calculé (`overdue`) ; échéancier entier émis à l'émission du contrat, la première échéance lettrée au paiement du devis ; une demande de paiement porte sur un devis ou une quittance (`invoiceId`, exactement l'un des deux), par tous les moyens (Orange Money, espèces en caisse, virement et chèque validés par un autre utilisateur) ; la confirmation lettre la quittance (pas de lettrage partiel ⚠️), publie `InvoicePaid`, et la quittance acquittée est rendue en PDF ; règlement pur `InvoiceSettlement` : une résiliation annule les échéances non payées dues à sa date ou après et rembourse max(0, ristourne − nettes annulées) en prime nette ⚠️, une annulation annule toutes les échéances non payées et rembourse ce qui a été payé (erreur d'émission) ou rien (nullité) ; les simulations annoncent `refundDue` et `cancelledInvoices` ; quittance de remboursement, tâche de l'administrateur qui enregistre le remboursement effectué (virement, chèque, Orange Money, jamais en espèces ⚠️) sous `If-Match` (`recordInvoiceRefund`), PDF du remboursement ; API `getPolicyInvoice` avec gabarits `requestPayment` et `recordInvoiceRefund` ; écran Contrat : quittances et leur état, encaissement d'une échéance par le panneau de paiement, remboursement ; espace client : « Échéance 2/4 à payer avant le … », en retard, à rembourser ; workflows Arazzo `encaisserEcheance` et `rembourserAssure` (`quittancement.arazzo.yaml`) joués par `e2e:arazzo` sur un contrat trimestriel ; fractionnement annuel, semestriel ou trimestriel d'Auto Particulier en données de développement (ADR-0045 rédigé). Reportés : avis d'échéance et relances (J-30, J-7, J-1, J+1), procédure de non-paiement du pack, paiement depuis l'espace client, lettrage partiel et compensation, série distincte des remboursements, commissions, mandats d'encaissement, reversements et bordereaux, écritures Odoo |
| 0.34 | 29 décembre 2026 | Phase 3, incrément D : avenants tarifés (§5.6, §5.8, §10, ADR-0046, ADR-0006 amendée) — transaction `ENDORSEMENT` (motifs changement de véhicule, de déclaration du risque, de formule ou de garanties) sur la frise bi-temporelle ; seules la formule, les garanties optionnelles et les réponses aux questions contractuelles changent (400 `NOT_ALLOWED` pour la remise ou le fractionnement ⚠️, 400 `NO_CHANGE` si rien ne change) ; date d'effet d'aujourd'hui au dernier jour couvert, contrat en vigueur, aucune transaction datée avant le dernier avenant (409) ⚠️ ; re-tarification sur la version du contrat, même publiée, suspendue ou retirée (`ProductOffers.reprice`, à la date d'effet d'origine), exclusion ou renvoi déclenchés → 409 `UNDERWRITING_RULE` ⚠️ ; écart = (nouveau − ancien) par composante × jours restants ÷ jours du terme, sans coût d'avenant ⚠️, arrondi du pack (décision n°21) ; prime complémentaire (quittance `PREMIUM` rattachée à l'avenant, payée en une fois) ou ristourne (quittance `REFUND` d'origine `ENDORSEMENT`), échéances déjà émises inchangées ⚠️ ; l'en-tête du contrat porte le risque courant, `policy.endorsement` l'avant et l'après ; avenant PDF des changements, pas de nouvelles conditions particulières ⚠️, nouvelle attestation seulement si l'immatriculation change ; API `simulatePolicyEndorsement` et `endorsePolicy` (sous `If-Match`, risque agent `high`), gabarit HAL-FORMS ; écran Contrat : « Modifier le contrat » (questions contractuelles préremplies, simulation, confirmation, relecture sur 412), historique avec les changements et la prime, quittances « Prime complémentaire — avenant n°… » et « Ristourne — avenant n°… », aussi dans l'espace client ; workflow Arazzo `modifierContrat` joué par `e2e:arazzo` (prime complémentaire encaissée par virement validé avant la résiliation) et changement d'immatriculation à l'écran dans `e2e:subscription` (ADR-0046 rédigé). Reportés : avenant rétroactif, avenant demandé par le courtier ou l'espace client, renvoi d'un avenant à un souscripteur habilité, coût d'avenant du pack, nouvelles conditions particulières, changement de client ou de produit, flottes, rééchelonnement des échéances |
| 0.35 | 30 décembre 2026 | Phase 3, incrément E : renouvellements (§5.6, §5.7, §4.2, §10, ADR-0047, ADR-0006 et ADR-0045 amendées) — terme numéroté et daté du contrat (`term`, `termStartsOn`) ; fenêtre de proposition de `endsOn − noticeDays` au dernier jour couvert (propriété `skyrocket.renewals.notice-days`, 30 jours, 400 en dev ⚠️, au lieu d'un paramètre de cycle de vie du produit) ; période suivante du lendemain de l'échéance, mode tacite reconduction pour un terme de 12 mois, temporaire sinon ⚠️ ; version de renouvellement : celle du contrat tant qu'elle est en vente, sinon la plus récente en vente ⚠️, tarifée à la date du nouveau terme (pack en vigueur à cette date), exclusion ou renvoi → 409 `UNDERWRITING_RULE` ; seules les conditions de vente (questions non contractuelles) et les questions nouvelles se revoient, une réponse contractuelle → 400 `NOT_ALLOWED` ⚠️ ; proposition par terme (`PROPOSED`, `ACCEPTED`, `DECLINED`, `LAPSED`, `WITHDRAWN`) qui émet les échéances du terme suivant, remplacée si elle est préparée de nouveau, retirée par un avenant, une suspension, une résiliation ou une annulation ⚠️ ; le paiement de la première échéance accepte et renouvelle une seule fois (transaction `RENEWAL`, frise prolongée, en-tête au nouveau terme, conditions particulières du terme, attestation de la nouvelle période) ; tâche planifiée quotidienne : tacite reconduction même impayée ⚠️, expiration d'un contrat temporaire impayé (`LAPSED`, contrat `EXPIRED`) ; non-renouvellement à la demande de l'assuré ou par décision de l'assureur (pouvoir de résilier), sans préavis ⚠️ (transaction `NON_RENEWAL`, avis PDF) ; API `simulatePolicyRenewal`, `preparePolicyRenewal` (risque agent `low`), `getPolicyRenewal`, `declinePolicyRenewal` (`high`), `listRenewals` (portefeuille trié par jours restants puis prime ⚠️), gabarits HAL-FORMS ; écran Contrat : section « Renouvellement » (conditions de vente préremplies, simulation, proposition, non-renouvellement avec motif), quittances « Renouvellement — échéance n sur N », portefeuille « À renouveler » ; espace client : échéance de renouvellement et période du terme en cours ; workflows Arazzo `renouvelerContrat` et `nePasRenouveler` joués par `e2e:arazzo`, proposition préparée à l'écran dans `e2e:subscription` (ADR-0047 rédigé). Reportés : avis d'échéance et relances, procédure de non-paiement du pack, paramètres de renouvellement du produit dans l'atelier (délai, politique de migration, préavis), délai de grâce, bonus-malus, contrôle des pièces expirées, renouvellement demandé par le courtier ou l'espace client, changement de formule ou de garanties au renouvellement |
| 0.36 | 30 décembre 2026 | Phase 3, incrément F : avis d'échéance, relances et procédure de non-paiement (§5.7, §5.8, §5.11, §11, §10, ADR-0048, ADR-0005 et ADR-0045 amendées) — relances des quittances `PREMIUM` émises d'un contrat en cours aux décalages de `skyrocket.receivables.reminder-offsets` (`-30,-7,-1,1` par défaut ⚠️, au lieu d'un paramètre du produit), une seule par passe et par échéance, la plus récente due, sans rattrapage ; avis `PREMIUM_DUE_SOON` avant l'échéance et relance `PREMIUM_OVERDUE` après, par WhatsApp ou SMS, sans lien de paiement ⚠️ ; la relance J+1 ouvre la tâche `PREMIUM_FOLLOW_UP` « Prime à relancer » (file `UNDERWRITER`, 48 h), fermée au lettrage ou à la fin du contrat ; bloc facultatif `nonPayment` du pack juridictionnel (mise en demeure, suspension, résiliation : 10, 30 et 10 jours dans le pack de dev GN, art. 13 du Code CIMA, à valider par la Direction Juridique ⚠️, aucun bloc en production) ; une procédure par contrat sur la plus ancienne échéance impayée de ses termes acquis, chaque étape datée du jour de la passe : avis de mise en demeure en PDF (`FORMAL_NOTICE`) et message, suspension `UNPAID_PREMIUM` par l'acteur technique `system:dunning`, résiliation `NON_PAYMENT` sans ristourne, l'échéance impayée restant due ⚠️ ; le paiement clôt la procédure et remet en vigueur le lendemain un contrat suspendu par elle, sans report du terme ⚠️ ; tâche planifiée quotidienne après les renouvellements (00:40 UTC), route de dev `POST /dev/receivables/sweep` ; API : relances et procédure sur chaque quittance du contrat, lien `formalNotice`, portefeuille `listReceivables` « Impayés » trié par retard puis montant, `nonPayment` du pack, dates de la procédure dans l'espace client, types de tâche `PREMIUM_FOLLOW_UP` et `REFUND_PAYMENT` ; écrans : relances et étape de chaque quittance, avis de mise en demeure à télécharger, page « Impayés », issue « Contrat terminé » dans la corbeille, mise en demeure et suspension dans l'espace client ; parcours `e2e:arazzo` : un contrat trimestriel impayé relancé, mis en demeure, suspendu puis résilié par la passe jouée à des dates futures (ADR-0048 rédigé). Reportés : paiement depuis l'espace client et lien de paiement, lettre recommandée et appel automatisé, paramètres des relances dans l'atelier, délai de grâce, lettrage partiel, recouvrement contentieux, procédure d'un devis ou d'une quittance de remboursement |
| 0.37 | 1er janvier 2027 | Phase 3, incrément G : commissions des intermédiaires (§5.8, §3.3, §3.6 n°4, §4, §4.5 n°9, R8, ADR-0050, ADR-0005, ADR-0028, ADR-0035 et ADR-0045 amendées) — bloc facultatif `commissionCaps` du pack juridictionnel (taux maximal par catégorie fiscale, une catégorie au plus dans un plafond et déclarée dans `taxCategories` ; plafonds fictifs dans le pack de dev GN : AUTO_RC 10 %, AUTO_DOMMAGES 20 %, MRH 25 % ⚠️) ; barème `commissions` de chaque garantie (taux en % de la prime nette par canal `AGENCY`, `POINT_OF_SALE`, `GENERAL_AGENT`, `BROKER`, deux décimales, 0 à 100, un canal au plus une fois), saisi dans l'éditeur de garantie de l'atelier ; contrôle n°9 `COMMISSIONS` (bornes et plafond du pack à la date de référence de la version) ; au calcul, taux ramené au plafond du pack du prix (R8) ; le siège et une direction vendent en direct, sans commission ; règle `commission.acquisition` (`ISSUANCE` ou `COLLECTION`) dans la délégation `ORGANIZATION` d'un intermédiaire, sous double validation et recours « au nom de », `COLLECTION` sans délégation ni règle ⚠️ ; contrat rattaché à l'émission à l'organisation de l'auteur du devis, même transmis à un agent, sans changement ensuite ⚠️ ; une ligne par quittance : taux effectif pondéré par les primes des garanties (4 décimales), montant à la précision de la devise, aucune ligne pour un taux nul ; `PENDING` puis `ACQUIRED` au paiement, `CANCELLED` si l'échéance est annulée impayée ; sous `ISSUANCE`, ligne acquise à l'émission et reprise négative si l'échéance est annulée ; reprise négative acquise pour chaque quittance de remboursement ; lignes à l'émission, à l'avenant, au renouvellement ; événement `CommissionComputed` et journal du contrat ; API `getPolicyCommissions` (lignes du contrat, celles de son organisation pour un intermédiaire) et `getCommissionStatement` (bordereau du mois par date d'acquisition, total par devise, 403 pour une autre organisation, 400 pour un mois mal formé) ; écrans : section « Commissions » de la page Contrat, page « Commissions » de la souscription (mois précédent ou suivant, organisation pour l'administrateur, impression) ; parcours `e2e:subscription` : commission de l'agent général acquise à l'émission et bordereau du mois (ADR-0050 rédigé). Reportés : taux négociés par intermédiaire et commissions dégressives, mandat d'encaissement et délais de reversement de la convention, reversements et compte courant de l'intermédiaire, export comptable vers Odoo, retenues fiscales |

---

*Fin du plan directeur — version 0.13. Phase 0 engagée ; elle tranche les points du §17.2, dont le choix définitif des logiciels de gestion après preuve de concept.*
