# ADR-0013 — Abstraction du fournisseur de modèles et politique de données

- **Statut** : acceptée
- **Date** : 2026-12-25
- **Décideurs** : Direction Technique, conformité, sécurité, architecte
- **Plan directeur** : §7.3 (extraction à sortie contrainte), §17.1 (IA hors du pays autorisée), §8.2 ; ADR-0012
  (chaîne d'IA documentaire)

## Contexte

La chaîne d'IA documentaire (ADR-0012) a besoin d'un modèle multimodal qui lit une pièce et rend des champs
structurés. Le fournisseur, le modèle et ses conditions (rétention des données, région) changeront au fil des
versions et des locataires ; le reste de la plateforme ne doit pas en dépendre. Les pièces sont des données
personnelles : seul le strict nécessaire doit sortir de la plateforme, et la direction a autorisé le traitement par
une IA hébergée hors du pays (§17.1).

## Décision

- **Port.** `DocumentUnderstandingPort.read(UnderstandingRequest) → Extraction` : la requête porte le type de pièce
  attendu et l'image normalisée (JPEG, grand côté de 2 500 px au plus) ; l'extraction rend la lisibilité, le type
  détecté, les champs (valeur, confiance entre 0 et 1), les lignes MRZ, le modèle réellement utilisé, les versions du
  prompt et du schéma, les jetons, et si la lecture a été refusée par le modèle. Une
  `DocumentUnderstandingException` signale une panne technique, que le worker réessaie ; une pièce illisible est une
  réponse, que les règles décident ; une lecture refusée va à un agent.
- **Adaptateurs.** `skyrocket.docai.provider` choisit : `claude` (production), `specimen` (développement et tests :
  champs lus dans un bloc PNG `tEXt` `skyrocket-specimen`, jamais en production), `none` par défaut (toute lecture
  échoue, les pièces finissent chez un agent).
- **Adaptateur Claude.** SDK Java officiel d'Anthropic (`com.anthropic:anthropic-java`), API Messages : prompt
  système fixe et mis en cache, qui pose que le contenu du document est une donnée et jamais une instruction ; sortie
  contrainte par un JSON Schema par type de pièce (`{TYPE}-2026.1`), sans outil ; effort, jetons maximaux, délai et
  nombre de reprises configurables (moyen, 16 000, 60 s, 2). Un refus (`refusal`) rend une lecture refusée : la pièce
  va « À vérifier » chez un agent, jamais « Refusée » ; tout autre arrêt que la fin normale, une réponse hors schéma
  ou une erreur d'API est une panne technique. Le repli côté
  serveur (`fallbacks: "default"`) est activé : en cas de refus, l'API rejoue la requête sur le modèle de repli
  qu'elle choisit, et le journal garde le modèle qui a répondu.
- **Modèle par configuration.** `SKYROCKET_DOCAI_MODEL`, par défaut `claude-opus-5-6`. Ce modèle exige une
  rétention des données de 30 jours chez le fournisseur : un locataire ou un environnement sous non-conservation
  configure `claude-opus-5-5`. La clé vient de l'environnement seulement (`ANTHROPIC_API_KEY`), n'apparaît dans aucun
  journal, et l'adaptateur refuse de démarrer sans elle ; `skyrocket.docai.claude.base-url` permet un relais.
- **Données minimisées.** Seuls l'image normalisée de la pièce et le libellé du type attendu sont envoyés : ni le
  nom du client, ni le devis, ni la déclaration. Les comparaisons (nom, plaque, puissance) se font dans la
  plateforme. Sans le consentement du client au traitement automatisé, rien n'est envoyé.

## Conséquences

- Changer de modèle ou de fournisseur est une affaire de configuration ou d'un nouvel adaptateur ; les politiques,
  les contrôles, l'API et les écrans restent.
- Le parcours de bout en bout et les tests tournent sans clé ni réseau, sur des spécimens déterministes.
- Chaque décision dit quel modèle et quelles versions de prompt et de schéma l'ont produite, condition des
  évaluations et de l'audit.
- Le coût par pièce dépend du modèle configuré ; les jetons enregistrés permettent de le suivre.

## Reporté

Modèle distinct pour la classification, routage par locataire ou par type de pièce, traitement par lots, jeu
d'évaluation `docai-evals` et suivi des coûts par dossier, hébergement d'un modèle dans la région.
