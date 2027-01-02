import type { Locale } from '@skyrocket/i18n';
import { newIdempotencyKey } from './hal-forms';
import { ApiProblemError, problemOf } from './problem';
import { XLSX_MEDIA_TYPE } from './types';
import type {
  Brand,
  CheckPreview,
  DocumentCorrections,
  DocumentReviewKind,
  DocumentReviewPage,
  PieceAuditOutcome,
  BrandRequest,
  BrandWithEtag,
  CreatedUser,
  CreateOrganizationRequest,
  CreateUserRequest,
  Delegation,
  DelegationAgreement,
  DelegationAgreementPage,
  DelegationPage,
  DirectoryUser,
  DirectoryUserPage,
  HolderType,
  LegalEntityPage,
  Me,
  OnBehalf,
  AdminCodeInput,
  AdminCodeStatus,
  Organization,
  OrganizationPage,
  OrganizationWithEtag,
  CreatePartyRequest,
  PartyConsentInput,
  PartyInput,
  PartyMessagePage,
  PartySummaryList,
  PartyWithEtag,
  SearchPartiesRequest,
  PermissionDecision,
  PermissionQuery,
  SubmitDelegationRequest,
  CreateTaskRequest,
  Task,
  TaskPage,
  TaskQuery,
  TaskSummary,
  UpdateOrganizationRequest,
  UserAccessRequest,
  CatalogProductPage,
  CatalogProductVersion,
  ChecksReport,
  CreateProductRequest,
  CreateVersionRequest,
  GlossaryTermPage,
  HalFormsTemplate,
  HistoryPage,
  JurisdictionPack,
  PageRequest,
  ProductDefinition,
  Referential,
  ReferentialItemPage,
  ReferentialItemQuery,
  ReferentialPage,
  ReferentialScope,
  RegressionReport,
  SimulationRequest,
  SimulationResult,
  StudioVersion,
  StudioVersionPage,
  TestResults,
  VersionWithEtag,
  ProductOffer,
  EvidenceFile,
  Quote,
  QuoteAcceptanceCode,
  QuoteAcceptanceRequest,
  QuoteHistory,
  QuoteInput,
  QuotePage,
  QuotePlanComparisonList,
  QuoteQuery,
  QuoteSummaryList,
  PaymentRequest,
  PaymentRequestInput,
  PaymentRequestList,
  PaymentRequestWithEtag,
  CashClosureInput,
  CashSession,
  CashSessionPage,
  CashSessionQuery,
  CashSessionWithEtag,
  Attestation,
  AttestationWithEtag,
  DocumentPiece,
  DocumentPieceDecision,
  DocumentPieceWithEtag,
  DocumentType,
  QuoteDocuments,
  Policy,
  PolicyInvoice,
  PolicyPage,
  PolicyQuery,
  PolicyWithEtag,
  PolicyInvoiceWithEtag,
  PolicyRefundInput,
  PolicyAnnulmentInput,
  PolicyAnnulmentSimulation,
  PolicyAnnulmentSimulationInput,
  PolicyCancellationInput,
  PolicyCancellationSimulation,
  PolicyEndorsementInput,
  PolicyEndorsementSimulation,
  PolicyNonRenewalInput,
  PolicyRenewal,
  PolicyRenewalInput,
  PolicyRenewalSimulation,
  PolicyRenewalWithEtag,
  RenewalPage,
  ReceivablePage,
  PolicyCommissions,
  CommissionStatement,
  CommissionStatementQuery,
  ClaimDeclarationInput,
  ClaimOpeningInput,
  ClaimPage,
  ClaimQuery,
  ClaimRejectionInput,
  ClaimWithEtag,
  Claim,
  PolicyCancellationSimulationInput,
  PolicyDuplicateInput,
  PolicyCoverage,
  PolicyCoverageQuery,
  PolicyReinstatementInput,
  PolicySuspensionInput,
  PolicyTransaction,
  PolicyTransactionPage,
  QuoteWithEtag,
} from './types';

export interface ApiClientOptions {
  /** Racine de l'API, par exemple http://localhost:8080. */
  baseUrl: string;
  /** Jeton d'accès courant, ou undefined hors session (appels publics). */
  getAccessToken: () => Promise<string | undefined>;
  /** Langue des libellés demandés (en-tête Accept-Language). */
  locale: Locale;
  /** Implémentation de fetch (tests, instrumentation) ; celle du navigateur par défaut. */
  fetch?: typeof fetch;
}

