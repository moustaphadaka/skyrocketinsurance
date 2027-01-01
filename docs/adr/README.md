# Décisions d'architecture (ADR)

Chaque décision structurante est consignée dans un ADR : contexte, décision, conséquences, options écartées.
Les décisions initiales sont listées à l'annexe F du [plan directeur](../PLAN-DIRECTEUR.md) ; un ADR rédigé fait
foi sur le détail de sa mise en œuvre et renvoie aux sections du plan qu'il précise.

## Écrire un ADR

1. Copier [0000-modele.md](0000-modele.md) en `NNNN-titre-court.md` (numéro suivant, jamais réutilisé).
2. Le proposer en revue de code avec la modification qu'il justifie ; statut « acceptée » à la fusion.
3. Une décision n'est jamais réécrite : un nouvel ADR la remplace, et l'ancien passe au statut « remplacée par ».

## Index

| N° | Décision | Statut |
|---|---|---|
| [ADR-0001](0001-monolithe-modulaire.md) | Monolithe modulaire (Spring Modulith) et deux processus spécialisés | Acceptée |
| [ADR-0002](0002-contract-first-openapi.md) | Contract-first OpenAPI 3.1, règles Spectral et extensions `x-agent-*` | Acceptée |
| ADR-0003 | Produit configuré comme une donnée versionnée et immuable | Décidée au plan, à rédiger |
| [ADR-0004](0004-cel-et-tables-de-decision.md) | CEL pour les expressions et tables de décision inspirées de DMN | Acceptée |
| [ADR-0005](0005-packs-juridictionnels-dates.md) | Packs juridictionnels datés | Acceptée |
| [ADR-0006](0006-contrats-bi-temporels.md) | Contrats bi-temporels et transactions immuables | Acceptée |
| [ADR-0007](0007-multi-locataire-rls.md) | Multi-locataire par colonne et sécurité au niveau des lignes de PostgreSQL | Acceptée |
| [ADR-0008](0008-keycloak.md) | Keycloak pour l'identité, OAuth 2.1, échange de jetons et CIBA | Acceptée |
| [ADR-0009](0009-hal-forms-et-rfc-9457.md) | HAL-FORMS pour les actions possibles et RFC 9457 pour les erreurs | Acceptée |
| [ADR-0010](0010-idempotence-etag-operations-longues.md) | Idempotence, ETag et opérations longues | Acceptée |
| [ADR-0011](0011-serveur-mcp.md) | Serveur MCP dans une passerelle dédiée, sans droits propres | Acceptée |
| [ADR-0012](0012-chaine-ia-documentaire.md) | Chaîne d'IA documentaire : « le modèle lit, les règles décident » | Acceptée |
| [ADR-0013](0013-fournisseur-de-modeles.md) | Abstraction du fournisseur de modèles et politique de données | Acceptée |
| [ADR-0014](0014-microfrontends.md) | Microfrontends avec Module Federation 2 et design system partagé | Acceptée |
| ADR-0015 | Messagerie RabbitMQ, CloudEvents et boîte d'envoi transactionnelle | Décidée au plan, à rédiger |
| [ADR-0016](0016-moteur-de-taches-interne.md) | Moteur de tâches interne plutôt qu'un moteur BPMN au P0 | Acceptée |
| ADR-0017 | Génération des documents en PDF/A et dossier de preuve | Décidée au plan, à rédiger |
| ADR-0018 | Hébergement local et réplication continue dans un cloud international | Décidée au plan, à rédiger |
| ADR-0019 | Distribution déléguée : convention, visa de l'assureur porteur, bordereaux et reversements | Décidée au plan, à rédiger |
| ADR-0020 | Thèmes et double marque par locataire | Décidée au plan, à rédiger |
| [ADR-0021](0021-internationalisation.md) | Internationalisation français-anglais des écrans, des notifications et des documents | Acceptée |
| ADR-0022 | Logiciels de gestion open source hébergés en interne : Odoo Community et modules de l'OCA, Alfresco Community | Décidée au plan, à rédiger |
| [ADR-0023](0023-maven.md) | Maven pour le build du backend (remplace Gradle au §8.4) | Acceptée |
| [ADR-0024](0024-journal-audit-chaine.md) | Journal d'audit chaîné par locataire | Acceptée |
| [ADR-0025](0025-tables-excel-et-non-regression.md) | Tables de décision en Excel et non-régression entre versions | Acceptée |
| [ADR-0026](0026-referentiels-listes-de-codes.md) | Référentiels communs en listes de codes, tenus par classeur Excel | Acceptée |
| [ADR-0027](0027-duree-fractionnement-echeancier.md) | Remises bornées, court terme, fractionnement et échéancier dans le modèle tarifaire | Acceptée |
| [ADR-0028](0028-organisation-identites-delegations.md) | Organisation, identités (Keycloak) et délégations de souscription à double validation | Acceptée |
| [ADR-0029](0029-devis-de-reference-et-proprietes.md) | Devis de référence en Excel et tests de propriétés | Acceptée |
| [ADR-0030](0030-clients-recherche-doublons-kyc.md) | Clients : recherche tolérante, doublons reconnus, consentements en ajout seul et KYC calculé | Acceptée |
| [ADR-0031](0031-devis-revisions-prix-fige.md) | Devis : une ligne par révision, prix figé, re-tarification à l'émission et expiration calculée | Acceptée |
| [ADR-0032](0032-regles-de-souscription-renvois-remise.md) | Règles de souscription dans le modèle tarifaire, renvoi arbitré par tâche et remise bornée par délégation | Acceptée |
| [ADR-0033](0033-questionnaire-dynamique.md) | Questionnaire dynamique dans la définition du produit, réponses du devis et déclaration archivée | Acceptée |
| [ADR-0034](0034-acceptation-code-unique-dossier-de-preuve.md) | Acceptation du devis par code à usage unique et dossier de preuve chaîné et cacheté | Acceptée |
| [ADR-0035](0035-transmission-courtier-agent.md) | Transmission du devis accepté du courtier vers l'agent souscripteur | Acceptée |
| [ADR-0036](0036-paiement-mobile-money.md) | Demande de paiement Orange Money du devis prêt à émettre | Acceptée |
| [ADR-0037](0037-caisse-virement-cheque.md) | Caisse agence, virement et chèque | Acceptée |
| [ADR-0038](0038-emission-contrat.md) | Émission du contrat, conditions particulières et quittance | Acceptée |
| [ADR-0039](0039-attestation-qr-code.md) | Attestation d'assurance à QR code et vérification publique | Acceptée |
| [ADR-0040](0040-console-revue-pieces.md) | Console de revue des pièces et audit par échantillonnage | Acceptée |
| [ADR-0041](0041-sms-whatsapp.md) | SMS et WhatsApp : file d'envoi, fournisseurs et notifications au client | Acceptée |
| [ADR-0042](0042-espace-client.md) | Espace client : connexion par code, jeton du client et appareil de confiance | Acceptée |
| [ADR-0043](0043-hors-ligne.md) | Parcours mobile hors ligne : coffre chiffré, brouillons, synchronisation et service worker | Acceptée |
| [ADR-0044](0044-workflows-arazzo.md) | Workflows Arazzo : documentation exécutable, contrôlée et source des prompts MCP | Acceptée |
| [ADR-0045](0045-quittancement.md) | Quittancement : échéancier émis, encaissement des échéances, remboursements | Acceptée |
| [ADR-0046](0046-avenants-tarifes.md) | Avenants tarifés : re-tarification de la version du contrat, prime au prorata | Acceptée |
| [ADR-0047](0047-renouvellements.md) | Renouvellements : proposition du terme suivant, acceptation par le paiement, tacite reconduction | Acceptée |
| [ADR-0048](0048-relances-non-paiement.md) | Relances et procédure de non-paiement : avis d'échéance, mise en demeure, suspension, résiliation | Acceptée |
| [ADR-0049](0049-validation-au-nom-de.md) | Validation « au nom de » : recours de l'administrateur avec son code personnel | Acceptée |
| [ADR-0050](0050-commissions.md) | Commissions des intermédiaires : barème du produit, plafonds du pack, acquisition et bordereau | Acceptée |

Les ADR « à rédiger » sont écrits par l'équipe qui met en œuvre la décision, au plus tard avec le premier code
qui en dépend.
