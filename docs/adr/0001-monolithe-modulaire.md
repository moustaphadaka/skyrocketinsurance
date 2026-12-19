# ADR-0001 — Monolithe modulaire (Spring Modulith) et deux processus spécialisés

- **Statut** : acceptée
- **Date** : 2026-12-19
- **Décideurs** : Direction Technique, architecte
- **Plan directeur** : §8.1, §8.2, §8.3

## Contexte

La plateforme couvre une vingtaine de domaines (produits, tarification, devis, contrats, quittances,
attestations, sinistres…) mais démarre avec une équipe resserrée et une infrastructure en partie locale (§8.9).
L'émission d'un contrat doit produire le contrat, la quittance et l'attestation dans une même transaction.
Des microservices dès le départ imposeraient des transactions distribuées, une exploitation lourde et un coût
que rien ne justifie au P0.

## Décision

- Le backend métier est **un seul processus**, `core-platform` (Spring Boot 4), découpé en **modules
  applicatifs** Spring Modulith : un paquet de premier niveau par domaine sous `com.skyrocket.core`
  (`org`, `referential`, `product`… puis `rating`, `quote`, `policy`…), plus `common` (sécurité, locataire,
  erreurs, pagination) et `discovery` (catalogue d'APIs).
- Deux processus séparés viendront plus tard : `docai-worker` (charge et cycle de vie différents) et
  `agent-gateway` (surface exposée aux agents IA, isolée pour la sécurité, ADR-0011).
- Les frontières sont **vérifiées par un test** : `ModularityTest` appelle
  `ApplicationModules.of(CorePlatformApplication.class).verify()` (cycles, accès aux paquets internes).
  ArchUnit complétera ces règles pour l'intérieur des modules (domaine sans framework).
- Chaque module possède **son schéma PostgreSQL** et **son dossier de migrations Flyway**
  (`db/migration/{module}`) ; aucune jointure entre schémas. Les besoins transverses passent par l'API interne
  du module ou par des modèles de lecture.
- Ce qui est partagé par tous les modules sans logique métier vit dans `shared-kernel` (montants, devises et
  arrondis, identifiants UUID v7, codes d'erreur stables).
- La communication asynchrone entre modules passe par des événements persistés dans la même transaction
  (outbox Spring Modulith) — introduite avec le premier événement publié (ADR-0015).

## Conséquences

- Transactions locales, débogage et déploiement simples ; un seul artefact à exploiter au P0.
- La discipline repose sur les tests de modularité : un module qui lit le schéma d'un autre ou importe ses
  classes internes casse le build.
- Extraire un module en service revient à le déployer seul et à externaliser ses événements (déjà au format
  CloudEvents). Critères d'extraction : besoin d'échelle différent, autonomie d'une équipe, cadence de livraison.
- Un historique Flyway unique (versions horodatées, un dossier par module) : un module extrait recevra son propre
  historique.

## Options écartées

| Option | Raison |
|---|---|
| Microservices dès le P0 | Transactions distribuées pour l'émission, coût d'exploitation, équipe trop petite |
| Monolithe sans frontières vérifiées | Dérive vers un couplage qui empêcherait toute extraction future |
| Un historique Flyway par schéma | Complexité de configuration sans bénéfice tant que tout est déployé ensemble |

## Références

- `backend/core-platform/src/test/java/com/skyrocket/core/ModularityTest.java`
- `backend/core-platform/src/main/resources/db/migration/`
- Spring Modulith : https://docs.spring.io/spring-modulith/reference/
