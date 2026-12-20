# ADR-0026 — Référentiels communs en listes de codes, tenus par classeur Excel

- **Statut** : acceptée
- **Date** : 2026-12-20
- **Décideurs** : Direction Technique, Direction Juridique, architecte
- **Plan directeur** : §11.5 (référentiels à constituer), §10.3 (schéma `referential`), §8.5 (`mfe-admin`),
  §3 (administration globale), §11.3 (aucune valeur présumée), §16 (risque n°9), ADR-0010, ADR-0025

## Contexte

Le §11.5 liste les référentiels à constituer avant la souscription : découpage administratif, usages, genres,
marques et modèles de véhicules, types de pièces justificatives, jours fériés. Chacun prend la même forme : une
liste de codes avec un libellé bilingue, parfois un parent (la préfecture d'une région, le modèle d'une marque),
parfois quelques attributs (niveau administratif, date d'une fête). Certaines listes dépendent de la juridiction
(le découpage de la Guinée), d'autres sont communes (les marques de véhicules).

Leur contenu officiel ne nous est pas encore remis : le risque n°9 du §16 et le §11.3 interdisent de présumer une
valeur réglementaire. Les listes doivent donc pouvoir être chargées tôt, marquées comme provisoires, puis
remplacées en bloc quand la Direction Juridique remet la version validée, sans livraison de code.

## Décision

- **Une seule forme pour toutes les listes.**
  - `referential.code_list` décrit une liste : code, libellés et description bilingues, liste des parents (la
    liste elle-même pour une hiérarchie, une autre liste sinon) et attributs déclarés (code, type `TEXT`,
    `NUMBER`, `DATE` ou `BOOLEAN`, libellés, obligatoire ou non).
  - `referential.code_list_scope` porte, pour une liste et une juridiction (code ISO 3166-1, ou `*` pour une
    liste commune), le statut (`TO_VALIDATE` ou `VALIDATED`), la source et la révision.
  - `referential.code_list_item` porte les éléments : code unique dans sa portée, parent, libellés bilingues,
    attributs en JSON, validité (du, au) et rang d'affichage.
  - Les listes sont communes à tous les locataires : pas de RLS sur ce schéma.
- **Lecture publique, sans jeton.**
  - `GET /api/v1/referentials` liste les référentiels, paginé par curseur ; `GET /api/v1/referentials/{list}`
    en donne un.
  - `GET /api/v1/referentials/{list}/items?jurisdiction=` donne les éléments d'une juridiction, paginés, filtrés
    par parent (`parent`), par niveau racine (`roots=true`) ou par texte (`q`, sans tenir compte des accents).
  - Les libellés suivent `Accept-Language` ; la réponse porte `Content-Language`.
- **Mise à jour par classeur, pour la seule administration de la plateforme.**
  - `GET /api/v1/referentials/{list}/workbook?jurisdiction=` exporte la portée en XLSX, avec l'`ETag` de sa
    révision. L'export est ouvert à tous.
  - `PUT` sur la même ressource remplace **tous** les éléments de la portée. Il exige le rôle `PLATFORM_ADMIN`
    et `If-Match` sur la révision (ADR-0010) : un second administrateur qui importe sur une révision dépassée
    reçoit 412, et les deux classeurs ne sont jamais mélangés.
  - Le classeur a deux feuilles lues par rang : « Éléments » (code, parent, libellés, une colonne par attribut,
    validité) et « Propriétés » (liste B1, juridiction B2, statut B3, source B4). Un classeur d'une autre liste
    ou d'une autre juridiction est refusé à la cellule B1 ou B2.
  - Toutes les fautes sont rendues ensemble, en RFC 9457, avec un pointeur `/workbook/{feuille}/{cellule}` :
    code absent ou en double, parent inconnu, cycle dans une hiérarchie, attribut d'un mauvais type, période de
    validité inversée.
  - Un élément retiré alors qu'il est encore le parent d'éléments d'une autre liste (la marque d'un modèle) est
    refusé : 409 `RESOURCE_IN_USE`.
  - Chaque import est journalisé dans le journal chaîné du locataire de l'administrateur (ADR-0024), événement
    `referential.updated`, avec la révision, le nombre d'éléments, le statut et la source.
  - Les limites contre les classeurs hostiles sont celles des tables de décision (ADR-0025) : 1 Mio reçu,
    4 Mio décompressé, taux de compression contrôlé. Elles sont désormais communes (`WorkbookGuard`).
- **Contenu initial provisoire.** Les six portées livrées (découpage de la Guinée : 8 régions, 33 préfectures,
  5 communes de Conakry ; usages et genres de véhicules ; marques ; types de pièces ; fêtes à date fixe de 2027)
  sont au statut `TO_VALIDATE`. L'interface l'affiche en tête de chaque liste.
- **Microfrontend d'administration.** `mfe-admin` (port 3002) est monté par le shell sous `/administration`
  pour les rôles `TENANT_ADMIN` et `PLATFORM_ADMIN`. Il liste les référentiels, montre les éléments d'une
  juridiction avec recherche et navigation dans la hiérarchie, et propose l'export ; l'import n'est proposé qu'à
  `PLATFORM_ADMIN`. Le shell transmet désormais les rôles de l'utilisateur aux microfrontends
  (`MicrofrontendProps.roles`) : l'interface s'y adapte, l'API vérifie elle-même chaque droit.

## Conséquences

- Une nouvelle liste se déclare par migration (sa définition et ses attributs), puis se remplit par classeur.
- Remplacer une portée entière est simple et atomique, mais un import de 5 000 éléments réécrit toute la
  portée : c'est acceptable pour des listes mises à jour quelques fois par an.
- Les variables d'un produit ne sont pas encore liées aux référentiels (§4.2) ; ce lien viendra avec la
  souscription (phase 2), qui en aura besoin pour les listes de valeurs.
- La validation par la Direction Juridique se traduit, pour l'instant, par un import avec `VALIDATED` en B3 :
  un circuit de visa propre aux référentiels n'est pas mis en place.
- Reporté : historique consultable des révisions d'une portée, fêtes à date lunaire calculées, référentiels du
  Sénégal et de la Côte d'Ivoire.

## Options écartées

| Option | Raison |
|---|---|
| Une table par référentiel | Sept tables, sept API et sept écrans pour une même forme ; une liste nouvelle demanderait du code. |
| Modification élément par élément dans l'interface | Les listes officielles arrivent en tableur ; une saisie à la main finirait par différer de la source. |
| Listes par locataire, avec RLS | Le découpage administratif ou les marques sont les mêmes pour tous ; les dupliquer les ferait diverger. |
| Fusion d'un classeur avec la portée existante | Une ligne absente serait ambiguë (supprimée ou oubliée) ; le remplacement complet rend le classeur seule source. |
