import type { components as attestation } from './generated/attestation';
import type { components as billing } from './generated/billing';
import type { components as claims } from './generated/claims';
import type { components as docai } from './generated/docai';
import type { components as policy } from './generated/policy';
import type { components as portal } from './generated/portal';
import type { components as catalog } from './generated/catalog';
import type { components as organization } from './generated/organization';
import type { components as party } from './generated/party';
import type { components as platform } from './generated/platform';
import type { components as quote } from './generated/quote';
import type { components as studio } from './generated/product-studio';
import type { components as task } from './generated/task';

export type Problem = catalog['schemas']['Problem'];
export type Link = catalog['schemas']['Link'];
export type CatalogProduct = catalog['schemas']['CatalogProduct'];
export type CatalogProductPage = catalog['schemas']['CatalogProductPage'];
export type CatalogProductVersion = catalog['schemas']['CatalogProductVersion'];
export type CatalogVersionStatus = catalog['schemas']['CatalogVersionStatus'];
export type ProductOffer = catalog['schemas']['ProductOffer'];
export type ProductOfferPlan = catalog['schemas']['ProductOfferPlan'];
export type ProductOfferCoverage = catalog['schemas']['ProductOfferCoverage'];
export type ProductOfferVariable = catalog['schemas']['ProductOfferVariable'];
export type ProductOfferQuestionnaire = catalog['schemas']['ProductOfferQuestionnaire'];
export type ProductOfferStep = catalog['schemas']['ProductOfferStep'];
export type ProductOfferQuestion = catalog['schemas']['ProductOfferQuestion'];
export type ProductOfferCondition = catalog['schemas']['ProductOfferCondition'];
export type GlossaryTerm = platform['schemas']['GlossaryTerm'];
export type GlossaryTermPage = platform['schemas']['GlossaryTermPage'];
export type JurisdictionPack = platform['schemas']['JurisdictionPack'];
export type PackTable = platform['schemas']['PackTable'];
export type Referential = platform['schemas']['Referential'];
export type ReferentialPage = platform['schemas']['ReferentialPage'];
export type ReferentialAttribute = platform['schemas']['ReferentialAttribute'];
export type ReferentialScope = platform['schemas']['ReferentialScope'];
export type ReferentialItem = platform['schemas']['ReferentialItem'];
export type ReferentialItemPage = platform['schemas']['ReferentialItemPage'];

/** Filtres des éléments d'un référentiel : juridiction obligatoire (code pays ou *). */
export interface ReferentialItemQuery extends PageRequest {
  jurisdiction: string;
  /** Enfants de cet élément. */
  parent?: string;
  /** Éléments sans parent seulement. */
  roots?: boolean;
  /** Recherche sans accents ni casse dans le code et les libellés. */
  q?: string;
}

