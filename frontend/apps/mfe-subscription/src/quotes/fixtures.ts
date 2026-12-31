import type {
  CatalogProductPage,
  DocumentPiece,
  DocumentType,
  EvidenceFile,
  PaymentProposal,
  PaymentRequest,
  PaymentRequestList,
  ProductOffer,
  Quote,
  QuoteDocuments,
  QuotePendingAcceptance,
  QuoteTransfer,
  QuoteTransferExchange,
} from '@skyrocket/api-client';
import { offerQuestionnaire, quote, quotePrice } from '@skyrocket/api-client/testing';
import { http, HttpResponse } from 'msw';

/** Offre de test d'AUTO-PART-GN 0.1 : trois formules, l'option Vol en Tiers Plus, cinq variables. */
export const OFFER: ProductOffer = {
  productCode: 'AUTO-PART-GN',
  productName: 'Auto Particulier Guinée',
  versionNumber: '0.1',
  jurisdiction: 'GN',
  currency: 'GNF',
  plans: [
    {
      code: 'TIERS',
      name: 'Tiers',
      coverages: [
        { code: 'RC', name: 'Responsabilité civile', included: true, mandatoryByLaw: true },
        { code: 'DEFENSE_RECOURS', name: 'Défense et recours', included: true, mandatoryByLaw: false },
      ],
    },
    {
      code: 'TIERS_PLUS',
      name: 'Tiers Plus',
      coverages: [
        { code: 'RC', name: 'Responsabilité civile', included: true, mandatoryByLaw: true },
        { code: 'DEFENSE_RECOURS', name: 'Défense et recours', included: true, mandatoryByLaw: false },
        { code: 'BRIS_GLACES', name: 'Bris de glaces', included: true, mandatoryByLaw: false },
        { code: 'VOL', name: 'Vol', included: false, mandatoryByLaw: false },
      ],
    },
    {
      code: 'TOUS_RISQUES',
      name: 'Tous Risques',
      coverages: [{ code: 'RC', name: 'Responsabilité civile', included: true, mandatoryByLaw: true }],
    },
  ],
  variables: [
    { code: 'puissanceFiscale', label: 'Puissance fiscale', type: 'NUMBER', values: [], minimum: '1', maximum: '50', adjustment: false },
    { code: 'energie', label: 'Énergie', type: 'TEXT', values: ['ESSENCE', 'DIESEL'], adjustment: false },
    { code: 'zone', label: 'Zone de circulation', type: 'TEXT', values: ['CONAKRY', 'INTERIEUR'], adjustment: false },
    { code: 'valeurVenale', label: 'Valeur vénale', type: 'NUMBER', values: [], minimum: '0', adjustment: false },
    { code: 'antivol', label: 'Antivol homologué', type: 'BOOLEAN', values: [], adjustment: false },
  ],
  _links: {
    self: { href: '/api/v1/catalog/products/AUTO-PART-GN/versions/0.1/offer' },
    version: { href: '/api/v1/catalog/products/AUTO-PART-GN/versions/0.1' },
  },
};

/** Catalogue publié : le produit auto en vente. */
export const CATALOG: CatalogProductPage = {
  items: [
    {
      code: 'AUTO-PART-GN',
      name: 'Auto Particulier Guinée',
      lineOfBusiness: 'AUTOMOBILE',
      jurisdiction: 'GN',
      currentVersion: { number: '0.1', status: 'PUBLISHED', commercialStart: '2027-01-01' },
      _links: { version: { href: '/api/v1/catalog/products/AUTO-PART-GN/versions/0.1' } },
    },
  ],
  nextCursor: null,
  _links: { self: { href: '/api/v1/catalog/products' } },
};

export const DRAFT: Quote = quote();

const SELF = `/api/v1/quotes/${DRAFT.id}`;

/** Devis tarifé : prix figé, TTC 157 000 GNF ; on peut l'émettre. */
export const PRICED: Quote = quote({
  status: 'PRICED',
  price: quotePrice(),
  total: { amount: '157000', currency: 'GNF' },
  _links: {
    ...DRAFT._links,
    issue: { href: `${SELF}/issue` },
  },
});

