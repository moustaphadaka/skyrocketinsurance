# ADR-0010 — Idempotence, ETag et opérations longues

- **Statut** : acceptée
- **Date** : 2026-12-19
- **Décideurs** : Direction Technique, architecte
- **Plan directeur** : §9.6, §4.5, §8.4

## Contexte

Les clients de l'API (écrans du back-office, scripts, agents IA) travaillent sur des réseaux qui coupent :
une réponse perdue ne dit pas si la requête a été appliquée. Renvoyer une création ou une transition à
l'aveugle peut la faire deux fois (deux produits, deux visas, demain deux contrats ou deux encaissements).
Par ailleurs plusieurs personnes agissent sur la même ressource : un rédacteur enregistre une définition
pendant qu'un juriste la vise. Sans contrôle, la dernière écriture efface la précédente, et un visa peut
porter sur un contenu que son auteur n'a jamais lu.

## Décision

- **Idempotence des `POST`** (brouillon IETF *Idempotency-Key*) : tout `POST` sous `/api/v1/` exige l'en-tête
  `Idempotency-Key` (1 à 255 caractères ASCII imprimables), propre au locataire. `IdempotencyFilter` réserve
  la clé avant le traitement, puis conserve la réponse 72 heures dans `common.idempotency_record` avec
  l'empreinte de la requête (SHA-256 de la méthode, du chemin, de la requête, de `If-Match` et du corps).
  - même clé, même requête : la réponse conservée est renvoyée sans nouveau traitement (statut, corps,
    `Location`, `ETag`, `Content-Language`) ;
  - même clé, autre requête : `422 IDEMPOTENCY_KEY_REUSED` ;
  - même clé pendant le traitement : `409 IDEMPOTENCY_KEY_IN_USE` avec `Retry-After` ; une réservation de plus
    de 5 minutes est considérée comme abandonnée ;
  - les réponses 2xx et 4xx sont conservées, jamais les 5xx : après une erreur du serveur, la même clé peut
    être réessayée.
- **Concurrence optimiste** : l'ETag d'une ressource modifiable est son numéro de version entre guillemets
  (`"3"`). Toute modification (`PUT` d'une définition, transition du circuit) exige `If-Match` avec l'ETag lu :
  absent, `428 PRECONDITION_REQUIRED` ; périmé, `412 PRECONDITION_FAILED` avec une piste de relecture
  (`remediation` vers `self`). `If-Match: *` n'est pas accepté. La mise à jour SQL est conditionnée par la
  version lue ; si elle ne touche aucune ligne, la version est relue et la requête reçoit 412.
- **Visas sur une empreinte** : soumettre une version fige l'empreinte SHA-256 de sa définition ; chaque visa
  enregistre l'empreinte qu'il approuve. La publication n'est possible que si les visas portent sur
  l'empreinte courante.
- **Côté écran** : la clé d'idempotence est créée à l'ouverture d'une boîte d'action et réutilisée pour chaque
  nouvel envoi du même contenu ; elle est renouvelée quand la saisie change, puisque le serveur refuserait la
  même clé pour un autre corps. Un 412 ne recharge jamais la ressource sans l'accord de l'utilisateur : l'écran
  propose « Recharger » et garde la saisie jusque-là.
- **Opérations longues** (génération de documents, imports, calculs de bordereaux) : à venir. Elles
  répondront `202 Accepted` avec `Location` vers une ressource d'opération (`status`, `progress`, lien vers le
  résultat ou problème RFC 9457), créée elle aussi sous `Idempotency-Key`. Aucune n'existe dans l'incrément 1A.

## Conséquences

- Un client peut toujours renvoyer une requête dont il n'a pas reçu la réponse : c'est la règle à suivre pour
  un agent IA comme pour un écran.
- Chaque `POST` coûte une écriture de plus (réservation puis réponse) ; les clés expirées sont purgées à
  chaque réservation, sans tâche planifiée.
- Les écrans doivent garder l'ETag de ce qu'ils affichent et le renvoyer ; c'est fait une fois dans
  `@skyrocket/api-client` (`submitTemplate`, `updateProductDefinition`).
- À surveiller : la taille de `common.idempotency_record` (corps conservés) et le taux de 409/412, signe de
  conflits d'usage à traiter dans les écrans plutôt que dans l'API.

## Options écartées

| Option | Raison |
|---|---|
| Idempotence facultative | Le client qui en a le plus besoin (réseau instable, agent IA) est celui qui l'oublierait. |
| Dernière écriture gagnante | Un visa pourrait porter sur un contenu non lu ; inacceptable pour un produit réglementé. |
| Verrous pessimistes (« édité par… ») | Verrous oubliés, gestion des expirations ; l'ETag suffit pour des modifications rares. |
| ETag par empreinte du contenu | Plus coûteux à calculer et sans gain : le numéro de version change à chaque écriture. |

## Références

- `backend/core-platform/src/main/java/com/skyrocket/core/common/web/idempotency/` (filtre et stockage)
- `backend/core-platform/src/main/java/com/skyrocket/core/common/web/EntityTags.java`
- `backend/core-platform/src/main/resources/db/migration/common/V2026_12_20_0900__idempotence.sql`
- Tests : `IdempotencyTest`, `EntityTagsTest`, `ProductCircuitApiTest` (rejeu, visas concurrents 200 + 412)
- Écrans : `frontend/apps/mfe-product-studio/src/studio/ActionDialog.tsx`, `DefinitionEditor.tsx`
- Brouillon IETF *The Idempotency-Key HTTP Header Field* ; RFC 9110 §13.1.1 (`If-Match`)