export type ProductVersionStatus = studio['schemas']['ProductVersionStatus'];
export type Currency = studio['schemas']['Currency'];
export type LocalizedText = studio['schemas']['LocalizedText'];
export type Money = studio['schemas']['Money'];
export type Limit = studio['schemas']['Limit'];
export type Deductible = studio['schemas']['Deductible'];
export type Coverage = studio['schemas']['Coverage'];
export type CoverageCommission = studio['schemas']['CoverageCommission'];
export type Plan = studio['schemas']['Plan'];
export type ProductDefinition = studio['schemas']['ProductDefinition'];
export type HalFormsTemplate = studio['schemas']['HalFormsTemplate'];
export type HalFormsProperty = HalFormsTemplate['properties'][number];
export type Templates = studio['schemas']['Templates'];
export type StudioVersion = studio['schemas']['StudioVersion'];
export type StudioVersionSummary = studio['schemas']['StudioVersionSummary'];
export type StudioVersionPage = studio['schemas']['StudioVersionPage'];
export type CreateProductRequest = studio['schemas']['CreateProductRequest'];
export type CreateVersionRequest = studio['schemas']['CreateVersionRequest'];
export type ChecksReport = studio['schemas']['ChecksReport'];
export type CheckResult = ChecksReport['checks'][number];
export type HistoryPage = studio['schemas']['HistoryPage'];
export type PricingModel = studio['schemas']['PricingModel'];
/** Questionnaire d'une définition de produit (§5.1) : étapes et questions, conditions d'affichage. */
export type Questionnaire = studio['schemas']['Questionnaire'];
export type QuestionnaireStep = studio['schemas']['QuestionnaireStep'];
export type QuestionnaireQuestion = studio['schemas']['Question'];
export type QuestionnaireOption = studio['schemas']['QuestionOption'];
export type QuestionnaireCondition = studio['schemas']['QuestionCondition'];
export type PricingVariable = studio['schemas']['PricingVariable'];
export type DecisionTable = studio['schemas']['DecisionTable'];
export type CoveragePricing = studio['schemas']['CoveragePricing'];
export type PricingStep = studio['schemas']['PricingStep'];
export type PricingTerm = studio['schemas']['PricingTerm'];
export type InstalmentPlan = studio['schemas']['InstalmentPlan'];
export type InstalmentOption = InstalmentPlan['options'][number];
export type PricingTest = studio['schemas']['PricingTest'];
export type PricingProperty = studio['schemas']['PricingProperty'];
export type PricingRule = studio['schemas']['PricingRule'];
export type TestResults = studio['schemas']['TestResults'];
export type TestOutcome = TestResults['outcomes'][number];
export type PropertyResult = TestResults['properties'][number];
export type PricingFinding = studio['schemas']['PricingFinding'];
export type SimulationRequest = studio['schemas']['SimulationRequest'];
export type SimulationResult = studio['schemas']['SimulationResult'];
export type CoveragePremium = SimulationResult['coverages'][number];
export type SimulationRule = SimulationResult['rules'][number];
export type TraceStep = CoveragePremium['trace'][number];
export type ScheduleInstalment = studio['schemas']['ScheduleInstalment'];
export type PackReference = studio['schemas']['PackReference'];
export type Invoice = studio['schemas']['Invoice'];
export type TaxLine = Invoice['taxes'][number];
export type HistoryEntry = HistoryPage['items'][number];
export type RegressionReport = studio['schemas']['RegressionReport'];
export type RegressionCase = studio['schemas']['RegressionCase'];
export type RegressionSummary = studio['schemas']['RegressionSummary'];
export type PremiumAmounts = studio['schemas']['PremiumAmounts'];

export type LegalEntity = organization['schemas']['LegalEntity'];
export type LegalEntityPage = organization['schemas']['LegalEntityPage'];
export type OrganizationKind = organization['schemas']['OrganizationKind'];
export type Organization = organization['schemas']['Organization'];
export type OrganizationPage = organization['schemas']['OrganizationPage'];
export type CreateOrganizationRequest = organization['schemas']['CreateOrganizationRequest'];
export type UpdateOrganizationRequest = organization['schemas']['UpdateOrganizationRequest'];
export type Brand = organization['schemas']['Brand'];
export type BrandRequest = organization['schemas']['BrandRequest'];
export type Role = organization['schemas']['Role'];
export type DirectoryUser = organization['schemas']['DirectoryUser'];
export type DirectoryUserPage = organization['schemas']['DirectoryUserPage'];
export type CreateUserRequest = organization['schemas']['CreateUserRequest'];
export type CreatedUser = organization['schemas']['CreatedUser'];
export type UserAccessRequest = organization['schemas']['UserAccessRequest'];
export type Me = organization['schemas']['Me'];
export type AdminCodeStatus = organization['schemas']['AdminCodeStatus'];
export type AdminCodeInput = organization['schemas']['AdminCodeInput'];

/**
 * Validation « au nom de » (ADR-0049) : motif et code personnel de l'administrateur, ajoutés au corps d'une
 * action qu'il fait au nom d'une autre personne. Le code n'est jamais gardé côté écran.
 */
export interface OnBehalf {
  reason: string;
  code: string;
}
export type HolderType = organization['schemas']['HolderType'];
export type DelegationPowers = organization['schemas']['Powers'];
export type Delegation = organization['schemas']['Delegation'];
export type DelegationPage = organization['schemas']['DelegationPage'];
export type SubmitDelegationRequest = organization['schemas']['SubmitDelegationRequest'];
export type CommissionTerms = organization['schemas']['CommissionTerms'];
export type CommissionAcquisition = CommissionTerms['acquisition'];
export type DelegationAgreement = organization['schemas']['DelegationAgreement'];
export type DelegationAgreementPage = organization['schemas']['DelegationAgreementPage'];
export type PermissionDecision = organization['schemas']['PermissionCheck'];
export type PermissionAction = PermissionDecision['action'];
export type Task = task['schemas']['Task'];
export type TaskPage = task['schemas']['TaskPage'];
export type TaskKind = task['schemas']['TaskKind'];
export type TaskSummary = task['schemas']['TaskSummary'];
export type CreateTaskRequest = task['schemas']['CreateTaskRequest'];

