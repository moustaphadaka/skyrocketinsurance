# ADR-0016 — Moteur de tâches interne plutôt qu'un moteur BPMN au P0

- **Statut** : acceptée
- **Date** : 2026-12-23
- **Décideurs** : Direction Technique, Direction Juridique, architecte
- **Plan directeur** : §4.4 (cycle de vie d'une version de produit : circuit de visas), §3.5 (délégations
  chiffrées), §3.6 (séparation des tâches), §8.2 (module `task`), §8.3 (« pas de moteur BPMN au P0 »), §17.2
  n°7 (décompte des délais), ADR-0024 (journal d'audit), ADR-0028 (délégations)

## Contexte

Plusieurs circuits humains attendent une personne : la revue juridique d'une version de produit, le visa de
l'assureur porteur, la publication, les corrections demandées, l'approbation d'une délégation par un second
administrateur. Jusqu'à l'incrément 1G, rien ne disait à cette personne qu'on l'attendait : il fallait
connaître l'adresse de la version ou de la délégation. Les phases suivantes ajouteront les renvois de
souscription, la revue des pièces et la validation des paiements de sinistres.

Le §8.3 écarte un moteur BPMN au P0 : les circuits sont fixés par le métier et la plateforme, pas paramétrés par
les utilisateurs. Il faut néanmoins une corbeille commune, des délais et une trace.

## Décision

- **Module `task` interne.** Une tâche a une nature (`PRODUCT_LEGAL_REVIEW`, `PRODUCT_CARRIER_REVIEW`,
  `PRODUCT_PUBLICATION`, `PRODUCT_REWORK`, `DELEGATION_APPROVAL`, `MANUAL`), un titre bilingue, un objet (type,
  identifiant, libellé), un lien vers l'écran qui la traite, une file ou un titulaire, une échéance, un statut
  (`OPEN` ou `COMPLETED`) et, une fois terminée, une issue, un commentaire et son auteur. Table `task.task` sous
  RLS par locataire (ADR-0007).
- **Port appelé dans la transaction de l'appelant.** Les modules ouvrent et ferment leurs tâches par le port
  `Tasks` (`open`, `closeFor`), dans la même transaction que la décision métier : une transition refusée ne crée
  ni ne ferme aucune tâche, une transition acceptée ne peut pas laisser sa tâche ouverte. Pas d'événement tant
  que la boîte d'envoi transactionnelle (ADR-0015) n'existe pas. Le module `task` ne dépend d'aucun module
  métier ; l'atelier (`StudioTasks`) et les délégations dépendent de lui.
- **Files par rôle et exclusions.** Une tâche du circuit va à la file d'un rôle (`LEGAL_REVIEWER`,
  `RISK_CARRIER`, `TENANT_ADMIN`, `PRODUCT_DESIGNER`) sans être attribuée ; chacun de la file peut la prendre,
  la rendre, et la tâche reste visible de toute la file tant que personne ne l'a prise. Elle porte des
  exclusions, par sujet Keycloak et par identifiant : l'auteur d'une version ne voit pas sa revue juridique, le
  juriste qui a visé ne voit pas la publication, l'auteur d'une délégation ne voit pas son approbation. Prendre
  une tâche dont on est exclu : 403 `SEPARATION_OF_DUTIES`. Deux prises simultanées : une seule réussit, l'autre
  reçoit 409 (mise à jour conditionnelle : la ligne n'est attribuée que si personne ne l'a prise).
- **Une tâche du circuit se termine depuis son objet.** Seule une tâche libre (`MANUAL`) se termine à la main ;
  pour les autres, la réponse 409 nomme l'action qui la termine (« viser, demander des corrections ou rejeter la
  version dans l'atelier »). La corbeille ne double donc jamais une décision métier.
- **Tâches libres.** L'administrateur du locataire crée une tâche pour une file ou pour une personne, avec une
  échéance facultative.
- **Délais en heures calendaires, configurables.** `skyrocket.tasks.due-hours` fixe le délai par nature : 120 h
  pour les revues et les corrections, 48 h pour la publication et l'approbation d'une délégation, 72 h pour une
  tâche libre. Le retard n'est pas stocké : il est calculé à chaque lecture (`overdue` = ouverte et échéance
  dépassée).
- **Journal.** Création, prise, rendu et fin sont journalisés (`task.created`, `task.claimed`, `task.released`,
  `task.completed`), comme toute décision (ADR-0024).
- **API et écrans.** Contrat `task` : corbeille (`assignee` absent : attribuées et à prendre ; `me`, `claimable`,
  `all` pour l'administrateur ; `status`), résumé pour le compteur, lecture, création, prise, rendu, fin ; actions
  permises données par les liens `_links`. Microfrontend `mfe-tasks` monté par le shell sous `/taches` pour tous
  les rôles métier ; le shell affiche « Tâches (n) », relu toutes les 60 s, à chaque navigation et quand la
  corbeille signale un changement (événement `skyrocket:tasks-changed`).

## Conséquences

- Les circuits des phases suivantes (renvois de souscription, revue des pièces, validations de paiement)
  ajoutent une nature et des appels au port, sans nouveau mécanisme.
- Un compteur et une liste par utilisateur se lisent en une requête indexée (statut, file, titulaire, échéance) ;
  la pagination est faite en mémoire, suffisante pour quelques dizaines de tâches par corbeille.
- La corbeille ne connaît que des identifiants : elle ne vérifie pas qu'un titulaire de tâche libre existe dans
  l'annuaire (le module `task` ne dépend pas d'`org`).
- Reportés :
  - escalades et relances planifiées, avec verrou de planification partagé (ShedLock) ;
  - notifications par courriel ou SMS (module `notification`) ;
  - réattribution par un responsable ;
  - délais en heures ouvrées, selon le calendrier des jours fériés (§17.2 n°7) ;
  - annulation d'une tâche devenue sans objet.

## Options écartées

| Option | Raison |
|---|---|
| Moteur BPMN (Flowable, Camunda) au P0 | Circuits fixes, pas de besoin de paramétrage par les métiers ; un moteur ajoute un schéma, un modèle d'exécution et une compétence à maintenir. Réévalué si les métiers doivent un jour dessiner leurs circuits (§8.3). |
| Événements métier consommés par le module `task` | Sans boîte d'envoi transactionnelle (ADR-0015), une tâche pourrait manquer ou survivre à une transition annulée. |
| Corbeille calculée à la volée depuis les objets (versions soumises, délégations en attente) | Chaque module aurait dû exposer sa propre requête ; ni échéance, ni prise, ni trace commune. |
| Retard stocké et mis à jour par une tâche planifiée | Donnée dérivée de l'horloge, fausse entre deux passages ; le calcul à la lecture est exact et gratuit. |