/** Devis émis, valable jusqu'au 8 février 2027 : il ne se modifie plus, il se révise. */
export const ISSUED: Quote = quote({
  status: 'ISSUED',
  price: quotePrice(),
  total: { amount: '157000', currency: 'GNF' },
  validUntil: '2027-02-08',
  issuedAt: '2027-01-09T10:00:00Z',
  issuedBy: 'agent',
  _links: {
    self: { href: SELF },
    party: DRAFT._links.party,
    history: { href: `${SELF}/history` },
    revisions: { href: `${SELF}/revisions` },
    compare: { href: `${SELF}/plan-comparisons` },
    revise: { href: `${SELF}/revisions` },
    cancel: { href: `${SELF}/cancellation` },
  },
});

/** Réponse Problem Details de l'API. */
export function problem(status: number, code: string, extra: object = {}) {
  return HttpResponse.json(
    { type: `https://api.skyrocket.example/problems/${code}`, title: code, status, code, retryable: false, ...extra },
    { status, headers: { 'Content-Type': 'application/problem+json' } },
  );
}

/** Texte d'un élément, espaces insécables des montants remplacés par des espaces simples. */
export function text(element: Element): string {
  return (element.textContent ?? '').replace(/[\u00a0\u202f]/g, ' ');
}

/** Offre d'AUTO-PART-GN 0.1 déclarée par son questionnaire (besoin, véhicule, circulation). */
export const QUESTIONNAIRE_OFFER: ProductOffer = { ...OFFER, questionnaire: offerQuestionnaire() };

/** Réponses complètes au questionnaire, sans antivol. */
export const ANSWERS = {
  usage: 'PRIVE',
  puissanceFiscale: 7,
  energie: 'ESSENCE',
  valeurVenale: 5000000,
  antivol: false,
  zone: 'CONAKRY',
  transportRemunere: false,
};

/** Devis en brouillon déclaré par le questionnaire. */
export const ANSWERED: Quote = quote({
  answers: ANSWERS,
  inputs: { puissanceFiscale: 7, energie: 'ESSENCE', valeurVenale: 5000000, antivol: false, zone: 'CONAKRY' },
});

/** Devis émis avec sa déclaration archivée. */
export const DECLARED: Quote = {
  ...ISSUED,
  answers: { ...ANSWERS, antivol: true, antivolMarque: 'Kryptos K2' },
  declaration: {
    declaredAt: '2027-01-09T10:00:00Z',
    answers: [
      { code: 'usage', purpose: 'NEED', label: 'Usage du véhicule', answer: 'PRIVE', answerLabel: 'Privé', contractual: false },
      { code: 'puissanceFiscale', purpose: 'RISK', label: 'Puissance fiscale (CV)', answer: 7, contractual: true },
      { code: 'valeurVenale', purpose: 'RISK', label: 'Valeur vénale (GNF)', answer: 5000000, contractual: true },
      { code: 'antivol', purpose: 'RISK', label: 'Antivol agréé', answer: true, contractual: true },
      { code: 'antivolMarque', purpose: 'RISK', label: "Marque de l'antivol", answer: 'Kryptos K2', contractual: true },
      { code: 'zone', purpose: 'RISK', label: 'Zone de circulation', answer: 'CONAKRY', answerLabel: 'Conakry', contractual: true },
      { code: 'remise', purpose: 'SALE', label: 'Remise commerciale (%)', answer: -5, contractual: false },
    ],
  },
};

/** Devis émis dont le client a un mobile (SMS) et un numéro WhatsApp : il peut recevoir un code d'acceptation. */
export const ACCEPTABLE: Quote = {
  ...ISSUED,
  acceptanceChannels: ['SMS', 'WHATSAPP'],
  _links: { ...ISSUED._links, requestAcceptance: { href: `${SELF}/acceptance-request` } },
};

/** Code d'acceptation envoyé maintenant par `channel`, valable dix minutes, renvoyable dans une minute. */
export function pendingAcceptance(channel: 'SMS' | 'WHATSAPP' = 'SMS', now = Date.now()): QuotePendingAcceptance {
  return {
    channel,
    recipient: '+224621000012',
    sentAt: new Date(now).toISOString(),
    expiresAt: new Date(now + 10 * 60_000).toISOString(),
    resendAfter: new Date(now + 60_000).toISOString(),
    attemptsLeft: 5,
  };
}

/** Devis émis dont le code d'acceptation attend la saisie. */
export function awaitingCode(pending: QuotePendingAcceptance = pendingAcceptance()): Quote {
  return {
    ...ACCEPTABLE,
    pendingAcceptance: pending,
    _links: { ...ACCEPTABLE._links, accept: { href: `${SELF}/acceptance` } },
  };
}