/** Portée de la corbeille : absente (attribuées et à prendre), me, claimable ou all (TENANT_ADMIN). */
export interface TaskQuery {
  assignee?: 'me' | 'claimable' | 'all' | undefined;
  status?: 'OPEN' | 'COMPLETED' | undefined;
}

/** Organisation et son ETag, à renvoyer en If-Match pour la modifier. */
export interface OrganizationWithEtag {
  organization: Organization;
  etag: string;
}

/** Marque du locataire et son ETag. */
export interface BrandWithEtag {
  brand: Brand;
  etag: string;
}

/** Question « puis-je ? » : valeur et date facultatives (aujourd'hui), user réservé à TENANT_ADMIN. */
export interface PermissionQuery {
  action: PermissionAction;
  product: string;
  value?: string | undefined;
  date?: string | undefined;
  user?: string | undefined;
}

/** Type de média des classeurs Excel échangés avec l'atelier (tables de décision). */
export const XLSX_MEDIA_TYPE = 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet';

/** Version de l'atelier et son ETag, à renvoyer en If-Match pour la modifier. */
export interface VersionWithEtag {
  version: StudioVersion;
  etag: string;
}

/** Paramètres de pagination par curseur (§9.4). */
export interface PageRequest {
  cursor?: string;
  limit?: number;
}

export type PartyKind = party['schemas']['PartyKind'];
export type KycLevel = party['schemas']['KycLevel'];
export type MatchReason = party['schemas']['MatchReason'];
export type ConsentPurpose = party['schemas']['ConsentPurpose'];
export type ConsentChannel = party['schemas']['ConsentChannel'];
export type IdentifierType = party['schemas']['IdentifierType'];
export type PartyPerson = party['schemas']['PartyPerson'];
export type PartyOrganization = party['schemas']['PartyOrganization'];
export type PartyAddress = party['schemas']['PartyAddress'];
export type PartyIdentifier = party['schemas']['PartyIdentifier'];
export type PartyContact = party['schemas']['PartyContact'];
export type PartyContactInput = party['schemas']['PartyContactInput'];
export type PartyConsent = party['schemas']['PartyConsent'];
export type PartyConsentInput = party['schemas']['PartyConsentInput'];
export type PartyInput = party['schemas']['PartyInput'];
export type CreatePartyRequest = party['schemas']['CreatePartyRequest'];
export type SearchPartiesRequest = party['schemas']['SearchPartiesRequest'];
export type PartySummary = party['schemas']['PartySummary'];
export type PartySummaryList = party['schemas']['PartySummaryList'];
export type Party = party['schemas']['Party'];
export type MessageChannel = party['schemas']['MessageChannel'];
export type MessageStatus = party['schemas']['MessageStatus'];
export type PartyMessage = party['schemas']['PartyMessage'];
export type PartyMessagePage = party['schemas']['PartyMessagePage'];

/** Fiche d'un client et son ETag, à renvoyer dans If-Match. */
export interface PartyWithEtag {
  party: Party;
  etag: string;
}

