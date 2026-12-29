# ADR-0044 — Workflows Arazzo : documentation exécutable, contrôlée et source des prompts MCP

- **Statut** : acceptée
- **Date** : 2026-12-29
- **Décideurs** : Direction Technique, architecte, distribution, qualité
- **Plan directeur** : §9.9 (workflows Arazzo : documentation, base des prompts MCP, guide des agents IA, tests de bout
  en bout), §9.8 (prompts MCP), §14 (tests de bout en bout) ; ADR-0011 (serveur MCP), ADR-0009 (HAL-FORMS et
  RFC 9457), ADR-0010 (idempotence et ETag)

## Contexte

Les contrats OpenAPI décrivent chaque opération, pas l'ordre dans lequel on les enchaîne. Pour souscrire une
assurance automobile, il faut retrouver le client, créer et tarifer le devis, l'émettre, faire accepter le client,
déclarer puis valider le paiement, attendre les pièces et émettre le contrat : un développeur partenaire ou un agent
IA doit aujourd'hui reconstituer ce parcours à partir des écrans ou de la documentation. Le plan directeur demande que
ces parcours soient décrits une fois, au format Arazzo, et que la même description serve de documentation, de guide
pour les agents IA, de base aux prompts MCP et de test de bout en bout.

Un document Arazzo qui n'est jamais exécuté dérive : un `operationId` renommé, un champ déplacé, une précondition
ajoutée suffisent à le rendre faux sans que personne ne le voie.

## Décision

- **Les documents vivent dans `contracts/arazzo`, à côté des contrats OpenAPI.** Arazzo 1.0.1 ; une seule source de
  description, `core`, qui désigne le contrat agrégé `/openapi/all.json` ; les étapes nomment les opérations par
  `operationId`. Deux documents au P0 :
  - `souscription-auto.arazzo.yaml` : `preparerDevisAuto`, `comparerFormules`, `emettreEtDemanderAcceptation`,
    `accepterDevis`, `demanderPaiementVirement`, `validerVirement`, `emettreContrat` ;
  - `transmission-courtier.arazzo.yaml` : `transmettreDevis`, `prendreEnCharge`.

  Un parcours est découpé en workflows qui correspondent chacun à une personne et à un moment : un workflow n'est
  jamais à cheval sur deux rôles (l'administrateur valide le virement que l'agent a déclaré).
- **Trois extensions SkyRocket par workflow.** `x-skyrocket-actors` (rôles qui l'exécutent : UNDERWRITER, BROKER,
  TENANT_ADMIN), `x-agent-risk` (le risque le plus élevé de ses étapes, au sens des contrats : read, low, high,
  critical) et, s'il en dérive un prompt MCP, `x-mcp-prompt` (`name`, et `then` : les workflows qui suivent).
- **Ce que les documents ne contiennent pas.** Ni clé d'idempotence ni langue : l'exécuteur les ajoute, une clé par
  étape, réutilisée à chaque nouvel essai de l'étape. Ni secret, ni donnée réelle. Le dépôt des pièces (multipart)
  reste hors workflow.
- **Deux contrôles en intégration continue.** Spectral (`tools/spectral/.spectral-arazzo.yaml`) applique le jeu
  `spectral:arazzo` et quatre règles SkyRocket (acteurs, risque présent et valide, description d'au moins
  40 caractères). Le contrôle de `tools/arazzo` (`npm run check`) vérifie ce que Spectral ne voit pas : chaque
  `operationId` existe dans les contrats ; chaque paramètre obligatoire (hors `Idempotency-Key` et
  `Accept-Language`) est fourni et aucun paramètre inconnu ne l'est ; le risque déclaré d'un workflow n'est pas
  inférieur à celui de ses étapes ; les workflows de `then` existent.
