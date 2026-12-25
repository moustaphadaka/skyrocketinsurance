# ADR-0039 — Attestation d'assurance à QR code et vérification publique

- **Statut** : acceptée
- **Date** : 2026-12-24
- **Décideurs** : Direction Technique, souscription, conformité, sécurité, architecte
- **Plan directeur** : §5.9 (attestation et vérification), §8.2 (modules `attestation`, `document`), ADR-0038
  (émission du contrat)

## Contexte

L'émission (ADR-0038) remet au client ses conditions particulières et sa quittance, mais pas l'attestation
d'assurance que l'automobiliste présente au contrôle routier. Le plan directeur (§5.9) demande une attestation
portant un QR code qui renvoie à une page de vérification publique, consultable par un agent de police ou un tiers
sans compte, et une révocation immédiate en cas d'erreur. Les attestations papier numérotées (stock, cartes
brunes CEDEAO) et la transmission à une plateforme nationale relèvent de la phase 3.

La page publique est accessible à tous : elle ne doit ni permettre d'énumérer les attestations, ni divulguer
l'identité de l'assuré, ni dépendre d'un jeton.

## Décision

- **Délivrance à l'émission.** Dans la transaction de `bindQuote`, le module `attestation` délivre l'attestation
  `ATT-année-numéro` (compteur par locataire et par année) : assuré, plaque, produit, période de garantie, assureur
  (marque du distributeur), date et auteur. Son PDF, dans la langue du client, rejoint les documents du contrat
  (type `ATTESTATION`) et son empreinte le dossier de preuve. Chaque contrat en reçoit une.
- **Plaque.** La plaque est la réponse texte à la question de code `immatriculation` du questionnaire, par
  convention ; sans réponse, l'attestation porte « Non renseignée » et la vérification n'affiche pas de plaque. Les
  données de développement ajoutent cette question facultative à Auto Particulier Guinée 0.1.
- **QR code.** Le module `document` sait rendre un bloc QR code (ZXing, correction M, dessiné en vecteurs) avec sa
  légende. Le QR code de l'attestation porte l'adresse `{base}/verify/attestations/{id}?s={signature}`.
- **Signature de l'adresse.** `s` est un HMAC-SHA256 de l'identifiant, tronqué à 16 octets et encodé en base64url
  (22 caractères), sous la clé `SKYROCKET_ATTESTATION_VERIFICATION_KEY`. La comparaison est à temps constant. Une
  signature absente ou fausse, un identifiant illisible ou inconnu donnent la même réponse 404 : l'identifiant seul
  ne suffit pas, et la page ne révèle pas l'existence d'une attestation. Sans clé configurée, la délivrance répond
  `503 ATTESTATION_UNAVAILABLE` et bloque l'émission plutôt que de produire un QR code invérifiable.
- **Vérification publique.** `GET /verify/attestations/{id}?s=` (opération `verifyAttestation`, sans jeton) lit
  l'attestation dans le locataire indiqué par une table de correspondance sans RLS, puis sous le contexte de ce
  locataire. Elle montre l'état à l'instant de la vérification (`VALID`, `NOT_YET_VALID` avant la prise d'effet,
  `EXPIRED` à partir de minuit UTC le lendemain du dernier jour couvert, `REVOKED` prioritaire), le numéro, la plaque,
  la période, l'assureur et la date d'annulation — jamais l'assuré, le contrat ni le motif. Page HTML autonome
  (sans script ni ressource externe, valeurs échappées, français ou anglais selon `Accept-Language`) quand le client
  nomme `text/html`, JSON sinon. En-têtes : `Cache-Control: no-store`, `X-Robots-Tag: noindex, nofollow`,
  `Referrer-Policy: no-referrer`, et sur la page `Content-Security-Policy: default-src 'none'; style-src
  'unsafe-inline'; frame-ancestors 'none'`.
- **Annulation.** `POST /api/v1/attestations/{id}/revocation` (risque `high`), sous `If-Match` et
  `Idempotency-Key`, réservée à l'administrateur du locataire, exige un motif (1 à 500 caractères). Une attestation
  déjà annulée donne `409`. La vérification affiche aussitôt « annulée ».
- **Traçabilité.** Journal chaîné : `attestation.issued`, `attestation.revoked` (motif compris).
- **API et écrans.** Contrat `attestation.yaml` : `getPolicyAttestation`, `getAttestation`, `revokeAttestation`,
  `verifyAttestation`. La page du contrat montre la section « Attestation d'assurance » (état, numéro, plaque,
  période, assureur, lien « Vérifier en ligne ») et, pour l'administrateur, l'annulation avec motif.

## Conséquences

- Un contrôleur vérifie une attestation en scannant son QR code, sans compte et sans appel à l'agence.
- La clé de vérification devient un secret d'exploitation : la changer invalide tous les QR codes déjà imprimés.
- Les contrats émis avant cet incrément n'ont pas d'attestation ; la page du contrat le dit.
- La signature ne porte pas d'expiration : l'état renvoyé (expirée, annulée) suffit, et une attestation imprimée doit
  rester vérifiable pendant toute sa période.
- Reportés :
  - attestations papier numérotées et cartes brunes CEDEAO, transmission à une plateforme nationale (phase 3) ;
  - duplicata et nouvelle attestation après avenant ou changement de véhicule (phase 3) ;
  - annulation automatique à la résiliation (phase 3) ;
  - limitation de débit de la vérification publique au niveau de la passerelle ;
  - rotation de la clé de vérification avec plusieurs clés acceptées.

## Options écartées

| Option | Raison |
|---|---|
| Identifiant seul dans l'adresse | Un identifiant devinable ou divulgué suffirait ; la signature rend l'adresse invérifiable sans la clé. |
| Jeton signé portant les données (JWT dans le QR code) | QR code plus dense, données figées dans l'image : une annulation ne se verrait pas sans appel au serveur. |
| Numéro d'attestation saisi à la main sur la page | Numéros séquentiels énumérables ; le QR code signé évite la saisie et l'énumération. |
| Nom de l'assuré sur la page publique | Donnée personnelle inutile au contrôle ; la plaque et la période suffisent. |
| Page de vérification dans le shell (SPA) | Exigerait l'application et ses scripts ; la page autonome s'ouvre partout, même sur un téléphone ancien. |