export type QuoteStatus = quote['schemas']['QuoteStatus'];
export type QuoteAmount = quote['schemas']['QuoteAmount'];
export type QuoteInput = quote['schemas']['QuoteInput'];
export type QuotePrice = quote['schemas']['QuotePrice'];
export type Quote = quote['schemas']['Quote'];
export type QuoteRule = quote['schemas']['QuoteRule'];
export type QuoteReferral = quote['schemas']['QuoteReferral'];
export type QuoteDeclaration = quote['schemas']['QuoteDeclaration'];
export type QuoteDeclaredAnswer = quote['schemas']['QuoteDeclaredAnswer'];
export type QuoteSummary = quote['schemas']['QuoteSummary'];
export type QuotePage = quote['schemas']['QuotePage'];
export type QuoteSummaryList = quote['schemas']['QuoteSummaryList'];
export type QuotePlanComparisonList = quote['schemas']['QuotePlanComparisonList'];
export type QuotePlanComparison = QuotePlanComparisonList['items'][number];
export type QuoteHistory = quote['schemas']['QuoteHistory'];
export type QuoteHistoryEntry = QuoteHistory['items'][number];
export type AcceptanceChannel = quote['schemas']['AcceptanceChannel'];
export type QuoteAcceptance = quote['schemas']['QuoteAcceptance'];
export type QuoteTransfer = quote['schemas']['QuoteTransfer'];
export type QuoteTransferExchange = quote['schemas']['QuoteTransferExchange'];
export type QuotePendingAcceptance = quote['schemas']['QuotePendingAcceptance'];
export type QuoteAcceptanceRequest = quote['schemas']['QuoteAcceptanceRequest'];
export type QuoteAcceptanceCode = quote['schemas']['QuoteAcceptanceCode'];
export type EvidenceFile = quote['schemas']['EvidenceFile'];
export type EvidenceStep = quote['schemas']['EvidenceStep'];
export type EvidenceDocument = quote['schemas']['EvidenceDocument'];
export type EvidenceIntegrity = quote['schemas']['EvidenceIntegrity'];

export type PaymentStatus = billing['schemas']['PaymentStatus'];
export type PaymentRequest = billing['schemas']['PaymentRequest'];
export type PaymentRequestInput = billing['schemas']['PaymentRequestInput'];
export type PaymentInvoiceRef = billing['schemas']['PaymentInvoiceRef'];
export type PaymentSubjectType = billing['schemas']['PaymentSubjectType'];
export type PaymentProposal = billing['schemas']['PaymentProposal'];
export type PaymentRequestList = billing['schemas']['PaymentRequestList'];
export type PaymentMethod = billing['schemas']['PaymentMethod'];
export type PaymentMethodOffer = billing['schemas']['PaymentMethodOffer'];
export type CashSessionStatus = billing['schemas']['CashSessionStatus'];
export type CashSession = billing['schemas']['CashSession'];
export type CashReceipt = billing['schemas']['CashReceipt'];
export type CashSessionPage = billing['schemas']['CashSessionPage'];
export type CashClosureInput = billing['schemas']['CashClosureInput'];

/** Filtre des sessions de caisse : état, et les siennes seulement (administrateur). */
export interface CashSessionQuery {
  status?: CashSessionStatus | undefined;
  mine?: boolean | undefined;
}

/** Session de caisse et son ETag, à renvoyer dans If-Match pour la clôturer ou l'approuver. */
export interface CashSessionWithEtag {
  session: CashSession;
  etag: string;
}

