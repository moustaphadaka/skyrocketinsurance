# ADR-0042 — Espace client : connexion par code, jeton du client et appareil de confiance

- **Statut** : acceptée
- **Date** : 2026-12-29
- **Décideurs** : Direction Technique, expérience client, sécurité, conformité, architecte
- **Plan directeur** : §5.12 (espace client : contrats, attestations, documents, quittances), §8.5 (budget de poids
  des écrans), §8.8 (ligne « Espace client »), décision n°13 ; ADR-0008 (Keycloak pour les collaborateurs),
  ADR-0039 (attestation et vérification publique), ADR-0041 (file d'envoi SMS et WhatsApp)

## Contexte

Jusqu'ici, seul le back-office lit les contrats : le client reçoit un SMS avec le lien de vérification de son
attestation, mais il ne peut ni retrouver ses contrats ni télécharger ses documents. En Guinée, beaucoup de clients
n'ont ni adresse électronique ni mot de passe à retenir, et leur téléphone est souvent partagé ou d'entrée de gamme.
Le seul identifiant fiable est le numéro de téléphone principal de la fiche. Keycloak (ADR-0008) sert les
collaborateurs : y créer un compte par client imposerait un mot de passe, un parcours d'inscription et un royaume
dont le volume et le cycle de vie n'ont rien à voir avec ceux des agents.

## Décision

- **Annuaire des locataires et marque publique.** `org.tenant_directory` (sans RLS, tenu par un déclencheur) associe
  le code public d'un locataire (`SKYROCKET`) à son identifiant. `GET /api/v1/portal/{tenant}/brand` renvoie le code,
  le nom et la couleur de la marque, jamais l'identifiant interne ; un code inconnu donne 404. L'adresse de l'espace
  client porte ce code (`/{tenant}/connexion`) : un assureur donne à ses clients l'adresse de son espace.
- **Connexion par code à usage unique.** `POST /api/v1/portal/{tenant}/sign-in` reçoit un téléphone et répond
  toujours la même chose (défi, échéance, délai avant un nouveau code), que le numéro soit celui d'un client ou non.
  La recherche du client et l'envoi du code se font en arrière-plan, pour que ni le délai ni une erreur ne trahissent
  un numéro connu. Le code part vers le numéro saisi, par WhatsApp si c'est le canal préféré du client et que ce
  numéro a WhatsApp, sinon par SMS, par la file d'envoi (ADR-0041, modèle `PORTAL_SIGN_IN_CODE`, expurgé après
  l'envoi). Le code vaut 10 minutes et 5 essais ; un nouveau code peut être demandé après 60 s. Un numéro reçoit au
  plus 5 codes par heure, une adresse IP fait au plus 20 demandes par heure (429 avec `Retry-After`). Le code et
  l'adresse ne sont gardés que sous forme de HMAC (clé `SKYROCKET_PORTAL_CODE_KEY`). Un défi inconnu, utilisé,
  verrouillé ou remplacé donne la même erreur qu'un code faux ; un défi expiré donne 409.
- **Jeton du client, isolé de celui des collaborateurs.** `POST /api/v1/portal/{tenant}/sign-in/{challengeId}/verify`
  émet un jeton HS256 signé par `SKYROCKET_PORTAL_TOKEN_KEY` (30 minutes, locataire et téléphone, sans rôle). Une
  chaîne de sécurité propre à `/api/v1/portal/**` (ordre 1) n'accepte que ces jetons et donne le droit unique
  `PORTAL_CUSTOMER`. Le back-office refuse ces jetons avant toute vérification de clé, son décodeur Keycloak n'admettant
  que RS256 ; réciproquement, un jeton Keycloak est refusé par le portail. Les fiches du client sont relues à chaque
  requête depuis le téléphone : un changement de numéro sur la fiche coupe l'accès aux contrats sans attendre
  l'échéance du jeton. Les routes de lecture ne portent pas le locataire : il vient du seul jeton signé.
- **Appareil de confiance.** Si le client le demande, la vérification rend aussi un jeton d'appareil (aléatoire,
  gardé haché dans `portal.trusted_device`, 90 jours fixes) que l'application garde sur le téléphone.
  `POST /api/v1/portal/{tenant}/sessions/device` l'échange contre une nouvelle session, sans code ; un appareil
  révoqué, expiré ou d'un autre locataire donne 401. `POST /api/v1/portal/sign-out` révoque le jeton d'appareil
  présenté s'il appartient au téléphone connecté.
