# ADR-0021 — Internationalisation français-anglais des écrans, des notifications et des documents

- **Statut** : acceptée
- **Date** : 2026-12-19
- **Décideurs** : Direction générale (décision n°14), Direction Technique
- **Plan directeur** : décision n°14 (§17.1), §4.5, §8.5, annexe A

## Contexte

La Guinée est francophone ; l'offre SaaS et les partenaires (réassureurs, assureurs clients, investisseurs)
demandent l'anglais. La décision n°14 impose le français et l'anglais dès le P0 pour les écrans, les
notifications et les documents ; en cas de divergence, la version française des documents fait foi. Les APIs
sont utilisées par des développeurs et des agents IA de toutes langues.

## Décision

- **APIs en anglais** (noms de ressources, de champs, codes d'erreur et énumérations) ; la correspondance avec
  les termes métier français est publiée par le glossaire (`GET /api/v1/glossary`, annexe A).
- **Contenus localisés par `Accept-Language`** : le serveur rend les libellés (noms de produits, titres et
  messages d'erreur) en français par défaut ou en anglais, et répond `Content-Language`. Les textes
  paramétrables (produits, garanties, clauses) sont stockés dans les deux langues ; une version de produit ne peut être
  soumise que si ses textes existent dans les deux langues (contrôle n°12 du §4.5).
- **Écrans** : i18next, partagé en singleton entre le shell et les microfrontends ; un petit adaptateur React
  (`@skyrocket/i18n/react` : `I18nProvider`, `useTranslation`) remplace react-i18next pour tenir le budget de
  poids (ADR-0014). Chaque application déclare ses ressources ; le shell transmet la langue aux microfrontends
  par leurs props.
- **Langue par défaut : le français**, quel que soit le navigateur ; le choix de l'utilisateur est mémorisé
  (`skyrocket.locale`) et posé sur `<html lang>`.
- **Formats** : montants passés à `Intl.NumberFormat` en chaîne décimale (aucune perte de précision), devise
  ISO 4217 avec symbole étroit (« FG », « F CFA »), sans décimale pour le GNF et le XOF ; dates stockées en UTC
  et affichées avec `Intl.DateTimeFormat` ; téléphones en E.164.
- **Documents et notifications** : produits dans la langue du client ou de l'utilisateur, la version française
  faisant foi (mention portée sur les documents) — à mettre en œuvre avec les modules `document` et
  `notification`.

## Conséquences

- Tout libellé visible passe par une clé de traduction ou un texte bilingue en base ; une clé manquante dans une
  langue est une anomalie (contrôle à ajouter en intégration continue).
- Les agents IA et les intégrateurs travaillent avec un vocabulaire anglais stable, sans dépendre de la langue
  d'affichage.
- Une troisième langue (wolof, pular, malinké pour des notifications vocales ou SMS) reste possible : les
  modèles de données ne supposent pas deux langues seulement côté écrans ; les textes produits en base devront
  alors passer à une table de traductions.

## Options écartées

| Option | Raison |
|---|---|
| APIs en français | Écosystème, outils et agents IA en anglais ; vocabulaire moins stable |
| Langue du navigateur par défaut | Postes et téléphones souvent configurés en anglais ; public majoritairement francophone |
| react-i18next | Poids (bundle du shell) pour un usage limité à `t` et à la langue courante |

## Références

- `frontend/packages/i18n/` (`resolveLocale`, `formatMoney`, `createI18n`, `react.tsx`)
- `backend/core-platform/src/main/java/com/skyrocket/core/common/web/Languages.java`
- `backend/core-platform/src/main/resources/db/migration/referential/V2026_12_19_0910__glossaire.sql`
