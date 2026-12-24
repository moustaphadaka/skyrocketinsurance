# ADR-0033 — Questionnaire dynamique dans la définition du produit, réponses du devis et déclaration archivée

- **Statut** : acceptée
- **Date** : 2026-12-24
- **Décideurs** : Direction Technique, Direction Juridique, souscription, direction commerciale, architecte
- **Plan directeur** : §5.1 (étapes « besoin » et « questionnaire de souscription »), §4.5 (contrôles avant
  soumission), §4.3 (variables tarifaires), ADR-0004 (modèle tarifaire), ADR-0031 (devis), ADR-0032 (règles et
  remise)

## Contexte

Jusqu'ici, la vente demandait chaque variable tarifaire telle quelle : « puissanceFiscale », « zone »… Un
vendeur sur le terrain a besoin d'autre chose : des questions rédigées pour le client, rangées par étape (le
besoin, le véhicule, la circulation, les conditions de vente), certaines posées seulement selon une réponse
précédente (la marque de l'antivol si le véhicule en a un), et des déclarations sans effet sur le prix mais qui
engagent le client (transport rémunéré de personnes). Ce que le client a déclaré, avec le libellé exact de la
question au moment de la déclaration, doit être archivé avec le devis puis le contrat : c'est la base de toute
discussion en cas de sinistre (fausse déclaration, réduction proportionnelle).

Le questionnaire est propre à chaque produit et change avec lui : il doit suivre la version, passer par le même
circuit de validation que le tarif et se vérifier avant la soumission, comme les règles de souscription.

## Décision

- **Questionnaire dans la définition.** La définition d'une version porte, facultativement, un `questionnaire` :
  des étapes (code, titre bilingue, nature `NEED`, `RISK` ou `SALE`) et des questions (code, étape, type `TEXT`,
  `NUMBER`, `AMOUNT`, `DATE`, `LIST` ou `BOOLEAN`, libellé et aide bilingues, obligatoire, portée contractuelle,
  options, bornes, longueur maximale, conditions d'affichage). L'ordre d'affichage suit les étapes, puis les
  questions dans leur étape. Sans questionnaire, la vente demande chaque variable directement (comportement
  antérieur) : le questionnaire reste facultatif au P0.
- **Conditions structurées, pas CEL.** « Poser seulement si » est une liste de conditions, toutes requises :
  une question posée avant et des valeurs admises (oui ou non, option, texte) ou des bornes numériques
  incluses. Une condition sur une question masquée ou sans réponse est fausse. Ces conditions s'évaluent à
  l'identique dans le navigateur (et demain hors ligne) et sur le serveur, sans interpréteur d'expressions.
- **Liaison aux variables.** Une question liée (`variable`) donne sa réponse à la variable tarifaire : elle est
  obligatoire, toujours posée, de type compatible (`NUMBER` ou `AMOUNT` pour une variable numérique, dont elle
  reprend les bornes ; `LIST` dont les options sont exactement les valeurs d'une variable texte ; `TEXT` ;
  `BOOLEAN`). Les autres questions sont des déclarations pures.
- **Contrôle n°8.** Le contrôle `QUESTIONNAIRE` (« Questionnaire et variables tarifaires ») vérifie que chaque
  variable est demandée par une seule question, la compatibilité des liaisons, les codes uniques, les étapes non
  vides, les options et bornes selon le type et que chaque condition vise une question posée avant. Le contrôle
  des traductions couvre les libellés du questionnaire.
- **Réponses du devis.** Le devis porte `answers` (réponses par code de question). Avec un questionnaire, la
  saisie se fait par `answers` (envoyer `inputs` est refusé) : chaque réponse est contrôlée (type, option,
  bornes, longueur), les réponses masquées sont écartées et les variables sont déduites des questions liées. La
  tarification, la comparaison et l'émission exigent chaque question posée et obligatoire (400 `REQUIRED` sous
  `/answers/<code>`) ; les erreurs du moteur et de la remise sur une variable sont rapportées sous sa question.
- **Déclaration archivée à l'émission.** L'émission fige `declaration` : l'instant et, dans l'ordre d'affichage,
  chaque question posée avec sa nature, son libellé exact, la réponse, le libellé de l'option choisie et la
  portée contractuelle. Sans questionnaire, la déclaration reprend les variables (remise, durée et fractionnement
  en conditions de vente, le reste en déclaration du risque contractuelle). Une révision recopie les réponses,
  pas la déclaration.
- **Paquet partagé.** `@skyrocket/questionnaire` (modèle, logique des conditions et des réponses, formulaire
  accessible, textes fr/en) sert la souscription et l'aperçu de l'atelier. L'atelier montre le questionnaire par
  étape, un aperçu mobile (360 px, conditions actives) et un éditeur qui part des variables tarifaires.

## Conséquences

- Le vendeur suit des questions rédigées pour le client ; le prix ne dépend que des questions liées, la
  déclaration garde le reste.
- Le libellé déclaré est figé avec le devis émis : une nouvelle version du produit ne change pas ce que le client
  a déclaré hier.
- Les conditions étant des données, le même questionnaire pourra être rejoué hors ligne (application mobile).
- Données de démonstration : Auto Particulier Guinée 0.1 se déclare par quatre étapes et dix questions, dont la
  marque de l'antivol (conditionnelle) et le transport rémunéré (déclaration contractuelle pure).
- Reportés : types photo, géolocalisation et signature ; préremplissage depuis le client ou un devis précédent ;
  réordonnancement par glisser-déposer ; questionnaire obligatoire pour publier ; bibliothèque de questionnaires
  partagés entre produits ; recommandation de produit à l'étape « besoin » (§5.1).

## Options écartées

| Option | Raison |
|---|---|
| Conditions en CEL | Un interpréteur à embarquer dans le navigateur et l'application hors ligne ; des conditions structurées couvrent les besoins du P0 et se contrôlent simplement. |
| Questionnaire dans un référentiel séparé du produit | Il échapperait au circuit de validation et à l'empreinte de la version ; deux versions ne pourraient pas poser des questions différentes. |
| Questions liées et variables fusionnées | Les variables restent le contrat du moteur et des jeux de tests ; les questions sont la façon de les demander. |
| Déclaration recalculée à la lecture | Le libellé changerait avec une nouvelle version ; l'archive doit garder la question telle qu'elle a été posée. |
| Questionnaire obligatoire dès maintenant | Les produits existants se vendent sans ; il sera exigé quand chaque produit en aura un. |