- **Étapes d'authentification hors idempotence.** Les POST de connexion portent `x-authentication-step: true`, une
  exemption de la règle Spectral qui exige `Idempotency-Key` : leurs réponses contiennent des jetons qu'aucun magasin
  d'idempotence ne doit garder, et la chaîne du portail n'installe pas `IdempotencyFilter`. Une requête rejouée reçoit
  donc une nouvelle réponse (ou un refus de limite) plutôt que la même.
- **Lectures du client.** `GET /api/v1/portal/policies` (`listPortalPolicies`, curseur), `GET
  /api/v1/portal/policies/{id}` (`getPortalPolicy`) et `GET /api/v1/portal/policies/{id}/documents/{documentId}`
  (`downloadPortalPolicyDocument`, PDF) ne rendent que les contrats des fiches du téléphone connecté : numéro, produit,
  plaque, période, état, prime TTC, attestation (numéro, état, lien de vérification publique), documents, quittances et
  paiements confirmés. Un contrat d'un autre client ou d'un autre locataire donne 404, comme un contrat inexistant.
  Toutes ces réponses portent `Cache-Control: no-store`. Risque agent `read` pour les lectures.
- **Application autonome.** `mfe-customer-portal` est une application Rsbuild indépendante du shell (pas de Module
  Federation, port 3006, budget de 150 Ko compressés jusqu'à la page de connexion, mesurés à 106 Ko) : marque et
  couleur du locataire, français par défaut et anglais au choix, une colonne lisible sur petit écran. La session vit
  dans `sessionStorage` (un onglet) et le jeton d'appareil dans `localStorage`. « Se déconnecter » révoque et oublie
  l'appareil ; « Oublier cet appareil » le révoque en gardant la session en cours. Un 401 efface la session et ramène
  à la connexion, où l'appareil de confiance rouvre la session s'il est encore valable.

## Conséquences

- Le client retrouve ses contrats, son attestation et ses documents avec son seul téléphone, sans mot de passe ni
  compte Keycloak, et la vérification publique de l'attestation reste l'unique preuve exposée sans connexion.
- Un jeton de client ne peut rien lire du back-office et un jeton de collaborateur rien du portail : les deux mondes
  ne partagent ni clé, ni algorithme, ni droit.
- Le numéro de téléphone devient un identifiant d'accès : une fiche avec un mauvais numéro expose ses contrats au
  titulaire de ce numéro. La saisie et la modification du téléphone principal (ADR-0030) prennent donc un poids de
  sécurité ; un changement de numéro par l'agent coupe aussitôt l'accès de l'ancien numéro aux contrats.
- Deux fiches au même téléphone (doublon toléré) voient leurs contrats réunis dans le même espace.
- Un jeton d'appareil volé vaut jusqu'à 90 jours, sauf révocation depuis l'espace client ; un jeton d'accès vaut
  jusqu'à 30 minutes même après déconnexion (sans état). La rotation du jeton d'appareil est reportée.
- Les clés `SKYROCKET_PORTAL_CODE_KEY` et `SKYROCKET_PORTAL_TOKEN_KEY` sont obligatoires hors développement ; sans
  elles, l'espace client répond 503 `PORTAL_UNAVAILABLE` et le back-office n'est pas touché.
- Reportés :
  - déclaration de sinistre et paiement d'échéance depuis l'espace client (§5.12, phases suivantes) ;
  - rotation du jeton d'appareil et liste des appareils de confiance ;
  - nom de domaine par assureur (l'adresse porte le code du locataire) ;
  - langues nationales ;
  - application mobile hors ligne (incrément suivant).