/** Devis accepté le 11 janvier 2027 à 9 h 03 (UTC) par code envoyé par SMS, saisi par agent. */
export const ACCEPTED: Quote = {
  ...ISSUED,
  status: 'ACCEPTED',
  acceptance: {
    method: 'CODE',
    channel: 'SMS',
    recipient: '+224621000012',
    codeSentAt: '2027-01-11T09:00:00Z',
    acceptedAt: '2027-01-11T09:03:00Z',
    acceptedBy: 'agent',
  },
  _links: {
    self: { href: SELF },
    party: DRAFT._links.party,
    history: { href: `${SELF}/history` },
    revisions: { href: `${SELF}/revisions` },
    evidence: { href: `${SELF}/evidence` },
  },
};

/** Dossier de preuve d'ACCEPTED : documents présentés, code envoyé, consentement donné. */
export const EVIDENCE: EvidenceFile = {
  subjectType: 'QUOTE',
  subjectId: DRAFT.id,
  steps: [
    {
      sequence: 1,
      occurredAt: '2027-01-11T09:00:00Z',
      step: 'DOCUMENTS_PRESENTED',
      actorName: 'agent',
      ip: '203.0.113.7',
      userAgent: 'Mozilla/5.0 (X11; Linux x86_64) Firefox/140.0',
      documents: [
        { kind: 'QUOTE', title: 'Devis DEV-2027-000001 R1', sha256: '3f9a1c2b7d4e5f60718293a4b5c6d7e8f9a0b1c2d3e4f5061728394a5b6c7d8e' },
        { kind: 'DECLARATION', title: 'Déclaration du risque', sha256: '0a1b2c3d4e5f60718293a4b5c6d7e8f9a0b1c2d3e4f5061728394a5b6c7d8e9f' },
      ],
      details: { partyName: 'Mamadou DIALLO' },
      hash: 'a'.repeat(64),
      seal: 'c2NlYXUx',
    },
    {
      sequence: 2,
      occurredAt: '2027-01-11T09:00:01Z',
      step: 'CODE_SENT',
      actorName: 'agent',
      ip: '203.0.113.7',
      documents: [],
      details: { channel: 'SMS', recipient: '+224621000012' },
      hash: 'b'.repeat(64),
      seal: 'c2NlYXUy',
    },
    {
      sequence: 3,
      occurredAt: '2027-01-11T09:03:00Z',
      step: 'CONSENT_GIVEN',
      actorName: 'agent',
      ip: '203.0.113.7',
      documents: [],
      details: { channel: 'SMS', recipient: '+224621000012', partyName: 'Mamadou DIALLO' },
      hash: 'c'.repeat(64),
      seal: 'c2NlYXUz',
    },
  ],
  integrity: { verified: true },
  seal: { algorithm: 'Ed25519', keyId: '4f1c2a9b8e7d6c5b', publicKey: 'MCowBQYDK2VwAyEAq83vEXi2Y4mBCQ' },
};

/** Transmission ouverte par le courtier, sans échange. */
const TRANSFER: QuoteTransfer = {
  transferredAt: '2027-01-11T09:05:00Z',
  transferredBy: 'courtier',
  comment: 'Client pressé.',
  exchanges: [],
  complementRequested: false,
};

/** Demande de complément de l'agent. */
export const COMPLEMENT_REQUEST: QuoteTransferExchange = {
  kind: 'REQUEST',
  at: '2027-01-11T10:00:00Z',
  by: 'agent',
  message: 'Photo de la carte grise ?',
};

/** Devis accepté vu du courtier : il peut le transmettre. */
export const TRANSFERABLE: Quote = {
  ...ACCEPTED,
  _links: { ...ACCEPTED._links, transfer: { href: `${SELF}/transfer` } },
};

/** Devis transmis vu d'un agent : prendre en charge, demander un complément ou refuser. */
export const TRANSFERRED: Quote = {
  ...ACCEPTED,
  status: 'TRANSFERRED',
  transfer: TRANSFER,
  _links: {
    ...ACCEPTED._links,
    claimTransfer: { href: `${SELF}/transfer-claim` },
    requestComplement: { href: `${SELF}/complement-request` },
    rejectTransfer: { href: `${SELF}/transfer-rejection` },
  },
};

