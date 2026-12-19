# ADR-0009 — HAL-FORMS pour les actions possibles et RFC 9457 pour les erreurs

- **Statut** : acceptée
- **Date** : 2026-12-19
- **Décideurs** : Direction Technique, architecte
- **Plan directeur** : §8.4, §9.4, §9.5

## Contexte

Un client — écran ou agent IA — doit savoir ce qu'il peut faire ensuite sans recoder les règles métier
(« ce devis peut-il être émis ? ») et, en cas d'échec, pourquoi et comment corriger. Des erreurs hétérogènes
(texte libre, codes HTTP seuls) obligent chaque client à deviner ; des actions déduites côté client divergent
des règles du serveur.

## Décision

- **Erreurs** : toute réponse 4xx/5xx est un problème **RFC 9457** en `application/problem+json`, produit en un
  seul endroit (`ProblemDetailsAdvice`, points d'entrée de Spring Security), y compris pour les erreurs du
  framework (405, 406, 415, corps illisible). Champs : `type`, `title`, `status`, `detail`, `instance`, `code`
  stable (`ErrorCode` du noyau partagé), `retryable`, `errors[{ pointer, code, message }]` (JSON Pointer vers le
  champ fautif), `remediation[{ action, description, method?, href? }]`, `traceId`. Titres et messages en
  français ou en anglais selon `Accept-Language` (ADR-0021). Un code publié ne change jamais de sens.
- **Liens** : les représentations portent des liens **HAL** `_links` (`self`, `next`, ressources liées). Les
  listes sont paginées par curseur opaque (`items`, `nextCursor`, `_links.self/next`).
- **Actions possibles** : dès qu'une ressource a un cycle de vie (version de produit, devis, contrat), ses
  actions permises dans l'état courant et pour l'utilisateur courant sont publiées en **`_templates`
  HAL-FORMS** (méthode, cible, champs). Un client n'affiche un bouton que si le serveur publie l'action.
- Pour l'amorce (lectures seules), les représentations sont des records Java écrits à la main avec `_links`,
  pour coller exactement au contrat ; Spring HATEOAS sera réévalué avec les premiers `_templates`.

## Conséquences

- Les clients ont un seul format d'erreur à traiter ; `retryable` dit si un nouvel essai a un sens (le
  frontend ne refait une requête que dans ce cas) et `remediation` donne la marche à suivre à un agent IA.
- Le serveur reste la seule source des règles d'état ; les écrans deviennent plus simples, mais chaque
  représentation doit calculer ses actions possibles (coût à prévoir dans les modules à cycle de vie).
- Le contrat OpenAPI déclare le schéma `Problem` partagé ; Spectral exige `application/problem+json` sur les
  réponses d'erreur (ADR-0002).

## Options écartées

| Option | Raison |
|---|---|
| Erreurs propres à chaque module | Clients obligés de traiter plusieurs formats ; agents IA perdus |
| Actions déduites côté client depuis le statut | Règles dupliquées et divergentes entre écrans, partenaires et agents |
| JSON:API, Siren | Moins répandus dans l'écosystème Spring ; HAL-FORMS est pris en charge par Spring HATEOAS |

## Références

- `backend/core-platform/src/main/java/com/skyrocket/core/common/web/` (`ProblemDetailsAdvice`, `ProblemFactory`, `CursorPage`)
- `backend/shared-kernel/src/main/java/com/skyrocket/kernel/error/`
- [docs/api-guidelines.md](../api-guidelines.md) §4 et §5
- RFC 9457 (Problem Details for HTTP APIs), HAL-FORMS : https://rwcbook.github.io/hal-forms/