export type PolicyStatus = policy['schemas']['PolicyStatus'];
export type Policy = policy['schemas']['Policy'];
export type PolicySummary = policy['schemas']['PolicySummary'];
export type PolicyPage = policy['schemas']['PolicyPage'];
export type PolicyInvoice = policy['schemas']['PolicyInvoice'];
export type PolicyInvoicePayment = policy['schemas']['PolicyInvoicePayment'];
export type PolicyInvoiceProposal = policy['schemas']['PolicyInvoiceProposal'];
export type PolicyRefundDue = policy['schemas']['PolicyRefundDue'];
export type PolicyDocument = policy['schemas']['PolicyDocument'];
export type PolicyAmount = policy['schemas']['PolicyAmount'];
export type PolicyTemplate = policy['schemas']['PolicyTemplate'];
export type PolicyCancellationReason = policy['schemas']['PolicyCancellationReason'];
export type PolicySuspensionReason = policy['schemas']['PolicySuspensionReason'];
export type PolicyCancellationSimulation = policy['schemas']['PolicyCancellationSimulation'];
export type PolicyTransaction = policy['schemas']['PolicyTransaction'];
export type PolicyTransactionPage = policy['schemas']['PolicyTransactionPage'];
export type PolicyPeriod = policy['schemas']['PolicyPeriod'];
export type PolicyCoverage = policy['schemas']['PolicyCoverage'];
export type PolicyCancellationSimulationInput = policy['schemas']['PolicyCancellationSimulationRequest'];
export type PolicyCancellationInput = policy['schemas']['PolicyCancellationRequest'];
export type PolicySuspensionInput = policy['schemas']['PolicySuspensionRequest'];
export type PolicyReinstatementInput = policy['schemas']['PolicyReinstatementRequest'];
export type PolicyAnnulmentReason = policy['schemas']['PolicyAnnulmentReason'];
export type PolicyAnnulmentSimulation = policy['schemas']['PolicyAnnulmentSimulation'];
export type PolicyAnnulmentSimulationInput = policy['schemas']['PolicyAnnulmentSimulationRequest'];
export type PolicyAnnulmentInput = policy['schemas']['PolicyAnnulmentRequest'];
export type PolicyDuplicateDocument = policy['schemas']['PolicyDuplicateDocument'];
export type PolicyDuplicateReason = policy['schemas']['PolicyDuplicateReason'];
export type PolicyDuplicateInput = policy['schemas']['PolicyDuplicateRequest'];
export type PolicyEndorsementReason = policy['schemas']['PolicyEndorsementReason'];
export type PolicyEndorsementInput = policy['schemas']['PolicyEndorsementRequest'];
export type PolicyEndorsementChange = policy['schemas']['PolicyEndorsementChange'];
export type PolicyEndorsementSimulation = policy['schemas']['PolicyEndorsementSimulation'];
export type PolicyEndorsement = policy['schemas']['PolicyEndorsement'];
export type PolicyRule = policy['schemas']['PolicyRule'];
export type PolicyRenewalMode = policy['schemas']['PolicyRenewalMode'];
export type PolicyRenewalState = policy['schemas']['PolicyRenewalState'];
export type PolicyNonRenewalReason = policy['schemas']['PolicyNonRenewalReason'];
export type PolicyRenewalInput = policy['schemas']['PolicyRenewalRequest'];
export type PolicyNonRenewalInput = policy['schemas']['PolicyNonRenewalRequest'];
export type PolicyRenewalSimulation = policy['schemas']['PolicyRenewalSimulation'];
export type PolicyRenewalBrief = policy['schemas']['PolicyRenewalBrief'];
export type PolicyRenewal = policy['schemas']['PolicyRenewal'];
export type RenewalSummary = policy['schemas']['RenewalSummary'];
export type RenewalPage = policy['schemas']['RenewalPage'];
export type Receivable = policy['schemas']['Receivable'];
export type ReceivablePage = policy['schemas']['ReceivablePage'];
export type PolicyCommissions = policy['schemas']['PolicyCommissions'];
export type CommissionLine = billing['schemas']['CommissionLine'];
export type CommissionStatement = billing['schemas']['CommissionStatement'];
export type CommissionAmount = billing['schemas']['CommissionAmount'];

/** Bordereau demandé : le mois (AAAA-MM, le mois courant par défaut) et l'organisation intermédiaire. */
export interface CommissionStatementQuery {
  period?: string;
  organization?: string;
}
export type Claim = claims['schemas']['Claim'];
export type ClaimPage = claims['schemas']['ClaimPage'];
export type ClaimStatus = claims['schemas']['ClaimStatus'];
export type ClaimNature = claims['schemas']['ClaimNature'];
export type ClaimCheck = claims['schemas']['ClaimCheck'];
export type ClaimCheckCode = claims['schemas']['ClaimCheckCode'];
export type ClaimCheckOutcome = claims['schemas']['ClaimCheckOutcome'];
export type ClaimRejectionReason = claims['schemas']['ClaimRejectionReason'];
export type ClaimDeclarationInput = claims['schemas']['ClaimDeclarationInput'];
export type ClaimOpeningInput = claims['schemas']['ClaimOpeningInput'];
export type ClaimRejectionInput = claims['schemas']['ClaimRejectionInput'];
export type ClaimThirdParty = claims['schemas']['ClaimThirdParty'];
export type ClaimVictim = claims['schemas']['ClaimVictim'];
export type ClaimWitness = claims['schemas']['ClaimWitness'];
export type ClaimTransition = claims['schemas']['ClaimTransition'];

/** Sinistres demandés : état, contrat et numéro exact (casse indifférente), chacun facultatif. */
export interface ClaimQuery {
  status?: ClaimStatus | undefined;
  policyId?: string | undefined;
  number?: string | undefined;
}

/** Sinistre et son ETag, à renvoyer dans If-Match pour ouvrir le dossier ou refuser la prise en charge. */
export interface ClaimWithEtag {
  claim: Claim;
  etag: string;
}
export type ReceivableStage = Receivable['stage'];
export type PolicyInvoiceReminder = policy['schemas']['PolicyInvoiceReminder'];
export type PolicyInvoiceDunning = policy['schemas']['PolicyInvoiceDunning'];