/** Devis transmis en attente de complément, vu de l'agent (`broker` faux) ou du courtier. */
export function complementAsked(broker: boolean): Quote {
  return {
    ...TRANSFERRED,
    transfer: { ...TRANSFER, exchanges: [COMPLEMENT_REQUEST], complementRequested: true },
    _links: broker
      ? { ...ACCEPTED._links, sendComplement: { href: `${SELF}/complement` } }
      : { ...ACCEPTED._links, rejectTransfer: { href: `${SELF}/transfer-rejection` } },
  };
}

/** Devis pris en charge par l'agent : prêt à émettre. */
export const READY_TO_BIND: Quote = {
  ...ACCEPTED,
  status: 'READY_TO_BIND',
  transfer: { ...TRANSFER, claimedAt: '2027-01-11T12:00:00Z', claimedBy: 'agent' },
};

/** Dossier transmis refusé par l'agent. */
export const TRANSFER_REJECTED: Quote = {
  ...ACCEPTED,
  status: 'DECLINED',
  transfer: { ...TRANSFER, rejectedAt: '2027-01-11T12:00:00Z', rejectedBy: 'agent', reason: 'Hors délégation.' },
};

/** Compte marchand du distributeur sur lequel le client paie. */
export const MERCHANT: PaymentRequest['merchant'] = {
  holderKind: 'DISTRIBUTOR',
  holderName: 'SkyRocket Insurance',
  accountCode: 'OM-GN-0001',
};

/** Paiement que l'agent peut demander sur le devis prêt à émettre : première échéance sur quatre. */
export const PAYMENT_PROPOSAL: PaymentProposal = {
  amount: 437500,
  currency: 'GNF',
  instalment: 1,
  instalments: 4,
  payerPhone: '+224622123456',
  methods: [{ method: 'ORANGE_MONEY', merchant: MERCHANT }],
};

/** Compte bancaire du distributeur : dépôt des espèces, virements et chèques. */
export const BANK: PaymentRequest['merchant'] = {
  holderKind: 'DISTRIBUTOR',
  holderName: 'SkyRocket Insurance',
  accountCode: 'GN-ECOBANK-0001',
};

/** Proposition avec tous les moyens : Orange Money et, avec le compte bancaire, espèces, virement et chèque. */
export const ALL_METHODS: PaymentProposal = {
  ...PAYMENT_PROPOSAL,
  methods: [
    { method: 'ORANGE_MONEY', merchant: MERCHANT },
    { method: 'CASH', merchant: BANK },
    { method: 'BANK_TRANSFER', merchant: BANK },
    { method: 'CHEQUE', merchant: BANK },
  ],
};

/** Demande hors ligne (espèces, virement, chèque) : sans téléphone ni échéance, sur le compte bancaire. */
export function offline(method: 'CASH' | 'BANK_TRANSFER' | 'CHEQUE', extra: Partial<PaymentRequest> = {}): PaymentRequest {
  const id = extra.id ?? '0194c3d4-0000-7000-8000-0000000000e3';
  const self = `/api/v1/payment-requests/${id}`;
  const base = payment({ id, method, provider: method === 'CASH' ? 'cash-desk' : 'bank', merchant: BANK, version: 0 });
  const { payerPhone: _phone, expiresAt: _expires, ...rest } = base;
  return {
    ...rest,
    reference: 'PAI-9H3N2RW5VC',
    _links: { self: { href: self }, quote: { href: `/api/v1/quotes/${READY_TO_BIND.id}` }, cancel: { href: `${self}/cancellation` } },
    ...extra,
  };
}

/** Demande de paiement du devis prêt à émettre ; en attente sur le téléphone du client sauf `extra`. */
export function payment(extra: Partial<PaymentRequest> = {}): PaymentRequest {
  const id = extra.id ?? '0194c3d4-0000-7000-8000-0000000000e1';
  const self = `/api/v1/payment-requests/${id}`;
  const open = (extra.status ?? 'PENDING') === 'PENDING';
  return {
    id,
    reference: 'PAI-7K2M9QX4TB',
    subjectType: 'QUOTE',
    quote: { id: READY_TO_BIND.id, reference: READY_TO_BIND.reference },
    method: 'ORANGE_MONEY',
    provider: 'simulator',
    amount: 437500,
    currency: 'GNF',
    instalment: 1,
    instalments: 4,
    payerPhone: '+224622123456',
    merchant: MERCHANT,
    status: 'PENDING',
    createdAt: '2027-01-11T12:30:00Z',
    createdBy: 'agent',
    expiresAt: '2027-01-11T12:45:00Z',
    version: 1,
    _links: {
      self: { href: self },
      quote: { href: `/api/v1/quotes/${READY_TO_BIND.id}` },
      ...(open ? { cancel: { href: `${self}/cancellation` }, check: { href: `${self}/status-check` } } : {}),
    },
    ...extra,
  };
}