export interface ApiClient {
  listCatalogProducts(page?: PageRequest): Promise<CatalogProductPage>;
  getCatalogProductVersion(code: string, version: string): Promise<CatalogProductVersion>;
  listGlossaryTerms(page?: PageRequest): Promise<GlossaryTermPage>;
  /** Pack juridictionnel en vigueur à la date (AAAA-MM-JJ ; aujourd'hui par défaut). */
  getJurisdictionPack(jurisdiction: string, date?: string): Promise<JurisdictionPack>;
  /** Référentiels communs (public), avec leurs portées par juridiction. */
  listReferentials(page?: PageRequest): Promise<ReferentialPage>;
  getReferential(code: string): Promise<Referential>;
  listReferentialItems(code: string, query: ReferentialItemQuery): Promise<ReferentialItemPage>;
  /** Classeur Excel des éléments d'un référentiel pour une juridiction (public). */
  exportReferential(code: string, jurisdiction: string): Promise<Blob>;
  /**
   * Remplace les éléments d'un référentiel pour une juridiction par ceux d'un classeur (PLATFORM_ADMIN) ;
   * {@code revision} est la révision lue de la portée (0 pour une juridiction sans éléments), envoyée en If-Match.
   */
  importReferential(code: string, jurisdiction: string, workbook: Blob, revision: number): Promise<ReferentialScope>;
  /** Versions de l'atelier, filtrables par statut (paramètre répété). */
  listProductVersions(page?: PageRequest & { status?: string[]; product?: string }): Promise<StudioVersionPage>;
  getProductVersion(code: string, version: string): Promise<VersionWithEtag>;
  getProductVersionChecks(code: string, version: string): Promise<ChecksReport>;
  /** Jeux de tests du modèle tarifaire joués sur la définition courante. */
  getProductVersionTestResults(code: string, version: string): Promise<TestResults>;
  /** Prime nette d'une formule ; une clé d'idempotence par calcul. */
  simulateProductVersionPremium(
    code: string,
    version: string,
    request: SimulationRequest,
    options: { idempotencyKey: string },
  ): Promise<SimulationResult>;
  listProductVersionHistory(code: string, version: string, page?: PageRequest): Promise<HistoryPage>;
  updateProductDefinition(
    code: string,
    version: string,
    definition: ProductDefinition,
    etag: string,
  ): Promise<VersionWithEtag>;
  createProduct(request: CreateProductRequest, idempotencyKey: string): Promise<VersionWithEtag>;
  /** Classeur Excel d'une table de décision, à tout statut. */
  exportDecisionTable(code: string, version: string, table: string): Promise<Blob>;
  /** Remplace une table de décision d'un brouillon par celle d'un classeur Excel (If-Match obligatoire). */
  importDecisionTable(code: string, version: string, table: string, workbook: Blob, etag: string): Promise<VersionWithEtag>;
  /** Classeur Excel des jeux de tests de la version (devis de référence), à tout statut. */
  exportPricingTests(code: string, version: string): Promise<Blob>;
  /** Remplace les jeux de tests d'un brouillon par les devis de référence d'un classeur (If-Match obligatoire). */
  importPricingTests(code: string, version: string, workbook: Blob, etag: string): Promise<VersionWithEtag>;
  /** Non-régression de la version contre la version de référence {@code against} du même produit. */
  compareProductVersions(code: string, version: string, against: string): Promise<RegressionReport>;
  createProductVersion(code: string, request: CreateVersionRequest, idempotencyKey: string): Promise<VersionWithEtag>;
  /**
   * Exécute un gabarit HAL-FORMS reçu du serveur : sa méthode, sa cible, If-Match, et Idempotency-Key
   * pour un POST. Renvoie la version modifiée et son nouvel ETag.
   */
  submitTemplate(
    template: HalFormsTemplate,
    body: Record<string, unknown>,
    options: { etag: string; idempotencyKey: string },
  ): Promise<VersionWithEtag>;
  listLegalEntities(page?: PageRequest): Promise<LegalEntityPage>;
  /** Arbre des organisations, en profondeur d'abord (champ depth). */
  listOrganizations(page?: PageRequest): Promise<OrganizationPage>;
  createOrganization(request: CreateOrganizationRequest, idempotencyKey?: string): Promise<OrganizationWithEtag>;
  getOrganization(code: string): Promise<OrganizationWithEtag>;
  updateOrganization(code: string, request: UpdateOrganizationRequest, etag: string): Promise<OrganizationWithEtag>;
  getBrand(): Promise<BrandWithEtag>;
  updateBrand(request: BrandRequest, etag: string): Promise<BrandWithEtag>;
  listUsers(page?: PageRequest): Promise<DirectoryUserPage>;
  /** Crée un utilisateur ; le mot de passe temporaire n'est rendu qu'ici. */
  createUser(request: CreateUserRequest, idempotencyKey?: string): Promise<CreatedUser>;
  updateUserAccess(username: string, request: UserAccessRequest): Promise<DirectoryUser>;
  getMe(): Promise<Me>;
  /** État de mon code de validation « au nom de » (TENANT_ADMIN). */
  getMyValidationCode(): Promise<AdminCodeStatus>;
  /** Définit ou change mon code de validation ; le code actuel est exigé pour un changement. */
  setMyValidationCode(input: AdminCodeInput): Promise<AdminCodeStatus>;
  /** Remet à zéro le code de validation d'un autre administrateur. */
  resetValidationCode(username: string): Promise<void>;
  listDelegationAgreements(page?: PageRequest): Promise<DelegationAgreementPage>;
  /** Convention, délégation en vigueur et propositions en attente. */
  getDelegationAgreement(code: string): Promise<DelegationAgreement>;
  /** Délégations, les plus récentes d'abord ; avec un titulaire, son historique. */
  listDelegations(holderType?: HolderType, holder?: string, page?: PageRequest): Promise<DelegationPage>;
  submitDelegation(request: SubmitDelegationRequest, idempotencyKey?: string): Promise<Delegation>;
  /** Approuve une délégation ; `onBehalf` : le proposant, au nom d'un autre administrateur (motif et code). */
  approveDelegation(id: string, reason?: string, onBehalf?: OnBehalf, idempotencyKey?: string): Promise<Delegation>;
  /** Rejette une délégation, motif obligatoire ; `onBehalf` : le proposant, au nom d'un autre administrateur. */
  rejectDelegation(id: string, reason: string, onBehalf?: OnBehalf, idempotencyKey?: string): Promise<Delegation>;
  /** « Puis-je ? » : décision, contrainte déterminante et plafond. */
  checkPermission(query: PermissionQuery): Promise<PermissionDecision>;
  /** Corbeille : par défaut les tâches attribuées et celles à prendre, par échéance. */
  listTasks(query?: TaskQuery, page?: PageRequest): Promise<TaskPage>;
  /** Compteur de la corbeille : ouvertes, en retard, attribuées. */
  getTaskSummary(): Promise<TaskSummary>;
  getTask(id: string): Promise<Task>;
  /** Tâche libre (TENANT_ADMIN) pour une file ou une personne. */
  createTask(request: CreateTaskRequest, idempotencyKey?: string): Promise<Task>;
  claimTask(id: string, idempotencyKey?: string): Promise<Task>;
  releaseTask(id: string, idempotencyKey?: string): Promise<Task>;
  /** Termine une tâche libre, avec un commentaire facultatif. */
  completeTask(id: string, comment?: string, idempotencyKey?: string): Promise<Task>;
  /** Clients du locataire : téléphone ou pièce exacts d'abord, puis noms approchés ou phonétiques. */
  searchParties(request: SearchPartiesRequest): Promise<PartySummaryList>;
  /** Clients qui ressemblent à la fiche qu'on va créer. */
  checkPartyDuplicates(request: PartyInput): Promise<PartySummaryList>;
  createParty(request: CreatePartyRequest, idempotencyKey?: string): Promise<PartyWithEtag>;
  getParty(id: string): Promise<PartyWithEtag>;
  updateParty(id: string, request: PartyInput, etag: string): Promise<PartyWithEtag>;
  /** Consentement accordé ou refusé, ajouté à l'historique. */
  addPartyConsent(id: string, request: PartyConsentInput, etag: string, idempotencyKey?: string): Promise<PartyWithEtag>;
  /** SMS et WhatsApp envoyés au client, du plus récent au plus ancien ; numéro masqué, texte sensible expurgé. */
  listPartyMessages(id: string, page?: PageRequest): Promise<PartyMessagePage>;
  /** Offre de vente d'une version publiée : formules, garanties, variables à saisir. */
  getProductOffer(code: string, version: string): Promise<ProductOffer>;
  /** Devis du locataire, les plus récents d'abord ; filtres client, états et « mes devis ». */
  listQuotes(query?: QuoteQuery, page?: PageRequest): Promise<QuotePage>;
  createQuote(request: QuoteInput, idempotencyKey?: string): Promise<QuoteWithEtag>;
  getQuote(id: string): Promise<QuoteWithEtag>;
  /** Nouvelle saisie d'un devis en brouillon ou tarifé ; il repasse en brouillon. */
  updateQuote(id: string, request: QuoteInput, etag: string): Promise<QuoteWithEtag>;
  /** Tarifie et fige le prix (409 si la version ne se vend plus). */
  priceQuote(id: string, etag: string, idempotencyKey?: string): Promise<QuoteWithEtag>;
  /** Tarif de chaque formule avec la saisie du devis, sans rien enregistrer. */
  compareQuotePlans(id: string, idempotencyKey?: string): Promise<QuotePlanComparisonList>;
  /** Émet le devis ; 409 QUOTE_PRICE_CHANGED si la prime TTC a changé (nouveau prix enregistré). */
  issueQuote(id: string, etag: string, idempotencyKey?: string): Promise<QuoteWithEtag>;
  /** Révision suivante d'un devis émis ou expiré, en brouillon. */
  createQuoteRevision(id: string, etag: string, idempotencyKey?: string): Promise<QuoteWithEtag>;
  getQuoteRevisions(id: string): Promise<QuoteSummaryList>;
  cancelQuote(id: string, etag: string, idempotencyKey?: string): Promise<QuoteWithEtag>;
  /**
   * Accorde le renvoi d'un devis REFERRED (commentaire facultatif) ; 403 DELEGATION_EXCEEDED hors délégation. Avec
   * `onBehalf`, un administrateur accorde au nom de la souscription (motif et code personnel).
   */
  approveQuoteReferral(
    id: string,
    etag: string,
    comment?: string,
    onBehalf?: OnBehalf,
    idempotencyKey?: string,
  ): Promise<QuoteWithEtag>;
  /** Refuse le renvoi d'un devis REFERRED, motif obligatoire ; `onBehalf` : au nom de la souscription. */
  rejectQuoteReferral(
    id: string,
    etag: string,
    comment: string,
    onBehalf?: OnBehalf,
    idempotencyKey?: string,
  ): Promise<QuoteWithEtag>;
  getQuoteHistory(id: string): Promise<QuoteHistory>;
  /**
   * Envoie au client un code d'acceptation du devis émis (SMS ou WhatsApp) ; 429 avec retryAfterSeconds si un code
   * vient de partir ou si trois sont partis dans l'heure.
   */
  requestQuoteAcceptance(
    id: string,
    etag: string,
    request: QuoteAcceptanceRequest,
    idempotencyKey?: string,
  ): Promise<QuoteWithEtag>;
  /** Accepte le devis avec le code dicté par le client ; 400 sous /code si le code est faux (un essai compté). */
  /** Accepte avec le code dicté par le client, ou au nom du client avec le motif et le code de l'administrateur. */
  acceptQuote(
    id: string,
    etag: string,
    request: QuoteAcceptanceCode | { onBehalf: OnBehalf },
    idempotencyKey?: string,
  ): Promise<QuoteWithEtag>;
  /** Dossier de preuve de l'acceptation : étapes chaînées et cachetées, intégrité recalculée. */
  getQuoteEvidence(id: string): Promise<EvidenceFile>;
  /** Transmet un devis accepté à la corbeille des agents (courtier), avec un mot facultatif. */
  transferQuote(id: string, etag: string, comment?: string, idempotencyKey?: string): Promise<QuoteWithEtag>;
  /** Demande un complément au courtier sur un devis transmis (agent) ; message obligatoire. */
  requestQuoteComplement(id: string, etag: string, message: string, idempotencyKey?: string): Promise<QuoteWithEtag>;
  /** Répond à la demande de complément (courtier) ; message obligatoire. */
  sendQuoteComplement(id: string, etag: string, message: string, idempotencyKey?: string): Promise<QuoteWithEtag>;
  /** Prend en charge le dossier transmis (agent) : le devis est prêt à émettre ; 409 pendant un complément. */
  claimQuoteTransfer(id: string, etag: string, onBehalf?: OnBehalf, idempotencyKey?: string): Promise<QuoteWithEtag>;
  /** Contrôle final d'un devis accepté par l'agent qui travaille seul : le devis devient prêt à émettre. */
  completeQuoteFinalCheck(id: string, etag: string, idempotencyKey?: string): Promise<QuoteWithEtag>;
  /** Refuse le dossier transmis (agent), motif obligatoire ; `onBehalf` : au nom de la souscription. */
  rejectQuoteTransfer(
    id: string,
    etag: string,
    reason: string,
    onBehalf?: OnBehalf,
    idempotencyKey?: string,
  ): Promise<QuoteWithEtag>;
  /** Demandes de paiement du devis, les plus récentes d'abord, et paiement que l'appelant peut demander. */
  getQuotePaymentRequests(quoteId: string): Promise<PaymentRequestList>;
  /** Envoie au téléphone du payeur la demande de paiement d'un devis prêt à émettre (agent, administrateur). */
  requestPayment(request: PaymentRequestInput, idempotencyKey?: string): Promise<PaymentRequestWithEtag>;
  getPaymentRequest(id: string): Promise<PaymentRequestWithEtag>;
  /** Annule une demande encore en attente, sous If-Match. */
  cancelPaymentRequest(id: string, etag: string, idempotencyKey?: string): Promise<PaymentRequestWithEtag>;
  /** Interroge l'opérateur sur une demande en attente et applique sa réponse. */
  checkPaymentRequest(id: string, idempotencyKey?: string): Promise<PaymentRequestWithEtag>;
  /**
   * Confirme un virement ou un chèque reçu (administrateur qui ne l'a pas déclaré), référence du relevé facultative ;
   * `onBehalf` : le déclarant, au nom d'un autre administrateur.
   */
  confirmPaymentRequest(
    id: string,
    etag: string,
    statementReference?: string,
    onBehalf?: OnBehalf,
    idempotencyKey?: string,
  ): Promise<PaymentRequestWithEtag>;
  /** Rejette un virement ou un chèque, motif obligatoire ; `onBehalf` : le déclarant, au nom d'un autre administrateur. */
  rejectPaymentRequest(
    id: string,
    etag: string,
    reason: string,
    onBehalf?: OnBehalf,
    idempotencyKey?: string,
  ): Promise<PaymentRequestWithEtag>;
  /** Ouvre la caisse de l'appelant avec son fonds de caisse. */
  createCashSession(openingFloat: number, idempotencyKey?: string): Promise<CashSessionWithEtag>;
  /** Sessions de caisse visibles, les plus récentes d'abord. */
  listCashSessions(query?: CashSessionQuery, page?: PageRequest): Promise<CashSessionPage>;
  /** Session de caisse et ses reçus. */
  getCashSession(id: string): Promise<CashSessionWithEtag>;
  /** Clôture sa caisse avec le montant compté ; l'écart est calculé par le serveur. */
  closeCashSession(id: string, etag: string, input: CashClosureInput, idempotencyKey?: string): Promise<CashSessionWithEtag>;
  /** Approuve une clôture de caisse (administrateur qui n'est pas le caissier) ; `onBehalf` : le caissier administrateur. */
  approveCashSession(
    id: string,
    etag: string,
    comment?: string,
    onBehalf?: OnBehalf,
    idempotencyKey?: string,
  ): Promise<CashSessionWithEtag>;
  /** Émet, sous If-Match du devis, le contrat d'un devis prêt à émettre et payé (agent, administrateur). */
  bindQuote(quoteId: string, etag: string, idempotencyKey?: string): Promise<PolicyWithEtag>;
  /** Contrats, les plus récents d'abord, d'un client ou d'un devis. */
  listPolicies(query?: PolicyQuery, page?: PageRequest): Promise<PolicyPage>;
  /** Contrat, ses quittances et ses documents. */
  getPolicy(id: string): Promise<PolicyWithEtag>;
  /** Octets PDF d'un document du contrat (conditions particulières, quittance, attestation, avenant). */
  policyDocument(policyId: string, documentId: string): Promise<Blob>;
  /** Attestation d'assurance la plus récente du contrat, son état et son adresse de vérification. */
  getPolicyAttestation(policyId: string): Promise<AttestationWithEtag>;
  /** Historique immuable du contrat : affaire nouvelle, suspensions, remises en vigueur, résiliation. */
  listPolicyTransactions(policyId: string, page?: PageRequest): Promise<PolicyTransactionPage>;
  /** Couverture au jour lu, telle que connue à l'instant donné, et frise des périodes. */
  getPolicyCoverage(policyId: string, query?: PolicyCoverageQuery): Promise<PolicyCoverage>;
  /** Simule l'avenant (changements, prime annuelle avant et après, différence au prorata) sans rien enregistrer. */
  simulatePolicyEndorsement(
    policyId: string,
    input: PolicyEndorsementInput,
    idempotencyKey?: string,
  ): Promise<PolicyEndorsementSimulation>;
  /** Modifie le contrat par avenant sous If-Match à la date d'effet (agent, administrateur). */
  endorsePolicy(policyId: string, etag: string, input: PolicyEndorsementInput, idempotencyKey?: string): Promise<PolicyWithEtag>;
  /** Simule le renouvellement (terme, mode, version, prime du terme, conditions revues) sans rien enregistrer. */
  simulatePolicyRenewal(
    policyId: string,
    input: PolicyRenewalInput,
    idempotencyKey?: string,
  ): Promise<PolicyRenewalSimulation>;
  /** Propose le renouvellement sous If-Match : échéances du terme suivant émises ; rend la proposition et l'ETag du contrat. */
  preparePolicyRenewal(
    policyId: string,
    etag: string,
    input: PolicyRenewalInput,
    idempotencyKey?: string,
  ): Promise<PolicyRenewalWithEtag>;
  /** Proposition de renouvellement du terme suivant (ou acceptée du terme courant) ; null s'il n'y en a pas. */
  getPolicyRenewal(policyId: string): Promise<PolicyRenewal | null>;
  /** Ne renouvelle pas le contrat, sous If-Match, avec son motif (agent, administrateur). */
  declinePolicyRenewal(
    policyId: string,
    etag: string,
    input: PolicyNonRenewalInput,
    idempotencyKey?: string,
  ): Promise<PolicyWithEtag>;
  /** Portefeuille « À renouveler » : contrats à décider, par jours restants puis prime décroissante. */
  listRenewals(page?: PageRequest): Promise<RenewalPage>;
  /** Portefeuille « Impayés » : échéances émises en retard, par retard décroissant puis montant décroissant. */
  listReceivables(page?: PageRequest): Promise<ReceivablePage>;
  /** Simule la résiliation (ristourne, annulation de l'attestation, état après) sans rien enregistrer. */
  simulatePolicyCancellation(
    policyId: string,
    input: PolicyCancellationSimulationInput,
    idempotencyKey?: string,
  ): Promise<PolicyCancellationSimulation>;
  /** Résilie le contrat sous If-Match à la date d'effet (agent, administrateur). */
  cancelPolicy(policyId: string, etag: string, input: PolicyCancellationInput, idempotencyKey?: string): Promise<PolicyWithEtag>;
  /** Suspend la garantie sous If-Match à la date d'effet (agent, administrateur). */
  suspendPolicy(policyId: string, etag: string, input: PolicySuspensionInput, idempotencyKey?: string): Promise<PolicyWithEtag>;
  /** Remet en vigueur sous If-Match un contrat suspendu, avec ou sans report du terme. */
  reinstatePolicy(policyId: string, etag: string, input: PolicyReinstatementInput, idempotencyKey?: string): Promise<PolicyWithEtag>;
  /** Simule l'annulation depuis le début (remboursement, annulation de l'attestation, état après) sans rien enregistrer. */
  simulatePolicyAnnulment(
    policyId: string,
    input: PolicyAnnulmentSimulationInput,
    idempotencyKey?: string,
  ): Promise<PolicyAnnulmentSimulation>;
  /** Annule le contrat depuis son début sous If-Match : erreur d'émission ou nullité (agent, administrateur). */
  annulPolicy(policyId: string, etag: string, input: PolicyAnnulmentInput, idempotencyKey?: string): Promise<PolicyWithEtag>;
  /** Lignes de commission du contrat visibles de l'appelant (toutes pour l'administrateur, celles de son organisation sinon). */
  getPolicyCommissions(policyId: string): Promise<PolicyCommissions>;
  /** Bordereau mensuel des commissions acquises d'un intermédiaire (le sien pour un agent, au choix pour l'administrateur). */
  getCommissionStatement(query?: CommissionStatementQuery): Promise<CommissionStatement>;
  /** Déclare un sinistre sur un contrat émis ; la garantie est vérifiée et le dossier s'ouvre seul ou attend un gestionnaire. */
  declareClaim(input: ClaimDeclarationInput, idempotencyKey?: string): Promise<ClaimWithEtag>;
  /** Sinistres, les plus récents d'abord, filtrés par état, contrat ou numéro (un courtier ne voit que les siens). */
  listClaims(query?: ClaimQuery, page?: PageRequest): Promise<ClaimPage>;
  /** Sinistre avec ses vérifications de garantie, sa décision et son historique. */
  getClaim(id: string): Promise<ClaimWithEtag>;
  /** Ouvre sous If-Match le dossier d'un sinistre à vérifier (motif obligatoire si une vérification a échoué). */
  openClaim(id: string, etag: string, input?: ClaimOpeningInput, idempotencyKey?: string): Promise<ClaimWithEtag>;
  /** Refuse sous If-Match la prise en charge d'un sinistre à vérifier, avec un motif codé et sa justification. */
  rejectClaim(id: string, etag: string, input: ClaimRejectionInput, idempotencyKey?: string): Promise<ClaimWithEtag>;
  /** Quittance du contrat : échéance ou remboursement, ses demandes de paiement, le paiement proposé et les actions. */
  getPolicyInvoice(policyId: string, invoiceId: string): Promise<PolicyInvoiceWithEtag>;
  /** Enregistre sous If-Match le remboursement effectué d'une quittance de remboursement (administrateur). */
  recordInvoiceRefund(
    policyId: string,
    invoiceId: string,
    etag: string,
    input: PolicyRefundInput,
    idempotencyKey?: string,
  ): Promise<PolicyInvoiceWithEtag>;
  /** Délivre sans frais le duplicata de l'attestation ou des conditions particulières ; rend la transaction DUPLICATE. */
  issuePolicyDuplicate(policyId: string, input: PolicyDuplicateInput, idempotencyKey?: string): Promise<PolicyTransaction>;
  /** Attestation d'assurance par son identifiant. */
  getAttestation(id: string): Promise<AttestationWithEtag>;
  /** Annule, sous If-Match, une attestation émise par erreur, avec un motif (administrateur). */
  revokeAttestation(id: string, etag: string, reason: string, idempotencyKey?: string): Promise<AttestationWithEtag>;
  /** Pièces exigées pour le dossier du devis, la pièce courante de chaque type et l'indicateur complete. */
  getQuoteDocuments(quoteId: string): Promise<QuoteDocuments>;
  /** Dépose une pièce (photo JPEG ou PNG, ou PDF) : en attente de lecture (202), décision à relire. */
  uploadQuoteDocument(
    quoteId: string,
    type: DocumentType,
    file: Blob,
    fileName: string,
    idempotencyKey?: string,
  ): Promise<DocumentPieceWithEtag>;
  /** Pièce du dossier, sa décision et son ETag. */
  getQuoteDocument(quoteId: string, pieceId: string): Promise<DocumentPieceWithEtag>;
  /** Valide ou refuse, sous If-Match et avec un motif, une pièce à vérifier ou refusée (agent habilité). */
  decideQuoteDocument(
    quoteId: string,
    pieceId: string,
    etag: string,
    decision: DocumentPieceDecision,
    reason: string,
    corrections?: DocumentCorrections,
    idempotencyKey?: string,
  ): Promise<DocumentPieceWithEtag>;
  /** File de la console de revue : pièces à vérifier (REVIEW, défaut) ou validations à auditer (AUDIT). */
  listDocumentReviews(kind?: DocumentReviewKind, page?: PageRequest): Promise<DocumentReviewPage>;
  /** Image normalisée de la pièce, en JPEG, telle que l'IA l'a lue (agent habilité, lecture journalisée). */
  getQuoteDocumentImage(quoteId: string, pieceId: string): Promise<Blob>;
  /** Rejoue les contrôles sur les champs corrigés, sans rien enregistrer. */
  checkQuoteDocument(
    quoteId: string,
    pieceId: string,
    corrections: DocumentCorrections,
    idempotencyKey?: string,
  ): Promise<CheckPreview>;
  /** Confirme ou infirme, sous If-Match et avec un motif, une validation automatique tirée pour l'audit. */
  auditQuoteDocument(
    quoteId: string,
    pieceId: string,
    etag: string,
    outcome: PieceAuditOutcome,
    reason: string,
    idempotencyKey?: string,
  ): Promise<DocumentPieceWithEtag>;
}