/** Lecture bi-temporelle de la couverture : jour lu et instant de connaissance (par défaut, aujourd'hui et maintenant). */
export interface PolicyCoverageQuery {
  on?: string | undefined;
  asOf?: string | undefined;
}

/** Filtre des contrats : client, devis d'origine. */
export interface PolicyQuery {
  partyId?: string | undefined;
  quoteId?: string | undefined;
}

/** Contrat et son ETag. */
export interface PolicyWithEtag {
  policy: Policy;
  etag: string;
}

/** Proposition de renouvellement et l'ETag du contrat, à renvoyer dans If-Match pour l'acte suivant. */
export interface PolicyRenewalWithEtag {
  renewal: PolicyRenewal;
  etag: string;
}

/** Quittance d'un contrat et son ETag, à renvoyer dans If-Match pour enregistrer son remboursement. */
export interface PolicyInvoiceWithEtag {
  invoice: PolicyInvoice;
  etag: string;
}

/** Remboursement effectué d'une quittance de remboursement : moyen, référence de l'opération, note. */
export type PolicyRefundInput = policy['schemas']['PolicyRefundRequest'];

export type AttestationStatus = attestation['schemas']['AttestationStatus'];
export type Attestation = attestation['schemas']['Attestation'];
export type AttestationVerification = attestation['schemas']['AttestationVerification'];

/** Attestation d'assurance et son ETag, à renvoyer dans If-Match pour l'annuler. */
export interface AttestationWithEtag {
  attestation: Attestation;
  etag: string;
}

export type DocumentType = docai['schemas']['DocaiDocumentType'];
export type PieceStatus = docai['schemas']['DocaiPieceStatus'];
export type DocumentPiece = docai['schemas']['DocaiDocumentPiece'];
export type QuoteDocuments = docai['schemas']['DocaiQuoteDocuments'];
export type DocumentPieceDecision = docai['schemas']['DocaiDecision']['decision'];
export type DocumentReview = docai['schemas']['DocaiReview'];
export type DocumentReviewPage = docai['schemas']['DocaiReviewPage'];
export type DocumentReviewKind = 'REVIEW' | 'AUDIT';
export type FieldBox = docai['schemas']['DocaiFieldBox'];
export type DocumentCorrections = docai['schemas']['DocaiCorrections'];
export type DocumentCorrection = docai['schemas']['DocaiCorrection'];
export type CheckPreview = docai['schemas']['DocaiCheckPreview'];
export type PieceAudit = docai['schemas']['DocaiAudit'];
export type PieceAuditOutcome = docai['schemas']['DocaiAuditRequest']['outcome'];

/** Pièce du dossier et son ETag, à renvoyer dans If-Match pour la décider. */
export interface DocumentPieceWithEtag {
  piece: DocumentPiece;
  etag: string;
}

/** Demande de paiement et son ETag, à renvoyer dans If-Match pour l'annuler. */
export interface PaymentRequestWithEtag {
  payment: PaymentRequest;
  etag: string;
}

/** Devis et son ETag, à renvoyer dans If-Match pour toute action. */
export interface QuoteWithEtag {
  quote: Quote;
  etag: string;
}

/** Filtres de la liste des devis : un client, des états, ses propres devis. */
export interface QuoteQuery {
  party?: string;
  status?: QuoteStatus[];
  mine?: boolean;
}

// Espace client (contrat portal.yaml)
export type PortalBrand = portal['schemas']['PortalBrand'];
export type PortalSignInChallenge = portal['schemas']['PortalSignInChallenge'];
export type PortalSession = portal['schemas']['PortalSession'];
export type PortalMe = portal['schemas']['PortalMe'];
export type PortalPolicy = portal['schemas']['PortalPolicy'];
export type PortalPolicyPage = portal['schemas']['PortalPolicyPage'];
export type PortalPolicyDetail = portal['schemas']['PortalPolicyDetail'];
export type PortalPolicyStatus = portal['schemas']['PortalPolicyStatus'];
export type PortalAttestationStatus = portal['schemas']['PortalAttestationStatus'];
export type PortalDocument = PortalPolicyDetail['documents'][number];
export type PortalInvoice = PortalPolicyDetail['invoices'][number];
export type PortalPayment = PortalPolicyDetail['payments'][number];