/** Demandes de paiement du devis, les plus récentes d'abord, et proposition éventuelle. */
export function payments(items: PaymentRequest[], proposal?: PaymentProposal): PaymentRequestList {
  return {
    items,
    ...(proposal ? { proposal } : {}),
    _links: {
      self: { href: `/api/v1/payment-requests?quoteId=${READY_TO_BIND.id}` },
      ...(proposal ? { request: { href: '/api/v1/payment-requests' } } : {}),
    },
  };
}

const LABELS: Record<DocumentType, string> = {
  IDENTITY: 'Pièce d’identité',
  DRIVING_LICENCE: 'Permis de conduire',
  VEHICLE_REGISTRATION: 'Carte grise',
  VEHICLE_PHOTO: 'Photo du véhicule',
};

/** Pièce du dossier (par défaut : pièce d'identité validée, nom et numéro lus) ; en analyse ou à vérifier, sans décision. */
export function piece(type: DocumentType = 'IDENTITY', extra: Partial<DocumentPiece> = {}): DocumentPiece {
  const id = `0194e9d1-0000-7000-8000-${String(Object.keys(LABELS).indexOf(type) + 1).padStart(12, '0')}`;
  const self = `${SELF}/documents/${id}`;
  const built: DocumentPiece = {
    id,
    type,
    label: LABELS[type],
    status: 'VALIDATED',
    fileName: 'piece.jpg',
    mediaType: 'image/jpeg',
    size: 48_213,
    uploadedAt: '2027-01-11T09:00:00Z',
    uploadedBy: 'agent',
    decidedAt: '2027-01-11T09:00:04Z',
    decidedBy: 'docai',
    checks: [],
    fields: [
      { name: 'surname', value: 'DIALLO', confidence: 0.98 },
      { name: 'givenNames', value: 'Mamadou', confidence: 0.97 },
      { name: 'documentNumber', value: 'GN1234567', confidence: 0.95 },
    ],
    version: 1,
    _links: { self: { href: self } },
    ...extra,
  };
  if (built.status === 'PENDING' || built.status === 'TO_REVIEW') {
    const { decidedAt, decidedBy, ...undecided } = built;
    void decidedAt;
    void decidedBy;
    return undecided;
  }
  return built;
}

/** Pièce à vérifier par un agent, avec sa consigne et le lien de décision. */
export function pieceToReview(type: DocumentType = 'IDENTITY'): DocumentPiece {
  const base = piece(type);
  return piece(type, {
    status: 'TO_REVIEW',
    instruction: 'Le nom lu ne correspond pas au souscripteur : vérifiez la pièce.',
    fields: [],
    _links: { self: base._links.self, decide: { href: `${base._links.self.href}/decision` } },
  });
}

/** Pièces exigées par AUTO-PART-GN 2026.1 : identité et carte grise obligatoires, photo facultative. */
export function quoteDocuments(pieces: Partial<Record<DocumentType, DocumentPiece>> = {}): QuoteDocuments {
  const requirements = (
    [
      ['IDENTITY', true],
      ['VEHICLE_REGISTRATION', true],
      ['VEHICLE_PHOTO', false],
    ] as const
  ).map(([type, required]) => {
    const current = pieces[type];
    return { type, label: LABELS[type], required, ...(current ? { piece: current } : {}) };
  });
  return {
    policy: { code: 'AUTO-PART-GN', version: '2026.1' },
    complete: requirements.every((requirement) => !requirement.required || requirement.piece?.status === 'VALIDATED'),
    requirements,
  };
}

/** Produit sans politique de pièces : rien à fournir. */
export const NO_DOCUMENTS: QuoteDocuments = { complete: true, requirements: [] };

/** Pièces d'un devis d'un produit sans politique, pour les tests qui ne portent pas sur les pièces. */
export const noDocuments = http.get('http://api.test/api/v1/quotes/:id/documents', () => HttpResponse.json(NO_DOCUMENTS));
