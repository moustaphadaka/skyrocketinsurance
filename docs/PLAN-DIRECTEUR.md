# Plan directeur — SkyRocket Insurance

**Plateforme IARD de bout en bout : usine à produits, souscription, contrats et sinistres, prête pour les agents IA**

Marchés : **Guinée (P0)**, Sénégal, Côte d'Ivoire · Périmètre initial : **IARD Particuliers** (automobile, deux/trois-roues, multirisque habitation) · Évolution prévue : **IARD Entreprises**

| Élément | Valeur |
|---|---|
| Version | 0.1 — proposition soumise à validation |
| Date | 18 décembre 2026 |
| Statut | **Plan uniquement : aucun développement avant votre GO** |
| Branche de travail | `claude/peaceful-hypatia-xu5w9m` |

**Légende**

| Symbole | Signification |
|---|---|
| ✅ | Décision proposée, à confirmer au GO |
| ⚠️ | Point réglementaire ou terrain à faire valider (Direction Juridique, métier) avant tout paramétrage |
| ❓ | Question ouverte (liste consolidée au §17) |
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
- [17. Décisions attendues pour le GO](#17-décisions-attendues-pour-le-go)
- [Annexes](#annexes)

---

## 0. Synthèse exécutive

### 0.1 La vision en une phrase

SkyRocket Insurance est une plateforme unique qui permet à un assureur opérant en Afrique de l'Ouest de **concevoir ses produits IARD sans écrire de code**, de les **faire valider juridiquement**, de les **publier**, puis de les **distribuer** par ses agents, ses délégataires, ses courtiers et des agents IA, **du besoin du client jusqu'au contrat en gestion et au règlement des sinistres**.

### 0.2 Deux concepts, un seul cycle de vie

| Concept | Utilisateurs | Ce qu'il produit |
|---|---|---|
| **1. Usine à produits** | Direction Technique (conçoit), Direction Juridique (valide), Administration globale (publie) | Des **versions de produits immuables** : marché, cible, formules, garanties, plafonds, franchises, clauses, questionnaire de risque, pièces exigées, règles de souscription, tarif, modèles de documents contractuels |
| **2. Souscription et gestion** | Agents souscripteurs et délégataires, courtiers, gestionnaires sinistres, agents IA | Clients, devis, contrats, quittances, attestations, avenants, renouvellements, résiliations, sinistres |

Le concept 2 ne connaît **que** des produits publiés par le concept 1 : aucune règle métier de produit n'est codée en dur dans la souscription.

### 0.3 Décisions structurantes proposées

| # | Décision ✅ | Pourquoi |
|---|---|---|
| 1 | **Le produit est une donnée versionnée, jamais du code** | Lancer ou modifier un produit = configuration, validation, publication. Aucune livraison logicielle, traçabilité totale, contrats toujours rattachés à la version exacte souscrite. |
| 2 | **Packs juridictionnels** par pays | La Guinée relève de son propre code des assurances (loi L/2016/034/AN), le Sénégal et la Côte d'Ivoire du Code CIMA. Taxes, règles de prise d'effet, mentions légales, documents et référentiels deviennent des paramètres datés : ajouter un pays = configuration. |
| 3 | **Multi-tenant, multi-entités, multi-devises dès le P0** | Une entité agréée par pays (GNF, XOF, USD possible), réseau multi-intermédiaires. Aucune refonte à l'ouverture du Sénégal, de la Côte d'Ivoire ou d'une offre SaaS. |
| 4 | **Personnes physiques et morales, objets de risque génériques et multiples** | Les mêmes structures porteront les flottes, les multi-sites, la coassurance et la réassurance de l'IARD Entreprises. |
| 5 | **Monolithe modulaire Spring Boot + 2 processus spécialisés** | Équipe resserrée, cohérence transactionnelle (contrat + quittance + attestation), exploitation simple. Frontières de modules vérifiées automatiquement : extraction en microservices possible sans réécriture. |
| 6 | **Microfrontends React (Module Federation) découpés par domaine métier** | Équipes autonomes, déploiements indépendants, PWA mobile-first avec saisie hors-ligne pour le terrain. |
| 7 | **PostgreSQL unique, un schéma par module, contrats bi-temporels, audit chaîné** | Répondre de façon exacte et prouvable à « quelle couverture était en vigueur à la date du sinistre, telle que connue à telle date ? ». |
| 8 | **API-first et agent-ready** | OpenAPI 3.1 contract-first, actions possibles exposées dans chaque réponse (HAL-FORMS), erreurs RFC 9457 actionnables, idempotence, simulation, workflows Arazzo, `llms.txt`, serveur MCP : un agent IA exécute un parcours complet sans documentation externe. |
| 9 | **Validation documentaire automatique : « le modèle lit, les règles décident »** | Extraction multimodale, contrôles déterministes, cohérence croisée et anti-fraude. Intervention humaine uniquement par exception, plus un audit par échantillonnage. |
| 10 | **Conformité dès la conception** | Prise d'effet subordonnée au paiement (art. 13 du Code CIMA), traçabilité de chaque étape de la vente numérique (règlement CIMA n°01 de 2024), protection des données (Guinée, Sénégal, Côte d'Ivoire), dossier de preuve électronique. |
| 11 | **Séparation des pouvoirs et délégations chiffrées** | Concevoir ≠ valider ≠ publier. Plafonds de souscription et de règlement par utilisateur, double validation au-delà des seuils. |
| 12 | **Mobile money d'abord** | Orange Money représente environ 92 % des comptes de monnaie mobile en Guinée (mi-2025). Caisse agence tracée en secours. Attestations numériques à QR code et gestion des stocks papier. |
| 13 | **Indépendance vis-à-vis des fournisseurs d'IA** | Modèles appelés derrière des interfaces (ports), modèles, prompts et seuils versionnés et évalués en continu. |
| 14 | **Hébergement portable** | Kubernetes standard. Localisation (cloud ou datacenter régional) décidée en phase 0 selon l'avis juridique sur les transferts de données. |

### 0.4 Phasage résumé

| Phase | Contenu | Durée indicative |
|---|---|---|
| 0 | Cadrage, validations juridiques, fondations techniques | 4 semaines |
| 1 | Socle et usine à produits (Auto, Moto, MRH Guinée) | 10 semaines |
| 2 | Souscription de bout en bout (devis → contrat), IA documentaire v1, Orange Money | 14 semaines (en chevauchement) |
| 3 | Gestion des contrats et des sinistres | 12 semaines (en chevauchement) |
| 4 | Durcissement, pilote à Conakry, généralisation en Guinée | 10 semaines |
| 5 | Sénégal et Côte d'Ivoire (Code CIMA) | environ 20 semaines |
| 6 | IARD Entreprises | à planifier |

Mise en production en Guinée visée **9 à 10 mois après le GO** avec 4 équipes, ou 14 à 16 mois avec 2 équipes. Détail au [§15](#15-feuille-de-route).

### 0.5 Ce qu'il faut trancher pour démarrer

Les décisions du [§17](#17-décisions-attendues-pour-le-go), en priorité : le modèle d'affaires (assureur, délégataire adossé à un assureur ou éditeur SaaS), l'hébergement et la position juridique sur l'usage d'un modèle d'IA hébergé hors du pays, les produits et tarifs existants à reprendre, l'ouverture des comptes marchands Orange Money (délai long, à lancer dès la phase 0) et le format des attestations automobiles en Guinée.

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
| Attestation automobile | Format et éventuelle dématérialisation à confirmer ⚠️ | Dématérialisation en cours ⚠️ | **Attestation électronique à QR code** via la plateforme de l'ASA-CI depuis 2023, contrôlable à partir de la plaque ⚠️ |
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
| Produits | Auto particulier (tourisme, promenade et affaires), deux/trois-roues (usage privé, livraison, taxi-moto), MRH (locataire, propriétaire occupant, propriétaire non occupant) | IARD Entreprises (P2), produits affinitaires (P1) |
| Usine à produits | Méta-modèle complet, tarification, règles, clauses, documents, tests, simulation d'impact, workflow conception → juridique → publication | Import DMN, copilote IA avancé (P1) |
| Souscription | Parcours complet, devis, transmission courtier → agent, paiement, émission, attestation | Portail client en libre-service (P1), USSD (P2) |
| Gestion | Avenants principaux, renouvellements, relances, résiliations, suspensions, ristournes | Régularisations de prime (P2) |
| Encaissement | Orange Money, caisse agence, virement ; quittances ; commissions ; export comptable | Autres portefeuilles mobiles (P1), cartes bancaires (P2) |
| Sinistres | Déclaration → règlement des dommages matériels (auto, moto, MRH), ouverture et provision des dossiers corporels | Calculateur corporel complet (P1), portail prestataires (P1) |
| IA | Validation automatique des pièces de souscription (identité, permis, carte grise, photos), extraction des pièces sinistres, score de fraude par règles | Agent conversationnel WhatsApp (P1/P2), estimation des dommages par photo (P1) |
| Agents IA | OpenAPI, `llms.txt`, Arazzo, serveur MCP (catalogue, éligibilité, devis) | Outils MCP à fort impact avec approbation (P1), A2A (P2) |
| Réassurance et coassurance | Structures de données présentes, codes de traités sur les garanties, contrôle de capacité | Écrans, bordereaux, facultatives (P1/P2) |

### 2.3 Canaux

| Canal | Utilisateurs | Phase |
|---|---|---|
| Back-office web (shell + microfrontends) | 6 profils et rôles de support | P0 |
| PWA mobile terrain (même code, écrans adaptés) | Agents, courtiers, gestionnaires en déplacement | P0 |
| Lien sécurisé + WhatsApp + SMS (pièces, devis, acceptation, paiement, attestation) | Clients | P0 |
| APIs partenaires (assurance embarquée : banques, opérateurs, fintechs) | Partenaires | P1 |
| Serveur MCP et APIs pour agents IA | Agents IA internes et externes | P0 (lecture et devis) puis P1 |
| Portail client en libre-service | Clients | P1 |
| Agent conversationnel WhatsApp (devis, sinistre) | Clients | P1/P2 |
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
- **Actions** : publier, programmer, suspendre et retirer les versions de produits ; gérer les tenants, entités, organisations, intermédiaires, conventions, utilisateurs, rôles et délégations ; activer les packs juridictionnels ; administrer référentiels, intégrations (paiement, SMS, WhatsApp, attestation), agents IA (registre, droits, quotas, arrêt d'urgence), stocks d'attestations ; consulter l'audit ; procédure d'accès d'urgence.
- **Principe** : des droits absolus, **mais jamais anonymes ni silencieux**. Toute action est journalisée dans l'audit non modifiable ; publier sans visa juridique est interdit par défaut et n'est possible que par une procédure d'urgence explicitement activée, justifiée et notifiée à la Direction Juridique.

#### D. Agent souscripteur / délégataire — souscription de bout en bout

- **Mission** : souscrire pour le client de bout en bout, jusqu'à la contractualisation et la mise en gestion.
- **Actions** : client et besoin, déclaration du risque, pièces, tarification, devis, acceptation, encaissement, **émission du contrat**, attestation, mise en gestion ; avenants, renouvellements, suspensions, résiliations dans la limite de sa délégation ; **reprise des dossiers transmis par les courtiers** ; arbitrage des renvois dans ses limites ; revue des pièces signalées par l'IA (s'il est habilité) ; caisse et stock d'attestations ; suivi de ses commissions.
- **Variantes** : agent général (mandataire de l'assureur), souscripteur interne (siège ou agence directe), délégataire de souscription (gestion déléguée). Elles diffèrent par la délégation, la rémunération et le périmètre visible.

#### E. Courtier — souscription jusqu'à la contractualisation, puis transmission

- **Mission** : conseiller le client (mandat, devoir de conseil) et préparer un dossier complet.
- **Actions** : client et besoin, déclaration du risque, pièces, tarification, devis, acceptation du client, puis **transmission à un agent ou délégataire** qui finalise la contractualisation et la mise en gestion ; suivi du statut du dossier ; demandes d'avenant ou de résiliation pour ses clients ; déclaration de sinistre ; portefeuille et commissions. Si la convention l'autorise, encaissement de la prime pour le compte de l'assureur.
- **Ne peut pas** : émettre le contrat ni délivrer l'attestation, sauf délégation spécifique (courtier délégataire).

#### F. Gestionnaire sinistres

- **Mission** : instruire et régler les sinistres déclarés sur les contrats, rapidement et sans fuite.
- **Actions** : enregistrer ou compléter une déclaration, vérifier la garantie, ouvrir le dossier, missionner les experts, fixer et réviser les provisions, proposer les offres, ordonner les règlements dans sa délégation, exercer les recours, clôturer et rouvrir, traiter les alertes de fraude, communiquer avec les assurés, les tiers et les prestataires.
- **Niveaux** : gestionnaire, gestionnaire senior, responsable sinistres ; double validation des paiements au-delà des seuils.

### 3.2 Rôles complémentaires recommandés

Ils ne font pas partie des six profils demandés mais sont nécessaires en production ; ils peuvent être activés plus tard sans changement de conception.

| Rôle | Pourquoi |
|---|---|
| Finance et encaissements | Rapprochements, reversements des intermédiaires, remboursements, exports comptables |
| Audit et conformité (lecture seule) | Contrôle interne, autorité de contrôle, commissaires aux comptes |
| Superviseur de réseau / chef d'agence | Pilotage d'une agence, réaffectation des dossiers, validation de caisse |
| Revue documentaire centrale | Traitement des rares pièces que l'IA renvoie en revue, si l'on ne veut pas charger les agents |
| Client (P1) | Libre-service : devis, paiement, attestation, déclaration de sinistre |
| Agent IA (identité machine) | Droits limités, quotas, approbation humaine des actions sensibles (voir §9) |
| Prestataires (P1) : experts, garages, dépanneurs | Missions, devis, rapports, factures |

### 3.3 Modèle organisationnel

```mermaid
flowchart TD
  T["Tenant<br/>client de la plateforme"] --> E1["Entité légale Guinée<br/>assureur agréé, GNF"]
  T --> E2["Entité légale Sénégal<br/>XOF"]
  T --> E3["Entité légale Côte d’Ivoire<br/>XOF"]
  E1 --> D1["Directions<br/>Technique, Juridique, Sinistres, Finance"]
  E1 --> N1["Réseau direct<br/>agences et bureaux"]
  E1 --> N2["Agents généraux<br/>et délégataires"]
  E1 --> N3["Cabinets de courtage"]
  N1 --> P1["Points de vente<br/>et utilisateurs"]
  N2 --> P2["Points de vente<br/>et utilisateurs"]
  N3 --> P3["Utilisateurs courtiers"]
```

Chaque intermédiaire est lié à une entité par une **convention de distribution** : produits autorisés, barèmes de commission, droit d'encaisser ou non, délais de reversement, délégation de souscription, agents de rattachement pour les transmissions (courtiers).

### 3.4 Matrice des droits (vue simplifiée)

Légende : ✔ = autorisé · ◐ = autorisé dans la limite de la délégation ou de la convention · 👁 = lecture · — = interdit. DT = Direction Technique, DJ = Direction Juridique, ADM = Administration globale, AG = agent souscripteur/délégataire, CO = courtier, GS = gestionnaire sinistres.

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
| Encaisser une prime | — | — | ✔ | ✔ | ◐ (convention) | — |
| Émettre le contrat et l'attestation | — | — | ✔ | ✔ | ◐ (courtier délégataire) | — |
| Avenant, suspension, résiliation | — | — | ✔ | ◐ | demande | — |
| Déclarer un sinistre | — | — | ✔ | ✔ | ✔ | ✔ |
| Provisionner, régler, recourir | — | — | ✔ | — | — | ◐ |
| Valider un paiement de sinistre au-delà du seuil | — | — | — | — | — | ◐ (senior, responsable) |
| Consulter le journal d'audit | 👁 (ses objets) | 👁 | ✔ | 👁 (ses objets) | 👁 (ses objets) | 👁 (ses objets) |

La visibilité des données est en plus restreinte par **périmètre organisationnel** : un courtier ne voit que son portefeuille ; un agent voit ses dossiers et ceux qui lui sont transmis ; un chef d'agence voit son agence ; un gestionnaire sinistres voit les dossiers de son entité ou de son équipe.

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

Côté sinistres, chaque niveau a un plafond de provision et de règlement ; au-delà, la décision est transmise au niveau supérieur, puis à un comité.

L'API expose un service « puis-je ? » (`GET /api/v1/permissions/check`) qui renvoie la décision **et sa raison** : utile aux écrans comme aux agents IA.

### 3.6 Séparation des tâches et garde-fous

1. Un concepteur ne peut pas viser son propre produit ; un juriste ne peut pas publier ; l'administration ne publie qu'une version visée (sauf procédure d'urgence tracée).
2. Celui qui crée un bénéficiaire de paiement de sinistre ne peut pas valider le paiement correspondant.
3. Un agent ne peut pas arbitrer un renvoi sur un dossier qu'il a lui-même créé au-delà de son niveau.
4. Toute modification de délégation, de taux de taxe ou de barème de commission est soumise à double validation et notifiée.
5. Les comptes de service et les agents IA n'ont jamais de droits supérieurs à ceux de l'humain pour lequel ils agissent.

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
| **Marché et cible** | Juridiction, entité porteuse, segment, sous-cibles, zones, canaux et intermédiaires autorisés, période de commercialisation | Particuliers de Conakry ; taxis-motos membres d'un groupement partenaire ; fonctionnaires |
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
| `COEFFICIENTS` | Facteurs conditionnels | Zone, usage, âge et ancienneté de permis du conducteur, stationnement, antivol, antécédents |
| `AJUSTEMENT` | Remises et majorations bornées par la délégation | Remise commerciale, fidélité, multi-contrats, flotte (demain) |
| `PLANCHER` | Minimums réglementaires et commerciaux, appliqués **après** les remises | Tarif minimum RC ; prime minimale par garantie |
| `DUREE` | Coefficients de court terme ou prorata | Table court terme : 1, 3, 6 mois |
| `FRACTIONNEMENT` | Majoration et échéancier | Mensuel, trimestriel, semestriel |
| `FRAIS` | Coût de police (accessoires), frais Carte Brune | Barème du pack juridictionnel |
| `TAXES` | Taxes et contributions par catégorie fiscale | Taux datés du pack juridictionnel ⚠️ |
| `ARRONDI` | Règles par devise | GNF et XOF sans décimale, pas d'arrondi paramétrable |

**Décisions ✅**

- **Langage d'expression : CEL (Common Expression Language)**, avec son implémentation Java officielle. Il est non Turing-complet, typé, sans effet de bord, compilé et vérifié au moment de la soumission (les erreurs apparaissent pendant la conception, pas pendant la vente), rapide à l'exécution, et facile à produire ou à expliquer par un modèle d'IA. Alternative écartée : DMN/FEEL, plus lourd à embarquer ; un export DMN pourra être ajouté si un partenaire l'exige.
- **Tables de décision** inspirées de DMN (politiques de résultat : première règle, règle unique, somme, priorité), éditées dans une grille de type tableur avec **import et export Excel** : les actuaires gardent leurs habitudes.
- **Calcul par garantie puis agrégation** par formule, par objet et par contrat : prêt pour les contrats multi-objets.
- **Reproductibilité** : chaque devis stocke l'identifiant de version du produit, l'empreinte du modèle tarifaire, la photographie des données d'entrée et le résultat. Un recalcul donne exactement le même montant, ce qui protège en cas d'audit ou de litige.
- **Explicabilité** : la trace (arbre des étapes, valeurs intermédiaires, règles déclenchées) est exposée à l'écran et par l'API (`GET /api/v1/quotes/{id}/premium-breakdown`), avec une explication en français simple pour le client.
- **Cotation manuelle** : en cas de renvoi (et demain pour les risques d'entreprise), un souscripteur habilité saisit une prime ou un ajustement, avec justification obligatoire et bornes de délégation.
- **Bonus-malus et antécédents** : le moteur sait utiliser un historique de sinistralité ou un relevé d'information ; l'existence et les barèmes d'un système de réduction-majoration sont à confirmer par marché ⚠️.
- **Performance** : expressions compilées et tables en cache ; objectif inférieur à 150 ms par tarification côté serveur.

**Tests et simulations**

- **Jeux de tests obligatoires** : entrées et primes attendues par garantie, avec tolérance. Au démarrage, les « devis de référence » proviennent des tarifs papier actuels de l'assureur : la version numérique doit les retrouver à 100 %.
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
  LEGALLY_APPROVED --> SCHEDULED : publication programmée (ADM)
  LEGALLY_APPROVED --> PUBLISHED : publication immédiate (ADM)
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
| Publier | Administration globale | Visa valide et correspondant à l'empreinte ; conditions générales publiées ; preuve du dépôt auprès de l'autorité si la juridiction l'exige ⚠️ | Événement `product.version.published`, catalogue mis à jour, version visible des canaux choisis à la date d'effet |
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
12. Libellés présents dans toutes les langues déclarées du produit.

### 4.6 Produits de référence du P0 (Guinée)

Contenu **indicatif**, à concevoir avec la Direction Technique à partir des produits et tarifs existants, puis à faire viser par la Direction Juridique.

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

- **Variables tarifaires** : catégorie d'usage, puissance fiscale, énergie, nombre de places, valeur à neuf et valeur vénale, âge du véhicule, zone (Conakry ou intérieur), âge et ancienneté de permis du conducteur, antécédents, durée (court terme), fractionnement.
- **Éligibilité (exemples)** : conducteur majeur avec permis de catégorie B valide ; Tous Risques réservé aux véhicules de moins de N ans avec photos d'état ; vol au-delà d'une valeur seuil conditionné à un antivol.
- **Pièces** : pièce d'identité du souscripteur ; carte grise (ou certificat d'immatriculation provisoire) ; permis du conducteur habituel ; photos du véhicule (quatre faces, tableau de bord, numéro de châssis) pour les formules avec dommages ; certificat de visite technique si la juridiction l'exige ⚠️ ; justificatif de valeur pour Tous Risques ; relevé d'antécédents si réduction demandée.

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
- **Spécificités** : tarification et règles propres au taxi-moto ; remise de groupe possible avec les groupements de conducteurs ; décision métier à prendre sur l'absence de permis de catégorie A ❓.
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

- **Variables tarifaires** : statut de l'occupant, type de logement et matériaux (dur, semi-dur), toiture, nombre de pièces ou surface, capitaux (contenu déclaré ou forfait par pièce, bâtiment), zone et exposition aux inondations, protections (gardiennage, grilles, extincteur), antécédents.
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
7. Comparaison de versions ; revue juridique (commentaires, check-list, visa).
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
| 10 | Encaisser | Demande de paiement ou encaissement en caisse | Demande mobile money, reçu de caisse, virement ; confirmation et rapprochement automatiques |
| 11 | Émettre le contrat | Validation finale | Numéro de police, conditions particulières, signatures, attestation, Carte Brune, quittance, envoi au client |
| 12 | Mettre en gestion | — | Portefeuille, échéancier, renouvellement programmé, commissions, écritures comptables, cessions en réassurance, registres externes, garanties ouvertes aux sinistres |

**Parcours express RC** (auto et moto) : questions minimales, trois pièces, paiement, attestation. Objectif : moins de 5 minutes pour un agent entraîné.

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
| Contenu du dossier | Devis accepté, déclaration signée, pièces et statut de validation, mandat, commentaires, preuve de paiement si le courtier a encaissé |
| Choix du destinataire | Agent ou délégataire de la convention du courtier, routage automatique (zone, produit, charge) ou corbeille d'agence |
| Statuts visibles par le courtier | Transmis, pris en charge, complément demandé, émis, refusé (avec motif) |
| Délais | Délai cible de prise en charge (par exemple 24 heures ouvrées ❓), relance puis escalade au superviseur |
| Rémunération | Commission du courtier ; éventuels frais de gestion de l'agent émetteur selon la convention |
| Responsabilités tracées | Devoir de conseil : courtier ; décision de souscription : agent ou assureur |

### 5.4 Paiement et prise d'effet

- **Demande de paiement** : montant, devise, payeur, moyen, référence unique, expiration. États : créée, en attente (client notifié), confirmée, échouée, expirée, annulée. Remboursements par le même canal quand c'est possible.
- **Prise d'effet** : règle du pack juridictionnel. Dans la zone CIMA, la garantie commence au plus tôt à l'horodatage du paiement confirmé ; aucune attestation n'est délivrée avant. Les délais dérogatoires (jusqu'à 60 jours pour certains risques) sont des paramètres par produit et segment. La règle guinéenne est à confirmer ⚠️.
- **Mobile money** : intégration de l'API marchande de l'opérateur ou d'un agrégateur, notifications signées, interrogation de statut en secours, rapprochement quotidien automatique, traitement des paiements orphelins ou en double.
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
- **P1** : signature avancée ou qualifiée via un prestataire de services de confiance reconnu localement ⚠️.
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
| Renouvellement | Échéance annuelle ou nouveau terme court | Nouvelle période, nouvelle quittance, bonus-malus éventuel |
| Résiliation | À l'échéance, pour non-paiement, vente du véhicule, après sinistre, à la demande de l'assuré, pour aggravation refusée, décès | Ristourne éventuelle, courrier, révocation de l'attestation |
| Annulation | Erreur d'émission avant effet, nullité | Annulation des écritures et des documents |
| Duplicata | Attestation ou conditions particulières perdues | Nouveau document, traçabilité |

Les **avenants et résiliations** proposent toujours un mode **simulation** (impact financier et documents en aperçu, sans effet) avant validation.

### 5.7 Renouvellements et relances

- Génération d'une **proposition de renouvellement** N jours avant l'échéance (paramètre de produit) : re-tarification selon la politique de migration de version, mise à jour du bonus-malus éventuel, contrôle des pièces expirées (permis, visite technique).
- **Relances** multicanal (WhatsApp, SMS, appel de l'agent) à J-30, J-7, J-1 et J+1 (paramétrables), avec lien de paiement.
- **Contrat à tacite reconduction** : la quittance de renouvellement est émise ; sans paiement, la procédure de non-paiement du pack juridictionnel s'applique (mise en demeure, suspension, résiliation) ⚠️.
- **Contrat temporaire** (court terme) : pas de reconduction automatique ; le paiement du nouveau terme crée la nouvelle période ; sinon le contrat passe à `EXPIRED` et la garantie cesse.
- Portefeuille « à renouveler » par agent avec priorités (valeur, risque de départ).

### 5.8 Quittancement, encaissements et commissions

- **Quittance** : avis de prime (prime nette par garantie, accessoires, taxes, contributions). États : émise, partiellement payée, payée, annulée, remboursée. Lettrage des paiements sur les quittances.
- **Moyens de paiement** : Orange Money (P0) ; autres portefeuilles mobiles de Guinée (P1) ; Wave, Orange Money, MTN, Moov et autres au Sénégal et en Côte d'Ivoire (P1) ; espèces en agence ; virement ; carte bancaire (P2) ; prélèvement récurrent sur portefeuille mobile si l'opérateur le permet (P1).
- **Comptes des intermédiaires** : primes encaissées pour le compte de l'assureur, bordereaux de reversement, délais, relevés, compensation éventuelle avec les commissions selon la convention.
- **Commissions** : calculées à l'émission, acquises selon la règle de la convention (à l'émission ou à l'encaissement), reprises en cas d'annulation, bordereaux mensuels.
- **Comptabilité** : schéma de comptabilisation paramétrable (primes émises, taxes collectées, commissions, encaissements, sinistres) exporté vers l'ERP de l'assureur. La comptabilité générale reste hors périmètre.
- **Devises** : montants toujours accompagnés de leur devise ; taux de change datés pour le reporting.

### 5.9 Attestations et Carte Brune

- **Attestation numérique** : PDF et QR code renvoyant vers une URL de vérification signée. La page publique affiche uniquement le strict nécessaire (valide, expirée ou annulée, plaque, période, assureur) ; révocation immédiate en cas d'annulation ou de résiliation.
- **Stocks d'attestations physiques** (si le marché ou la réglementation l'exige ⚠️) : réception de lots numérotés, affectation aux agences et aux agents, consommation à l'émission (numéro saisi ou scanné), annulation et destruction avec procès-verbal, inventaires, alertes de rupture, rapprochement entre émissions et consommations pour détecter les attestations sans contrat.
- **Intégrations** : plateforme nationale de l'attestation automobile là où elle existe (Côte d'Ivoire : plateforme de l'ASA-CI ; Sénégal et Guinée à confirmer ⚠️) et bureau national de la Carte Brune (version numérique annoncée pour janvier 2027), chacun derrière un adaptateur dédié.

### 5.10 Réclamations

Exigées par le règlement CIMA sur la vente numérique et utiles partout : enregistrement multicanal, accusé de réception, délais de traitement, escalade, motifs normalisés, lien avec le contrat ou le sinistre, statistiques. Pilotage par la Direction Juridique ou la qualité. P0 : registre et circuit simple.

### 5.11 Notifications au client

| Événement | Message (WhatsApp, SMS ou e-mail selon les préférences) |
|---|---|
| Devis émis | Lien vers le devis, validité, contact de l'intermédiaire |
| Pièce rejetée | Motif simple et consigne de reprise, lien de dépôt |
| Paiement demandé ou confirmé | Montant, référence, reçu |
| Contrat émis | Conditions particulières, attestation, quittance |
| Échéance proche | Montant du renouvellement, lien de paiement |
| Sinistre enregistré | Numéro de dossier, prochaines étapes, pièces attendues |
| Offre ou règlement de sinistre | Montant, moyen de paiement, acceptation |

Modèles versionnés, validés par la Direction Juridique quand ils ont une portée contractuelle ; accusés de réception et de lecture conservés quand le canal les fournit.

### 5.12 Écrans clés

- **Souscription** : tableau de bord de l'intermédiaire (devis en cours, à relancer, transmis, renvois), fiche client, assistant de souscription en étapes, comparateur de formules, capture des pièces, récapitulatif avant acceptation, suivi du paiement, corbeille des dossiers transmis.
- **Gestion** : fiche contrat (versions, transactions, documents, quittances, sinistres), assistant d'avenant avec simulation, renouvellements, caisse, stock d'attestations, commissions.

---

## 6. Gestion des sinistres

### 6.1 Déclaration (premier avis)

- **Canaux** : agent ou courtier (back-office), client par lien sécurisé ou WhatsApp (assistant conversationnel en P1/P2), centre d'appels, agent IA via l'outil MCP de déclaration.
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
- **Corporel automobile (zone CIMA)** : préjudices indemnisables du Livre II (frais, incapacités temporaire et permanente, souffrances endurées, préjudice esthétique, préjudice économique, préjudice moral des ayants droit…), tables de conversion des rentes, délais légaux d'offre. Un **calculateur paramétrable** est prévu en P1 ; au P0, ouverture, provision et suivi des échéances. Régime guinéen à paramétrer ⚠️.
- **Avant paiement** : quittance d'indemnité ou subrogative signée électroniquement, contrôle du bénéficiaire.

### 6.7 Délégations et contrôles

- Plafonds de provision et de règlement par niveau de gestionnaire ; au-delà, validation par le niveau supérieur puis par un comité.
- Double validation des paiements au-delà d'un seuil ; la personne qui crée un bénéficiaire ne valide pas le paiement.
- Détection des factures en double, contrôle des bénéficiaires (identité, listes de sanctions pour les montants élevés).

### 6.8 IA et lutte contre la fraude

| Usage | Phase | Principe |
|---|---|---|
| Lecture des pièces sinistres (procès-verbal, devis, factures, rapports d'expertise, certificats) | P0 | Même pipeline que la souscription (§7) |
| Tri et orientation des dossiers (complexité, montant estimé, risque de fraude) | P0 (règles), P1 (modèle) | Circuit rapide pour les cas simples, par exemple bris de glace sous un seuil chez un réparateur partenaire |
| Score de fraude explicable | P0 (règles), P2 (modèle) | Sinistre précoce, déclaration tardive, incohérence entre la localisation ou l'horodatage des photos et la déclaration, photos réutilisées (empreinte perceptuelle), mêmes garages, témoins ou experts récurrents |
| Estimation préliminaire des dommages par photos | P1 | Indicative, jamais seule base de décision |
| Rédaction assistée des courriers (offre, refus motivé) | P1 | Toujours relue et validée par le gestionnaire |
| Déclaration conversationnelle sur WhatsApp | P1/P2 | Crée un dossier structuré et demande les pièces manquantes |

### 6.9 Indicateurs

Délai moyen de règlement, part des dossiers traités en circuit rapide, ratio sinistres/primes par produit, canal et zone, fréquence et coût moyen, provisions pour sinistres à payer, taux de recours, fraude détectée et évitée, satisfaction après règlement.

### 6.10 Écrans clés

Corbeille du gestionnaire (priorités, échéances légales, alertes), déclaration guidée, fiche sinistre (lignes, provisions, règlements, recours, documents, chronologie), mission d'expertise, validation des paiements, tableau de bord sinistres.
