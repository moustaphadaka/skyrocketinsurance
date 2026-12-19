# ADR-0023 — Maven pour le build du backend

- **Statut** : acceptée — remplace la ligne « Build » du §8.4 (Gradle) et l'arborescence `backend/` du §14
- **Date** : 2026-12-19
- **Décideurs** : porteur du projet (demande du 19 décembre 2026), Direction Technique
- **Plan directeur** : §8.4, §14

## Contexte

La version 0.3 du plan retenait Gradle (Kotlin DSL) multi-projets avec un catalogue de versions et un dossier
`build-logic`. Au démarrage de la phase 0, le porteur du projet a demandé Maven : outil le plus répandu chez les
développeurs Java recrutables en Afrique de l'Ouest, build déclaratif, intégration native dans les IDE et les
outils de sécurité. Aucun code de build n'existait encore : le changement ne coûte rien.

## Décision

- Le backend se construit avec **Maven**, via le **wrapper** versionné (`backend/mvnw`, Maven 3.10.3) : aucune
  installation locale requise.
- Un **POM parent** `backend/pom.xml` (`skyrocket-backend`), qui hérite de `spring-boot-starter-parent` (versions
  et plugins gérés par Spring Boot), déclare les modules Maven (`shared-kernel`, `core-platform`, puis
  `docai-worker`, `agent-gateway`).
- Les **versions** des dépendances hors Spring Boot sont des propriétés du POM parent, importées par
  `dependencyManagement` (BOM Spring Modulith, ArchUnit, uuid-creator) : c'est l'équivalent du catalogue de
  versions Gradle.
- Les **conventions de build** (Java 25 exigé par `maven-enforcer-plugin`, configuration de Surefire) vivent
  dans le `pluginManagement`/`build` du POM parent : c'est l'équivalent de `build-logic`.
- Commande de référence, en local comme en intégration continue : `./mvnw -B verify` (tests unitaires, tests
  d'intégration sur PostgreSQL 18 avec Testcontainers, modularité, conformité au contrat).
- Images OCI par `spring-boot:build-image` et SBOM CycloneDX par `cyclonedx-maven-plugin`, ajoutés avec le
  premier déploiement.

## Conséquences

- Builds reproductibles et lisibles ; pas de logique de build impérative.
- Moins de souplesse que Gradle pour des tâches sur mesure : un besoin particulier passera par un plugin Maven
  existant ou un module dédié plutôt que par du code de build.
- Le cache de dépendances est celui de Maven (`~/.m2`), mis en cache par `actions/setup-java` en intégration
  continue ; les builds incrémentaux sont moins fins qu'avec Gradle — à surveiller quand le nombre de modules
  grandira (Maven Build Cache Extension si besoin).

## Options écartées

| Option | Raison |
|---|---|
| Gradle (Kotlin DSL), prévu au §8.4 | Demande explicite d'utiliser Maven ; aucun code de build existant |

## Références

- `backend/pom.xml`, `backend/shared-kernel/pom.xml`, `backend/core-platform/pom.xml`, `backend/mvnw`
- `.github/workflows/ci.yml` (job `backend`)