- **Un exécuteur minimal, `tools/arazzo`.** Node, sans dépendance autre que `yaml`. Il prend en charge les
  expressions d'exécution utiles au P0 (`$inputs`, `$steps.…outputs`, `$statusCode`, `$response.body#/…` en
  pointeur JSON, `$response.header.…`), les critères simples (`==`, `!=`, comparaisons, `&&`, `||`) et l'action
  `retry` (`retryAfter`, `retryLimit`). Un critère non tenu sans action prévue arrête le workflow avec l'étape, le
  statut HTTP et le détail RFC 9457 renvoyé par le cœur. Tout le reste (`goto`, workflows appelés en étape, JSONPath,
  XPath, critères `regex`) est refusé explicitement plutôt qu'ignoré.
- **Le cœur sert les documents.** `GET /arazzo` rend le catalogue (documents, workflows, acteurs, risque, prompt
  MCP) ; `GET /arazzo/{name}` rend le document tel qu'il est versionné (`application/vnd.oai.workflows+yaml`). Les
  deux sont publics, comme les contrats ; les documents sont lus au démarrage et un nom ne sert qu'à chercher dans
  cette table. Le catalogue des APIs (RFC 9727) et `llms.txt` les annoncent.
- **Les prompts MCP en dérivent.** La passerelle (`agent-gateway`) lit les mêmes documents et publie un prompt par
  workflow marqué `x-mcp-prompt` : `souscrire_assurance_auto` et `comparer_formules`. Ses arguments sont les entrées
  du workflow (obligatoires d'après `inputs.required`, -32602 si l'une manque) ; son message cite chaque étape avec
  l'outil MCP qui sert son `operationId`, ou « À faire par un utilisateur dans l'application » quand aucun outil ne la
  sert, puis la suite du parcours (`then`). Le prompt ne donne aucun droit : l'agent reste limité aux outils `read`
  et `low` (ADR-0011).
- **Les workflows sont exécutés de bout en bout.** Le parcours `e2e:arazzo` récupère les documents par
  `GET /arazzo`, vérifie leur cohérence avec `/openapi/all.json`, puis les exécute tels quels sur la pile locale avec
  le jeton de chaque utilisateur : l'agent va du devis au contrat émis avec son attestation (pièces valides déposées
  par l'API, virement validé par un administrateur), le courtier transmet son devis et l'agent le prend en charge ;
  un workflow rejoué sur un devis déjà accepté s'arrête à l'étape fautive. `e2e:mcp` vérifie les prompts.

## Conséquences

- Un `operationId` renommé, un paramètre obligatoire ajouté ou une opération dont le risque monte fait échouer le
  contrôle de `tools/arazzo` dans le job des contrats ; un changement de comportement (précondition, champ de réponse)
  fait échouer `e2e:arazzo`. Les documents ne peuvent plus dériver en silence.
- Les documents décrivent la plateforme telle qu'elle est : par exemple, l'attente des pièces est dans
  `emettreContrat`, parce que c'est l'émission que les pièces conditionnent, pas le contrôle final.
- Un agent IA qui découvre la plateforme trouve le catalogue des workflows dans `llms.txt` et voit, pour chacun,
  s'il peut l'exécuter (`read`, `low`) ou s'il doit le laisser à un utilisateur.
- L'exécuteur est volontairement limité : un document qui utilise une construction non prise en charge échoue à
  l'exécution avec un message explicite. Le compléter est un choix à faire quand un parcours en aura besoin.

## Reportés

- Workflows `souscription-moto`, `souscription-mrh`, `renouvellement`, `declaration-sinistre` et
  `conception-produit`, et les prompts qui en dérivent (`souscrire_assurance_moto`, `souscrire_mrh`,
  `declarer_sinistre`) : avec les produits et les phases concernés.
- `goto`, workflows appelés en étape, JSONPath, XPath et critères `regex` dans l'exécuteur.
- Dépôt des pièces (multipart) dans un workflow.
- Exécution des workflows par un agent IA au travers de la passerelle (outil `run_workflow`), avec approbation pour
  les workflows `high` et `critical` (P1).
