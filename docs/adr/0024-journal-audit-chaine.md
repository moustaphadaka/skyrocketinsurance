# ADR-0024 — Journal d'audit chaîné par locataire

- **Statut** : acceptée
- **Date** : 2026-12-19
- **Décideurs** : Direction Technique, Direction Juridique, architecte
- **Plan directeur** : §8.6, §4.5, §3.4

## Contexte

Le circuit de validation d'un produit (rédaction, visa juridique, visa de l'assureur porteur, publication)
engage des personnes nommées : en cas de litige ou de contrôle de l'autorité de supervision (CIMA), il faut
prouver qui a fait quoi, quand, et sur quel contenu. Un journal applicatif ordinaire ne prouve rien : une
ligne peut être modifiée ou supprimée sans laisser de trace. Les mêmes besoins viendront avec les devis, les
contrats et les encaissements.

## Décision

- Le module `audit` tient un journal en ajout seul, `audit.entry`, une chaîne par locataire. Chaque entrée
  porte `sequence` (1, 2, 3… sans trou), `occurred_at`, l'acteur (`actor_subject`, `actor_name`), l'action en
  minuscules pointées (`product.version.approve_legal`), l'objet (`object_type`, `object_id`, `object_label`),
  des `details` JSON, l'empreinte de l'entrée précédente (`previous_hash`) et la sienne (`hash`).
- **Empreinte** : SHA-256, en hexadécimal minuscule, du tableau JSON compact
  `[previousHash, sequence, occurredAt, tenantId, actorSubject, actorName, action, objectType, objectId,
  objectLabel, details]`, où `occurredAt` est écrit en ISO-8601 UTC à la microseconde
  (`2027-11-03T10:15:00.123456Z`) et `details` en JSON canonique (clés triées à toute profondeur, nombres
  décimaux sans perte). La première entrée d'une chaîne a pour `previousHash` 64 zéros. Le tableau JSON
  délimite chaque champ : aucune concaténation ambiguë.
- **Tête de chaîne** : `audit.chain_head` garde la dernière séquence et la dernière empreinte du locataire.
  Elle est verrouillée à chaque ajout, ce qui ordonne les ajouts concurrents, et révèle la suppression des
  dernières entrées.
- **Même transaction** : `AuditTrail.record(...)` exige une transaction en cours (`MANDATORY`) ; le fait
  métier et son entrée d'audit sont validés ou annulés ensemble.
- **Droits** : le rôle applicatif ne peut que lire et insérer dans `audit.entry` (ni `UPDATE`, ni `DELETE`) ;
  l'isolation par locataire (RLS, ADR-0007) s'applique comme ailleurs.
- **Vérification** : `GET /api/v1/audit/verification` (rôle `TENANT_ADMIN`) relit la chaîne sur un instantané
  cohérent et recalcule chaque empreinte ; la réponse donne le nombre d'entrées vérifiées et la première
  séquence invalide (entrée modifiée, insérée, supprimée, ou tête qui ne correspond plus).
- **Lecture** : l'historique d'un objet (`entriesFor(objectType, objectId, page)`) alimente par exemple
  l'onglet « Historique » d'une version de produit, avec les noms d'actions exposés par l'API
  (`VERSION_APPROVE_LEGAL`…).

## Conséquences

- Une modification directe en base est détectable par simple appel de la vérification ; un visa enregistre en
  outre l'empreinte de la définition qu'il approuve (ADR-0010).
- Les ajouts d'un même locataire sont sérialisés par le verrou de la tête de chaîne : acceptable au volume
  attendu (quelques faits par minute et par locataire), à mesurer avant la souscription en ligne.
- La chaîne prouve l'intégrité, pas l'antériorité : un administrateur de la base pourrait recalculer toute la
  chaîne. Des points de contrôle signés et publiés hors de la base (empreinte de tête horodatée) sont prévus ;
  c'est le signal pour compléter cette décision avant la mise en production.
- Le format de l'empreinte est figé : le changer impose une nouvelle version de chaîne, jamais une
  réécriture.

## Options écartées

| Option | Raison |
|---|---|
| Journal applicatif (fichiers, outil d'observabilité) | Modifiable sans trace ; rétention et accès non maîtrisés. |
| Tables d'historique par déclencheur | Elles disent ce qui a changé, pas qui l'a décidé ni dans quel circuit ; pas d'intégrité. |
| Chaîne globale, tous locataires | Un locataire ne pourrait pas vérifier sa chaîne sans voir celle des autres (RLS). |
| Registre externe (blockchain, service d'horodatage seul) | Coût et dépendance hors du pays au P0 ; l'horodatage externe des têtes viendra en complément. |

## Références

- `backend/core-platform/src/main/java/com/skyrocket/core/audit/` (`AuditTrail`, `internal/AuditHashes`)
- `backend/core-platform/src/main/resources/db/migration/audit/V2026_12_20_0910__journal_audit.sql`
- Contrat : `contracts/openapi/audit.yaml`
- Tests : `AuditTrailTest` (entrée altérée ou supprimée, ajouts simultanés, rôle applicatif sans `UPDATE` ni
  `DELETE`, une chaîne par locataire), `AuditApiTest`