type Query = Record<string, string | number | readonly string[] | undefined>;

interface SendOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'DELETE';
  query?: Query;
  /** Corps JSON, ou contenu brut (Blob ou octets) envoyé tel quel avec {@link SendOptions.contentType}. */
  body?: unknown;
  contentType?: string;
  accept?: string;
  headers?: Record<string, string>;
}

/** Valeur d'un paramètre Content-Disposition : guillemets et fins de ligne encodés comme le fait un navigateur. */
const dispositionValue = (value: string) => value.replace(/\r/g, '%0D').replace(/\n/g, '%0A').replace(/"/g, '%22');

/**
 * Corps multipart/form-data construit en octets : un FormData ou un Blob d'un autre domaine (jsdom dans les tests)
 * n'est pas lu par tous les fetch, alors que des octets le sont partout.
 */
async function multipartBody(
  fields: readonly (readonly [string, string])[],
  file: { field: string; name: string; content: Blob },
): Promise<{ body: Uint8Array<ArrayBuffer>; contentType: string }> {
  const boundary = `----skyrocket-${newIdempotencyKey()}`;
  const encoder = new TextEncoder();
  const chunks: Uint8Array[] = fields.map(([name, value]) =>
    encoder.encode(`--${boundary}\r\nContent-Disposition: form-data; name="${dispositionValue(name)}"\r\n\r\n${value}\r\n`),
  );
  chunks.push(
    encoder.encode(
      `--${boundary}\r\nContent-Disposition: form-data; name="${dispositionValue(file.field)}"; ` +
        `filename="${dispositionValue(file.name)}"\r\nContent-Type: ${file.content.type || 'application/octet-stream'}\r\n\r\n`,
    ),
    new Uint8Array(await file.content.arrayBuffer()),
    encoder.encode(`\r\n--${boundary}--\r\n`),
  );
  const body = new Uint8Array(chunks.reduce((size, chunk) => size + chunk.length, 0));
  let offset = 0;
  for (const chunk of chunks) {
    body.set(chunk, offset);
    offset += chunk.length;
  }
  return { body, contentType: `multipart/form-data; boundary=${boundary}` };
}

/** Client des API SkyRocket : jeton, langue, et erreurs converties en {@link ApiProblemError}. */
export function createApiClient(options: ApiClientOptions): ApiClient {
  const doFetch = options.fetch ?? globalThis.fetch.bind(globalThis);

  function urlOf(path: string, query: Query): URL {
    // Concaténation et non new URL(path, base) : un chemin absolu effacerait le préfixe de la racine.
    // Une cible de gabarit déjà absolue (http…) est prise telle quelle.
    const url = /^https?:\/\//.test(path) ? new URL(path) : new URL(options.baseUrl.replace(/\/+$/, '') + path);
    for (const [name, value] of Object.entries(query)) {
      if (Array.isArray(value)) {
        for (const item of value) {
          url.searchParams.append(name, item);
        }
      } else if (value !== undefined) {
        url.searchParams.set(name, String(value));
      }
    }
    return url;
  }

  async function send(
    path: string,
    { method = 'GET', query = {}, body, contentType, accept = 'application/json', headers: extra = {} }: SendOptions,
  ) {
    const headers = new Headers({ Accept: accept, 'Accept-Language': options.locale, ...extra });
    const bytes = body instanceof Uint8Array;
    const raw = bytes || body instanceof Blob;
    if (body !== undefined) {
      headers.set('Content-Type', contentType ?? 'application/json');
    }
    const token = await options.getAccessToken();
    if (token) {
      headers.set('Authorization', `Bearer ${token}`);
    }
    const response = await doFetch(urlOf(path, query), {
      method,
      headers,
      // Contenu brut lu en ArrayBuffer : accepté par tout fetch, quel que soit le domaine d'origine du Blob.
      body:
        body === undefined
          ? null
          : bytes
            ? (body as Uint8Array<ArrayBuffer>)
            : raw
              ? await (body as Blob).arrayBuffer()
              : JSON.stringify(body),
    });
    if (!response.ok) {
      throw new ApiProblemError(response.status, await problemOf(response));
    }
    return response;
  }

  async function get<T>(path: string, query: Query = {}): Promise<T> {
    return (await (await send(path, { query })).json()) as T;
  }

  async function versionOf(response: Response): Promise<VersionWithEtag> {
    return { version: (await response.json()) as StudioVersion, etag: response.headers.get('ETag') ?? '' };
  }

  async function organizationOf(response: Response): Promise<OrganizationWithEtag> {
    return { organization: (await response.json()) as Organization, etag: response.headers.get('ETag') ?? '' };
  }

  async function partyOf(response: Response): Promise<PartyWithEtag> {
    return { party: (await response.json()) as PartyWithEtag['party'], etag: response.headers.get('ETag') ?? '' };
  }

  async function claimOf(response: Response): Promise<ClaimWithEtag> {
    return { claim: (await response.json()) as Claim, etag: response.headers.get('ETag') ?? '' };
  }

  async function cashOf(response: Response): Promise<CashSessionWithEtag> {
    return { session: (await response.json()) as CashSession, etag: response.headers.get('ETag') ?? '' };
  }

  async function policyOf(response: Response): Promise<PolicyWithEtag> {
    return { policy: (await response.json()) as Policy, etag: response.headers.get('ETag') ?? '' };
  }

  async function invoiceOf(response: Response): Promise<PolicyInvoiceWithEtag> {
    return { invoice: (await response.json()) as PolicyInvoice, etag: response.headers.get('ETag') ?? '' };
  }

  async function pieceOf(response: Response): Promise<DocumentPieceWithEtag> {
    return { piece: (await response.json()) as DocumentPiece, etag: response.headers.get('ETag') ?? '' };
  }

  async function attestationOf(response: Response): Promise<AttestationWithEtag> {
    return { attestation: (await response.json()) as Attestation, etag: response.headers.get('ETag') ?? '' };
  }

  async function paymentOf(response: Response): Promise<PaymentRequestWithEtag> {
    return { payment: (await response.json()) as PaymentRequest, etag: response.headers.get('ETag') ?? '' };
  }

  async function quoteOf(response: Response): Promise<QuoteWithEtag> {
    return { quote: (await response.json()) as Quote, etag: response.headers.get('ETag') ?? '' };
  }

  /** Action sur un devis : POST sans corps, sous If-Match, avec une clé d'idempotence. */
  async function quoteAction(path: string, etag: string, idempotencyKey: string): Promise<QuoteWithEtag> {
    return quoteOf(await send(path, { method: 'POST', headers: { 'If-Match': etag, 'Idempotency-Key': idempotencyKey } }));
  }

  /**
   * Décision sur un devis : corps { comment, onBehalf } (vide sans commentaire ni recours), If-Match et clé
   * d'idempotence.
   */
  async function quoteDecision(
    path: string,
    etag: string,
    comment: string | undefined,
    idempotencyKey: string,
    onBehalf?: OnBehalf,
  ): Promise<QuoteWithEtag> {
    const body = { ...(comment === undefined ? {} : { comment }), ...(onBehalf ? { onBehalf } : {}) };
    return quoteOf(
      await send(path, { method: 'POST', body, headers: { 'If-Match': etag, 'Idempotency-Key': idempotencyKey } }),
    );
  }

  async function quoteMessage(
    path: string,
    etag: string,
    body: Record<string, string | OnBehalf>,
    idempotencyKey: string,
  ): Promise<QuoteWithEtag> {
    return quoteOf(
      await send(path, { method: 'POST', body, headers: { 'If-Match': etag, 'Idempotency-Key': idempotencyKey } }),
    );
  }

  async function brandOf(response: Response): Promise<BrandWithEtag> {
    return { brand: (await response.json()) as Brand, etag: response.headers.get('ETag') ?? '' };
  }

  async function post<T>(path: string, body: unknown, idempotencyKey = newIdempotencyKey()): Promise<T> {
    return (await (await send(path, { method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey } })).json()) as T;
  }

  /** Paramètres vides ('' ou undefined) omis de la requête. */
  const filled = (query: Record<string, string | undefined>): Query =>
    Object.fromEntries(Object.entries(query).filter(([, value]) => value !== undefined && value !== ''));

  const partyPath = (id: string) => `/api/v1/parties/${encodeURIComponent(id)}`;
  const quotePath = (id: string) => `/api/v1/quotes/${encodeURIComponent(id)}`;
  const PAYMENTS = '/api/v1/payment-requests';
  const POLICIES = '/api/v1/policies';
  const policyPath = (id: string) => `${POLICIES}/${encodeURIComponent(id)}`;
  const policyInvoicePath = (id: string, invoiceId: string) =>
    `${policyPath(id)}/invoices/${encodeURIComponent(invoiceId)}`;
  const attestationPath = (id: string) => `/api/v1/attestations/${encodeURIComponent(id)}`;
  const documentsPath = (quoteId: string) => `/api/v1/quotes/${encodeURIComponent(quoteId)}/documents`;
  const piecePath = (quoteId: string, pieceId: string) => `${documentsPath(quoteId)}/${encodeURIComponent(pieceId)}`;
  const paymentPath = (id: string) => `${PAYMENTS}/${encodeURIComponent(id)}`;
  const CASH_SESSIONS = '/api/v1/cash-sessions';
  const CLAIMS = '/api/v1/claims';
  const claimPath = (id: string) => `${CLAIMS}/${encodeURIComponent(id)}`;
  const cashPath = (id: string) => `${CASH_SESSIONS}/${encodeURIComponent(id)}`;
  const guarded = (etag: string, idempotencyKey: string) => ({ 'If-Match': etag, 'Idempotency-Key': idempotencyKey });
  const organizationPath = (code: string) => `/api/v1/organizations/${encodeURIComponent(code)}`;
  const delegationPath = (id: string) => `/api/v1/delegations/${encodeURIComponent(id)}`;
  const taskPath = (id: string) => `/api/v1/tasks/${encodeURIComponent(id)}`;

  const referentialPath = (code: string) => `/api/v1/referentials/${encodeURIComponent(code)}`;

  const versionPath = (code: string, version: string) =>
    `/api/v1/product-studio/products/${encodeURIComponent(code)}/versions/${encodeURIComponent(version)}`;

  return {
    listCatalogProducts: (page = {}) =>
      get<CatalogProductPage>('/api/v1/catalog/products', { cursor: page.cursor, limit: page.limit }),
    getCatalogProductVersion: (code, version) =>
      get<CatalogProductVersion>(
        `/api/v1/catalog/products/${encodeURIComponent(code)}/versions/${encodeURIComponent(version)}`,
      ),
    listGlossaryTerms: (page = {}) =>
      get<GlossaryTermPage>('/api/v1/glossary', { cursor: page.cursor, limit: page.limit }),
    getJurisdictionPack: (jurisdiction, date) =>
      get<JurisdictionPack>(`/api/v1/jurisdiction-packs/${encodeURIComponent(jurisdiction)}`, { date }),
    listReferentials: (page = {}) =>
      get<ReferentialPage>('/api/v1/referentials', { cursor: page.cursor, limit: page.limit }),
    getReferential: (code) => get<Referential>(referentialPath(code)),
    listReferentialItems: (code, query) =>
      get<ReferentialItemPage>(`${referentialPath(code)}/items`, {
        jurisdiction: query.jurisdiction,
        parent: query.parent,
        roots: query.roots ? 'true' : undefined,
        q: query.q,
        cursor: query.cursor,
        limit: query.limit,
      }),
    exportReferential: async (code, jurisdiction) =>
      (await send(`${referentialPath(code)}/workbook`, { query: { jurisdiction }, accept: XLSX_MEDIA_TYPE })).blob(),
    importReferential: async (code, jurisdiction, workbook, revision) =>
      (await (
        await send(`${referentialPath(code)}/workbook`, {
          method: 'PUT',
          query: { jurisdiction },
          body: workbook,
          contentType: XLSX_MEDIA_TYPE,
          headers: { 'If-Match': `"${revision}"` },
        })
      ).json()) as ReferentialScope,
    listProductVersions: (page = {}) =>
      get<StudioVersionPage>('/api/v1/product-studio/versions', {
        cursor: page.cursor,
        limit: page.limit,
        status: page.status,
        product: page.product,
      }),
    getProductVersion: async (code, version) => versionOf(await send(versionPath(code, version), {})),
    getProductVersionChecks: (code, version) => get<ChecksReport>(`${versionPath(code, version)}/checks`),
    getProductVersionTestResults: (code, version) => get<TestResults>(`${versionPath(code, version)}/test-results`),
    simulateProductVersionPremium: async (code, version, request, { idempotencyKey }) =>
      (await (
        await send(`${versionPath(code, version)}/simulations`, {
          method: 'POST',
          body: request,
          headers: { 'Idempotency-Key': idempotencyKey },
        })
      ).json()) as SimulationResult,
    listProductVersionHistory: (code, version, page = {}) =>
      get<HistoryPage>(`${versionPath(code, version)}/history`, { cursor: page.cursor, limit: page.limit }),
    updateProductDefinition: async (code, version, definition, etag) =>
      versionOf(
        await send(`${versionPath(code, version)}/definition`, {
          method: 'PUT',
          body: definition,
          headers: { 'If-Match': etag },
        }),
      ),
    exportDecisionTable: async (code, version, table) =>
      (await send(`${versionPath(code, version)}/pricing/tables/${encodeURIComponent(table)}`, { accept: XLSX_MEDIA_TYPE })).blob(),
    importDecisionTable: async (code, version, table, workbook, etag) =>
      versionOf(
        await send(`${versionPath(code, version)}/pricing/tables/${encodeURIComponent(table)}`, {
          method: 'PUT',
          body: workbook,
          contentType: XLSX_MEDIA_TYPE,
          headers: { 'If-Match': etag },
        }),
      ),
    exportPricingTests: async (code, version) =>
      (await send(`${versionPath(code, version)}/pricing/tests/workbook`, { accept: XLSX_MEDIA_TYPE })).blob(),
    importPricingTests: async (code, version, workbook, etag) =>
      versionOf(
        await send(`${versionPath(code, version)}/pricing/tests/workbook`, {
          method: 'PUT',
          body: workbook,
          contentType: XLSX_MEDIA_TYPE,
          headers: { 'If-Match': etag },
        }),
      ),
    compareProductVersions: (code, version, against) =>
      get<RegressionReport>(`${versionPath(code, version)}/regression`, { against }),
    createProduct: async (request, idempotencyKey) =>
      versionOf(
        await send('/api/v1/product-studio/products', {
          method: 'POST',
          body: request,
          headers: { 'Idempotency-Key': idempotencyKey },
        }),
      ),
    createProductVersion: async (code, request, idempotencyKey) =>
      versionOf(
        await send(`/api/v1/product-studio/products/${encodeURIComponent(code)}/versions`, {
          method: 'POST',
          body: request,
          headers: { 'Idempotency-Key': idempotencyKey },
        }),
      ),
    submitTemplate: async (template, body, { etag, idempotencyKey }) =>
      versionOf(
        await send(template.target, {
          method: template.method,
          body,
          headers: template.method === 'POST' ? { 'If-Match': etag, 'Idempotency-Key': idempotencyKey } : { 'If-Match': etag },
        }),
      ),
    listLegalEntities: (page = {}) =>
      get<LegalEntityPage>('/api/v1/legal-entities', { cursor: page.cursor, limit: page.limit }),
    listOrganizations: (page = {}) =>
      get<OrganizationPage>('/api/v1/organizations', { cursor: page.cursor, limit: page.limit }),
    createOrganization: async (request, idempotencyKey = newIdempotencyKey()) =>
      organizationOf(
        await send('/api/v1/organizations', { method: 'POST', body: request, headers: { 'Idempotency-Key': idempotencyKey } }),
      ),
    getOrganization: async (code) => organizationOf(await send(organizationPath(code), {})),
    updateOrganization: async (code, request, etag) =>
      organizationOf(await send(organizationPath(code), { method: 'PUT', body: request, headers: { 'If-Match': etag } })),
    getBrand: async () => brandOf(await send('/api/v1/brand', {})),
    updateBrand: async (request, etag) =>
      brandOf(await send('/api/v1/brand', { method: 'PUT', body: request, headers: { 'If-Match': etag } })),
    listUsers: (page = {}) => get<DirectoryUserPage>('/api/v1/users', { cursor: page.cursor, limit: page.limit }),
    createUser: (request, idempotencyKey) => post<CreatedUser>('/api/v1/users', request, idempotencyKey),
    updateUserAccess: async (username, request) =>
      (await (
        await send(`/api/v1/users/${encodeURIComponent(username)}/access`, { method: 'PUT', body: request })
      ).json()) as DirectoryUser,
    getMe: () => get<Me>('/api/v1/me'),
    getMyValidationCode: () => get<AdminCodeStatus>('/api/v1/me/validation-code'),
    setMyValidationCode: async (input) =>
      (await (await send('/api/v1/me/validation-code', { method: 'PUT', body: input })).json()) as AdminCodeStatus,
    resetValidationCode: async (username) => {
      await send(`/api/v1/users/${encodeURIComponent(username)}/validation-code`, { method: 'DELETE' });
    },
    listDelegationAgreements: (page = {}) =>
      get<DelegationAgreementPage>('/api/v1/delegation-agreements', { cursor: page.cursor, limit: page.limit }),
    getDelegationAgreement: (code) =>
      get<DelegationAgreement>(`/api/v1/delegation-agreements/${encodeURIComponent(code)}`),
    listDelegations: (holderType, holder, page = {}) =>
      get<DelegationPage>('/api/v1/delegations', { holderType, holder, cursor: page.cursor, limit: page.limit }),
    submitDelegation: (request, idempotencyKey) => post<Delegation>('/api/v1/delegations', request, idempotencyKey),
    approveDelegation: (id, reason, onBehalf, idempotencyKey) =>
      post<Delegation>(
        `${delegationPath(id)}/approve`,
        { ...(reason ? { reason } : {}), ...(onBehalf ? { onBehalf } : {}) },
        idempotencyKey,
      ),
    rejectDelegation: (id, reason, onBehalf, idempotencyKey) =>
      post<Delegation>(`${delegationPath(id)}/reject`, onBehalf ? { reason, onBehalf } : { reason }, idempotencyKey),
    checkPermission: (query) =>
      get<PermissionDecision>(
        '/api/v1/permissions/check',
        filled({ action: query.action, product: query.product, value: query.value, date: query.date, user: query.user }),
      ),
    listTasks: (query = {}, page = {}) =>
      get<TaskPage>('/api/v1/tasks', { assignee: query.assignee, status: query.status, cursor: page.cursor, limit: page.limit }),
    getTaskSummary: () => get<TaskSummary>('/api/v1/tasks/summary'),
    getTask: (id) => get<Task>(taskPath(id)),
    createTask: (request, idempotencyKey) => post<Task>('/api/v1/tasks', request, idempotencyKey),
    claimTask: (id, idempotencyKey) => post<Task>(`${taskPath(id)}/claim`, {}, idempotencyKey),
    releaseTask: (id, idempotencyKey) => post<Task>(`${taskPath(id)}/release`, {}, idempotencyKey),
    completeTask: (id, comment, idempotencyKey) =>
      post<Task>(`${taskPath(id)}/complete`, comment ? { comment } : {}, idempotencyKey),
    searchParties: (request) => post<PartySummaryList>('/api/v1/parties/search', request),
    checkPartyDuplicates: (request) => post<PartySummaryList>('/api/v1/parties/duplicate-checks', request),
    createParty: async (request, idempotencyKey = newIdempotencyKey()) =>
      partyOf(await send('/api/v1/parties', { method: 'POST', body: request, headers: { 'Idempotency-Key': idempotencyKey } })),
    getParty: async (id) => partyOf(await send(partyPath(id), {})),
    updateParty: async (id, request, etag) =>
      partyOf(await send(partyPath(id), { method: 'PUT', body: request, headers: { 'If-Match': etag } })),
    addPartyConsent: async (id, request, etag, idempotencyKey = newIdempotencyKey()) =>
      partyOf(
        await send(`${partyPath(id)}/consents`, {
          method: 'POST',
          body: request,
          headers: { 'If-Match': etag, 'Idempotency-Key': idempotencyKey },
        }),
      ),
    listPartyMessages: (id, page = {}) =>
      get<PartyMessagePage>(`${partyPath(id)}/messages`, filled({
        cursor: page.cursor,
        limit: page.limit === undefined ? undefined : String(page.limit),
      })),
    getProductOffer: (code, version) =>
      get<ProductOffer>(
        `/api/v1/catalog/products/${encodeURIComponent(code)}/versions/${encodeURIComponent(version)}/offer`,
      ),
    listQuotes: (query = {}, page = {}) =>
      get<QuotePage>('/api/v1/quotes', {
        party: query.party,
        mine: query.mine === undefined ? undefined : String(query.mine),
        status: query.status,
        cursor: page.cursor,
        limit: page.limit,
      }),
    createQuote: async (request, idempotencyKey = newIdempotencyKey()) =>
      quoteOf(await send('/api/v1/quotes', { method: 'POST', body: request, headers: { 'Idempotency-Key': idempotencyKey } })),
    getQuote: async (id) => quoteOf(await send(quotePath(id), {})),
    updateQuote: async (id, request, etag) =>
      quoteOf(await send(quotePath(id), { method: 'PUT', body: request, headers: { 'If-Match': etag } })),
    priceQuote: (id, etag, idempotencyKey = newIdempotencyKey()) => quoteAction(`${quotePath(id)}/pricing`, etag, idempotencyKey),
    compareQuotePlans: async (id, idempotencyKey = newIdempotencyKey()) =>
      (await (
        await send(`${quotePath(id)}/plan-comparisons`, { method: 'POST', headers: { 'Idempotency-Key': idempotencyKey } })
      ).json()) as QuotePlanComparisonList,
    issueQuote: (id, etag, idempotencyKey = newIdempotencyKey()) => quoteAction(`${quotePath(id)}/issue`, etag, idempotencyKey),
    createQuoteRevision: (id, etag, idempotencyKey = newIdempotencyKey()) =>
      quoteAction(`${quotePath(id)}/revisions`, etag, idempotencyKey),
    getQuoteRevisions: (id) => get<QuoteSummaryList>(`${quotePath(id)}/revisions`),
    cancelQuote: (id, etag, idempotencyKey = newIdempotencyKey()) =>
      quoteAction(`${quotePath(id)}/cancellation`, etag, idempotencyKey),
    getQuoteHistory: (id) => get<QuoteHistory>(`${quotePath(id)}/history`),
    approveQuoteReferral: (id, etag, comment, onBehalf, idempotencyKey = newIdempotencyKey()) =>
      quoteDecision(`${quotePath(id)}/referral-approval`, etag, comment, idempotencyKey, onBehalf),
    rejectQuoteReferral: (id, etag, comment, onBehalf, idempotencyKey = newIdempotencyKey()) =>
      quoteDecision(`${quotePath(id)}/referral-rejection`, etag, comment, idempotencyKey, onBehalf),
    requestQuoteAcceptance: async (id, etag, request, idempotencyKey = newIdempotencyKey()) =>
      quoteOf(
        await send(`${quotePath(id)}/acceptance-request`, {
          method: 'POST',
          body: request,
          headers: { 'If-Match': etag, 'Idempotency-Key': idempotencyKey },
        }),
      ),
    acceptQuote: async (id, etag, request, idempotencyKey = newIdempotencyKey()) =>
      quoteOf(
        await send(`${quotePath(id)}/acceptance`, {
          method: 'POST',
          body: request,
          headers: { 'If-Match': etag, 'Idempotency-Key': idempotencyKey },
        }),
      ),
    getQuoteEvidence: (id) => get<EvidenceFile>(`${quotePath(id)}/evidence`),
    transferQuote: (id, etag, comment, idempotencyKey = newIdempotencyKey()) =>
      quoteDecision(`${quotePath(id)}/transfer`, etag, comment, idempotencyKey),
    requestQuoteComplement: (id, etag, message, idempotencyKey = newIdempotencyKey()) =>
      quoteMessage(`${quotePath(id)}/complement-request`, etag, { message }, idempotencyKey),
    sendQuoteComplement: (id, etag, message, idempotencyKey = newIdempotencyKey()) =>
      quoteMessage(`${quotePath(id)}/complement`, etag, { message }, idempotencyKey),
    claimQuoteTransfer: (id, etag, onBehalf, idempotencyKey = newIdempotencyKey()) =>
      onBehalf
        ? quoteMessage(`${quotePath(id)}/transfer-claim`, etag, { onBehalf }, idempotencyKey)
        : quoteAction(`${quotePath(id)}/transfer-claim`, etag, idempotencyKey),
    completeQuoteFinalCheck: (id, etag, idempotencyKey = newIdempotencyKey()) =>
      quoteAction(`${quotePath(id)}/final-check`, etag, idempotencyKey),
    rejectQuoteTransfer: (id, etag, reason, onBehalf, idempotencyKey = newIdempotencyKey()) =>
      quoteMessage(
        `${quotePath(id)}/transfer-rejection`,
        etag,
        onBehalf ? { reason, onBehalf } : { reason },
        idempotencyKey,
      ),
    getQuotePaymentRequests: (quoteId) => get<PaymentRequestList>(PAYMENTS, { quoteId }),
    requestPayment: async (request, idempotencyKey = newIdempotencyKey()) =>
      paymentOf(await send(PAYMENTS, { method: 'POST', body: request, headers: { 'Idempotency-Key': idempotencyKey } })),
    getPaymentRequest: async (id) => paymentOf(await send(paymentPath(id), {})),
    cancelPaymentRequest: async (id, etag, idempotencyKey = newIdempotencyKey()) =>
      paymentOf(
        await send(`${paymentPath(id)}/cancellation`, {
          method: 'POST',
          headers: { 'If-Match': etag, 'Idempotency-Key': idempotencyKey },
        }),
      ),
    checkPaymentRequest: async (id, idempotencyKey = newIdempotencyKey()) =>
      paymentOf(
        await send(`${paymentPath(id)}/status-check`, { method: 'POST', headers: { 'Idempotency-Key': idempotencyKey } }),
      ),
    confirmPaymentRequest: async (id, etag, statementReference, onBehalf, idempotencyKey = newIdempotencyKey()) =>
      paymentOf(
        await send(`${paymentPath(id)}/confirmation`, {
          method: 'POST',
          body: {
            ...(statementReference === undefined ? {} : { statementReference }),
            ...(onBehalf ? { onBehalf } : {}),
          },
          headers: guarded(etag, idempotencyKey),
        }),
      ),
    rejectPaymentRequest: async (id, etag, reason, onBehalf, idempotencyKey = newIdempotencyKey()) =>
      paymentOf(
        await send(`${paymentPath(id)}/rejection`, {
          method: 'POST',
          body: onBehalf ? { reason, onBehalf } : { reason },
          headers: guarded(etag, idempotencyKey),
        }),
      ),
    createCashSession: async (openingFloat, idempotencyKey = newIdempotencyKey()) =>
      cashOf(
        await send(CASH_SESSIONS, { method: 'POST', body: { openingFloat }, headers: { 'Idempotency-Key': idempotencyKey } }),
      ),
    listCashSessions: (query = {}, page = {}) =>
      get<CashSessionPage>(CASH_SESSIONS, {
        status: query.status,
        mine: query.mine === undefined ? undefined : String(query.mine),
        cursor: page.cursor,
        limit: page.limit,
      }),
    getCashSession: async (id) => cashOf(await send(cashPath(id), {})),
    closeCashSession: async (id, etag, input, idempotencyKey = newIdempotencyKey()) =>
      cashOf(await send(`${cashPath(id)}/closure`, { method: 'POST', body: input, headers: guarded(etag, idempotencyKey) })),
    approveCashSession: async (id, etag, comment, onBehalf, idempotencyKey = newIdempotencyKey()) =>
      cashOf(
        await send(`${cashPath(id)}/approval`, {
          method: 'POST',
          body: { ...(comment === undefined ? {} : { comment }), ...(onBehalf ? { onBehalf } : {}) },
          headers: guarded(etag, idempotencyKey),
        }),
      ),
    bindQuote: async (quoteId, etag, idempotencyKey = newIdempotencyKey()) =>
      policyOf(
        await send(`/api/v1/quotes/${encodeURIComponent(quoteId)}/bind`, {
          method: 'POST',
          headers: guarded(etag, idempotencyKey),
        }),
      ),
    listPolicies: (query = {}, page = {}) =>
      get<PolicyPage>(POLICIES, { partyId: query.partyId, quoteId: query.quoteId, cursor: page.cursor, limit: page.limit }),
    getPolicy: async (id) => policyOf(await send(policyPath(id), {})),
    policyDocument: async (policyId, documentId) =>
      (await send(`${policyPath(policyId)}/documents/${encodeURIComponent(documentId)}`, { accept: 'application/pdf' })).blob(),
    getPolicyAttestation: async (policyId) => attestationOf(await send(`${policyPath(policyId)}/attestation`, {})),
    listPolicyTransactions: (policyId, page = {}) =>
      get<PolicyTransactionPage>(`${policyPath(policyId)}/transactions`, { cursor: page.cursor, limit: page.limit }),
    getPolicyCoverage: (policyId, query = {}) =>
      get<PolicyCoverage>(`${policyPath(policyId)}/coverage`, { on: query.on, asOf: query.asOf }),
    simulatePolicyEndorsement: (policyId, input, idempotencyKey) =>
      post<PolicyEndorsementSimulation>(`${policyPath(policyId)}/endorsement-simulations`, input, idempotencyKey),
    endorsePolicy: async (policyId, etag, input, idempotencyKey = newIdempotencyKey()) =>
      policyOf(
        await send(`${policyPath(policyId)}/endorsements`, { method: 'POST', body: input, headers: guarded(etag, idempotencyKey) }),
      ),
    simulatePolicyRenewal: (policyId, input, idempotencyKey) =>
      post<PolicyRenewalSimulation>(`${policyPath(policyId)}/renewal-simulations`, input, idempotencyKey),
    preparePolicyRenewal: async (policyId, etag, input, idempotencyKey = newIdempotencyKey()) => {
      const response = await send(`${policyPath(policyId)}/renewals`, {
        method: 'POST',
        body: input,
        headers: guarded(etag, idempotencyKey),
      });
      return { renewal: (await response.json()) as PolicyRenewal, etag: response.headers.get('ETag') ?? '' };
    },
    getPolicyRenewal: async (policyId) => {
      try {
        return await get<PolicyRenewal>(`${policyPath(policyId)}/renewal`);
      } catch (error) {
        if (error instanceof ApiProblemError && error.status === 404) {
          return null;
        }
        throw error;
      }
    },
    declinePolicyRenewal: async (policyId, etag, input, idempotencyKey = newIdempotencyKey()) =>
      policyOf(
        await send(`${policyPath(policyId)}/non-renewal`, { method: 'POST', body: input, headers: guarded(etag, idempotencyKey) }),
      ),
    listRenewals: (page = {}) => get<RenewalPage>('/api/v1/renewals', { cursor: page.cursor, limit: page.limit }),
    listReceivables: (page = {}) =>
      get<ReceivablePage>('/api/v1/receivables', { cursor: page.cursor, limit: page.limit }),
    simulatePolicyCancellation: (policyId, input, idempotencyKey) =>
      post<PolicyCancellationSimulation>(`${policyPath(policyId)}/cancellation-simulations`, input, idempotencyKey),
    cancelPolicy: async (policyId, etag, input, idempotencyKey = newIdempotencyKey()) =>
      policyOf(
        await send(`${policyPath(policyId)}/cancellations`, { method: 'POST', body: input, headers: guarded(etag, idempotencyKey) }),
      ),
    suspendPolicy: async (policyId, etag, input, idempotencyKey = newIdempotencyKey()) =>
      policyOf(
        await send(`${policyPath(policyId)}/suspensions`, { method: 'POST', body: input, headers: guarded(etag, idempotencyKey) }),
      ),
    reinstatePolicy: async (policyId, etag, input, idempotencyKey = newIdempotencyKey()) =>
      policyOf(
        await send(`${policyPath(policyId)}/reinstatements`, { method: 'POST', body: input, headers: guarded(etag, idempotencyKey) }),
      ),
    simulatePolicyAnnulment: (policyId, input, idempotencyKey) =>
      post<PolicyAnnulmentSimulation>(`${policyPath(policyId)}/annulment-simulations`, input, idempotencyKey),
    annulPolicy: async (policyId, etag, input, idempotencyKey = newIdempotencyKey()) =>
      policyOf(
        await send(`${policyPath(policyId)}/annulments`, { method: 'POST', body: input, headers: guarded(etag, idempotencyKey) }),
      ),
    getPolicyCommissions: (policyId) => get<PolicyCommissions>(`${policyPath(policyId)}/commissions`),
    getCommissionStatement: (query = {}) =>
      get<CommissionStatement>('/api/v1/commission-statements', {
        period: query.period,
        organization: query.organization,
      }),
    declareClaim: async (input, idempotencyKey = newIdempotencyKey()) =>
      claimOf(await send(CLAIMS, { method: 'POST', body: input, headers: { 'Idempotency-Key': idempotencyKey } })),
    listClaims: (query = {}, page = {}) =>
      get<ClaimPage>(CLAIMS, {
        status: query.status,
        policyId: query.policyId,
        number: query.number,
        cursor: page.cursor,
        limit: page.limit,
      }),
    getClaim: async (id) => claimOf(await send(claimPath(id), {})),
    openClaim: async (id, etag, input = {}, idempotencyKey = newIdempotencyKey()) =>
      claimOf(await send(`${claimPath(id)}/opening`, { method: 'POST', body: input, headers: guarded(etag, idempotencyKey) })),
    rejectClaim: async (id, etag, input, idempotencyKey = newIdempotencyKey()) =>
      claimOf(await send(`${claimPath(id)}/rejection`, { method: 'POST', body: input, headers: guarded(etag, idempotencyKey) })),
    getPolicyInvoice: async (policyId, invoiceId) => invoiceOf(await send(policyInvoicePath(policyId, invoiceId), {})),
    recordInvoiceRefund: async (policyId, invoiceId, etag, input, idempotencyKey = newIdempotencyKey()) =>
      invoiceOf(
        await send(`${policyInvoicePath(policyId, invoiceId)}/refund`, {
          method: 'POST',
          body: input,
          headers: guarded(etag, idempotencyKey),
        }),
      ),
    issuePolicyDuplicate: (policyId, input, idempotencyKey) =>
      post<PolicyTransaction>(`${policyPath(policyId)}/duplicates`, input, idempotencyKey),
    getAttestation: async (id) => attestationOf(await send(attestationPath(id), {})),
    revokeAttestation: async (id, etag, reason, idempotencyKey = newIdempotencyKey()) =>
      attestationOf(
        await send(`${attestationPath(id)}/revocation`, { method: 'POST', body: { reason }, headers: guarded(etag, idempotencyKey) }),
      ),
    getQuoteDocuments: (quoteId) => get<QuoteDocuments>(documentsPath(quoteId)),
    uploadQuoteDocument: async (quoteId, type, file, fileName, idempotencyKey = newIdempotencyKey()) => {
      const form = await multipartBody([['type', type]], { field: 'file', name: fileName, content: file });
      return pieceOf(
        await send(documentsPath(quoteId), {
          method: 'POST',
          body: form.body,
          contentType: form.contentType,
          headers: { 'Idempotency-Key': idempotencyKey },
        }),
      );
    },
    getQuoteDocument: async (quoteId, pieceId) => pieceOf(await send(piecePath(quoteId, pieceId), {})),
    decideQuoteDocument: async (quoteId, pieceId, etag, decision, reason, corrections, idempotencyKey = newIdempotencyKey()) =>
      pieceOf(
        await send(`${piecePath(quoteId, pieceId)}/decision`, {
          method: 'POST',
          body: corrections === undefined ? { decision, reason } : { decision, reason, corrections },
          headers: guarded(etag, idempotencyKey),
        }),
      ),
    listDocumentReviews: (kind, page = {}) =>
      get<DocumentReviewPage>('/api/v1/document-reviews', filled({
        kind,
        cursor: page.cursor,
        limit: page.limit === undefined ? undefined : String(page.limit),
      })),
    getQuoteDocumentImage: async (quoteId, pieceId) =>
      (await send(`${piecePath(quoteId, pieceId)}/image`, { accept: 'image/jpeg' })).blob(),
    checkQuoteDocument: (quoteId, pieceId, corrections, idempotencyKey) =>
      post<CheckPreview>(`${piecePath(quoteId, pieceId)}/checks`, { corrections }, idempotencyKey),
    auditQuoteDocument: async (quoteId, pieceId, etag, outcome, reason, idempotencyKey = newIdempotencyKey()) =>
      pieceOf(
        await send(`${piecePath(quoteId, pieceId)}/audit`, {
          method: 'POST',
          body: { outcome, reason },
          headers: guarded(etag, idempotencyKey),
        }),
      ),
  };
}
