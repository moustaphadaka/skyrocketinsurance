# ADR-0012 — Chaîne d'IA documentaire : « le modèle lit, les règles décident »

- **Statut** : acceptée
- **Date** : 2026-12-25
- **Décideurs** : Direction Technique, souscription, conformité, sécurité, architecte
- **Plan directeur** : §7.3 (chaîne de traitement), §7.4 (agents et orchestration), §7.5 (rapprochement des noms),
  §8.2 (module `docai`), §16 risque n°5 (faux acceptés) ; ADR-0013 (fournisseur de modèles), ADR-0038 (émission)

## Contexte

Avant l'émission, le dossier d'un contrat automobile doit contenir des pièces valides : pièce d'identité, permis de
conduire de la bonne catégorie, carte grise du véhicule déclaré. Les vérifier à la main ralentit chaque contrat ; les
confier entièrement à un modèle multimodal expose à des faux acceptés impossibles à expliquer et à reproduire. Le plan
directeur demande une chaîne où le modèle **lit** la pièce et où des **règles versionnées décident**, avec une revue
humaine par exception, une consigne claire au client et un journal qui enregistre les versions utilisées.

La phase 2 livre une première version (identité, permis, carte grise) dans le monolithe ; la console de revue
dédiée, l'anti-fraude et le processus séparé viennent ensuite.

## Décision

- **Pièces rattachées au dossier.** Une pièce appartient au dossier du devis (numéro commun à ses révisions), pas à
  une révision : elle survit à la révision du devis. `POST /api/v1/quotes/{id}/documents` (multipart `type`,
  `file`) accepte une photo JPEG ou PNG ou un PDF de 10 Mo au plus, non vide, tant que le devis est ouvert ; le
  fichier est rangé par le module `document` (empreinte SHA-256). Une nouvelle pièce d'un type remplace la
  précédente (`SUPERSEDED`), dont la tâche de revue se ferme. Un verrou consultatif par dossier sérialise dépôts et
  décisions.
- **File en base et worker dans `core-platform`.** Le dépôt crée la pièce `PENDING` et une entrée dans
  `docai.piece_queue`. Un worker planifié (intervalle configurable, désactivé par défaut) réserve les entrées dues par
  `FOR UPDATE SKIP LOCKED` avec un bail de 5 minutes, par lots de 20, chacune dans le contexte de son locataire. Le
  traitement se fait en deux transactions séparées par l'appel au modèle, hors transaction ; la seconde relit la pièce
  sous verrou et n'écrit que si elle n'a pas changé. Une erreur technique replanifie l'essai (30 s × 2^(n−1)) ; au-delà
  de 5 essais, la pièce passe « À vérifier ». L'extraction dans un processus `docai-worker` (§8.2) est reportée :
  la file et le port (ADR-0013) la rendent possible sans changer l'API.
- **Étapes.** (1) Qualité de l'image : décodage (le PDF par sa première page), refusé sans décoder au-delà de
  40 millions de pixels lus dans l'en-tête, taille minimale du grand côté, netteté (variance du laplacien sur l'image
  réduite à 1 000 px) ; un échec bloquant décide sans appeler le modèle.
  (2) Consentement du client au traitement automatisé des pièces (ADR-0030) : sans lui, aucun appel au modèle, la
  pièce va à un agent. (3) Lecture par le port `DocumentUnderstandingPort` : type détecté, champs avec confiance,
  lignes MRZ ; une lecture refusée par le modèle va à un agent. (4) Contrôles déterministes : lisibilité, type attendu, champs obligatoires, confiance, validité à la
  date d'effet, majorité, MRZ (chiffres de contrôle et numéro), nom du client (§7.5 : normalisation, ordre
  indifférent, Jaro-Winkler, dictionnaire de variantes administré), catégorie de permis, plaque et puissance fiscale
  déclarées, structure du VIN, titulaire de la carte grise.
- **Politique de décision versionnée en fichiers.** Une politique JSON (code, version, produits) fixe par type de
  pièce l'obligation, les seuils (confiance, taille, netteté), la catégorie de permis exigée et la sévérité de chaque
  contrôle : `BLOCKING` (échec → « Refusée ») ou `REVIEW` (échec ou doute → « À vérifier »). Tous les contrôles
  passés → « Validée ». Les politiques sont lues au démarrage depuis `skyrocket.docai.policies.locations` ; une
  politique de développement couvre Auto Particulier Guinée. Sans politique pour le produit, aucune pièce n'est
  exigée.
- **Consignes déterministes.** La consigne au client ou à l'agent est tirée du premier contrôle en échec, par des
  textes bilingues fixes (« La pièce a expiré le 31/05/2024 : envoyez une pièce en cours de validité. ») : le modèle
  ne rédige rien de ce que voit le client.
- **Journal de décision.** Chaque décision enregistre les contrôles et leurs résultats, les champs lus, le modèle,
  les versions du prompt, du schéma et de la politique, et les jetons consommés ; le journal d'audit reçoit
  `document.validated`, `document.rejected` ou `document.review_required`.
- **Revue par exception.** Une pièce « À vérifier » ouvre une tâche `DOCUMENT_REVIEW` (72 heures) pour les
  souscripteurs. Un souscripteur ou un administrateur décide sous `If-Match` (`decideQuoteDocument`), avec un motif
  obligatoire de 500 caractères au plus, une pièce à vérifier ou refusée ; la tâche se ferme et le journal reçoit
  `document.decided`.
- **Émission verrouillée.** `bindQuote` refuse (409 `DOCUMENTS_INCOMPLETE`) tant qu'une pièce obligatoire de la
  politique n'est pas validée ; le panneau « Émission » le dit avant le clic.

## Conséquences

- Une décision se rejoue : mêmes champs lus et même politique donnent la même décision et la même consigne. Changer
  un seuil, c'est publier une nouvelle version de politique, visible dans le journal.
- Le modèle peut se tromper sans valider une pièce fausse à lui seul : une lecture douteuse tombe sous un contrôle de
  confiance ou de cohérence, puis chez un agent.
- La file en base suffit au volume du P0 et reste transactionnelle avec le dépôt ; elle partage la base et la mémoire
  du monolithe jusqu'à l'extraction du worker.
- L'API et l'écran « Pièces du dossier » de la souscription (état, consigne, champs lus, dépôt, décision motivée) ne
  dépendent pas du fournisseur du modèle.

## Reporté

Console de revue `mfe-docai-review` (incrément suivant), processus `docai-worker`, classification par un modèle
distinct, photos du véhicule, authenticité et fraude (empreinte perceptuelle, réutilisation, retouches), antivirus,
HEIC et PDF multipages, stockage objet, jeu d'évaluation `docai-evals` et audit par échantillonnage, arrêt d'urgence
de l'automatisation par type de pièce, pièces sénégalaises et ivoiriennes.
