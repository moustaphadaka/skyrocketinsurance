import type {
  Attestation,
  CommissionLine,
  CommissionStatement,
  Organization,
  OrganizationPage,
  PolicyCommissions,
  Policy,
  PolicyEndorsement,
  PolicyEndorsementSimulation,
  PolicyInvoice,
  PolicyAnnulmentSimulation,
  PolicyCancellationSimulation,
  PolicyPage,
  PolicyRenewal,
  PolicyRenewalSimulation,
  PolicySummary,
  PolicyTransaction,
  PolicyTransactionPage,
  Quote,
  Receivable,
  ReceivablePage,
  RenewalPage,
  RenewalSummary,
} from '@skyrocket/api-client';
import { DIALLO } from '../clients/test-support';
import { offline, READY_TO_BIND } from '../quotes/fixtures';

export const POLICY_ID = '0194e5f6-0000-7000-8000-0000000000a1';
export const SCHEDULE_ID = '0194e5f6-0000-7000-8000-0000000000b1';
export const RECEIPT_ID = '0194e5f6-0000-7000-8000-0000000000b2';
export const ATTESTATION_DOCUMENT_ID = '0194e5f6-0000-7000-8000-0000000000b3';
export const ATTESTATION_ID = '0194f7a8-0000-7000-8000-0000000000a1';
const SELF = `/api/v1/policies/${POLICY_ID}`;
const QUOTE_SELF = `/api/v1/quotes/${READY_TO_BIND.id}`;

const gnf = (amount: string) => ({ amount, currency: 'GNF' });

/** Paiement en espèces confirmé de la première échéance du devis prêt à émettre. */
export const CONFIRMED_CASH = offline('CASH', {
  status: 'CONFIRMED',
  amount: 162000,
  instalments: 1,
  confirmedAt: '2027-01-11T12:40:00Z',
  receiptNumber: 'REC-2027-000001',
  _links: { self: { href: '/api/v1/payment-requests/0194c3d4-0000-7000-8000-0000000000e3' }, quote: { href: QUOTE_SELF } },
});

/** Devis prêt à émettre que l'appelant peut convertir en contrat. */
export const BINDABLE: Quote = {
  ...READY_TO_BIND,
  _links: { ...READY_TO_BIND._links, bind: { href: `${QUOTE_SELF}/bind` } },
};

/** Devis converti en contrat. */
export const BOUND: Quote = {
  ...READY_TO_BIND,
  status: 'BOUND',
  policy: { id: POLICY_ID, number: 'POL-2027-000001', boundAt: '2027-01-11T12:45:00Z', boundBy: 'agent' },
  _links: {
    self: { href: QUOTE_SELF },
    party: READY_TO_BIND._links.party,
    history: READY_TO_BIND._links.history,
    revisions: READY_TO_BIND._links.revisions,
    policy: { href: SELF },
  },
};

/** Contrat AUTO-PART-GN 0.1 en vigueur, réglé en espèces, avec ses conditions particulières et sa quittance. */
export function policy(extra: Partial<Policy> = {}): Policy {
  return {
    id: POLICY_ID,
    number: 'POL-2027-000001',
    status: 'IN_FORCE',
    quote: { id: READY_TO_BIND.id, reference: READY_TO_BIND.reference },
    party: { id: DIALLO.id, displayName: 'Mamadou DIALLO' },
    product: { code: 'AUTO-PART-GN', name: 'Auto Particulier Guinée', version: '0.1' },
    plan: 'TIERS',
    options: [],
    inputs: {},
    startsAt: '2027-01-15T00:00:00Z',
    term: 1,
    termStartsOn: '2027-01-15',
    endsOn: '2028-01-14',
    termMonths: 12,
    total: gnf('162000'),
    premium: {
      netPremium: gnf('135000'),
      policyFee: gnf('2000'),
      taxes: gnf('24660'),
      rounding: gnf('340'),
      total: gnf('162000'),
    },
    issuedAt: '2027-01-11T12:45:00Z',
    issuedBy: 'agent',
    invoices: [
      {
        id: '0194e5f6-0000-7000-8000-0000000000c1',
        number: 'QUI-2027-000001',
        kind: 'PREMIUM',
        instalment: 1,
        instalments: 1,
        dueDate: '2027-01-15',
        status: 'PAID',
        overdue: false,
        netPremium: gnf('135000'),
        policyFee: gnf('2000'),
        taxes: gnf('24660'),
        rounding: gnf('340'),
        total: gnf('162000'),
        paymentReference: 'PAI-9H3N2RW5VC',
        paymentMethod: 'CASH',
        paidAt: '2027-01-11T12:40:00Z',
        issuedAt: '2027-01-11T12:45:00Z',
        version: 1,
        _links: {
          self: { href: `${SELF}/invoices/0194e5f6-0000-7000-8000-0000000000c1` },
          policy: { href: SELF },
        },
      },
    ],
    documents: [
      {
        id: SCHEDULE_ID,
        kind: 'POLICY_SCHEDULE',
        fileName: 'POL-2027-000001-conditions-particulieres.pdf',
        mediaType: 'application/pdf',
        size: 48211,
        sha256: 'a'.repeat(64),
        createdAt: '2027-01-11T12:45:00Z',
        _links: { download: { href: `${SELF}/documents/${SCHEDULE_ID}` } },
      },
      {
        id: RECEIPT_ID,
        kind: 'INVOICE',
        fileName: 'QUI-2027-000001-quittance.pdf',
        mediaType: 'application/pdf',
        size: 20480,
        sha256: 'b'.repeat(64),
        createdAt: '2027-01-11T12:45:00Z',
        _links: { download: { href: `${SELF}/documents/${RECEIPT_ID}` } },
      },
      {
        id: ATTESTATION_DOCUMENT_ID,
        kind: 'ATTESTATION',
        fileName: 'ATT-2027-000001-attestation-assurance.pdf',
        mediaType: 'application/pdf',
        size: 30720,
        sha256: 'c'.repeat(64),
        createdAt: '2027-01-11T12:45:00Z',
        _links: { download: { href: `${SELF}/documents/${ATTESTATION_DOCUMENT_ID}` } },
      },
    ],
    version: 0,
    _links: { self: { href: SELF }, quote: { href: QUOTE_SELF }, party: { href: `/api/v1/parties/${DIALLO.id}` } },
    ...extra,
  };
}

export const ENDORSEMENT_ID = '0194e5f6-0000-7000-8000-0000000000b4';

/** Gabarits HAL-FORMS des actions de gestion nommées, tels que le serveur les donne à l'agent. */
export function templates(
  ...names: (
    | 'endorsePolicy'
    | 'simulateCancellation'
    | 'cancel'
    | 'suspend'
    | 'reinstate'
    | 'simulateAnnulment'
    | 'annul'
    | 'issueDuplicate'
    | 'preparePolicyRenewal'
    | 'declinePolicyRenewal'
  )[]
): NonNullable<Policy['_templates']> {
  const date = { name: 'effectiveOn', required: true, type: 'date' };
  const reason = { name: 'reason', required: true, type: 'text' };
  const note = { name: 'note', required: false, type: 'textarea', maxLength: 500 };
  const all: NonNullable<Policy['_templates']> = {
    endorsePolicy: {
      method: 'POST',
      target: `${SELF}/endorsements`,
      title: 'Modifier le contrat',
      properties: [date, reason, { name: 'plan', required: false, type: 'text' }, note],
    },
    simulateCancellation: { method: 'POST', target: `${SELF}/cancellation-simulations`, title: 'Simuler la résiliation', properties: [date, reason] },
    cancel: { method: 'POST', target: `${SELF}/cancellations`, title: 'Résilier le contrat', properties: [date, reason, note] },
    suspend: { method: 'POST', target: `${SELF}/suspensions`, title: 'Suspendre la garantie', properties: [date, reason, note] },
    reinstate: {
      method: 'POST',
      target: `${SELF}/reinstatements`,
      title: 'Remettre en vigueur',
      properties: [date, { name: 'extendTerm', required: false, type: 'checkbox' }],
    },
    simulateAnnulment: { method: 'POST', target: `${SELF}/annulment-simulations`, title: 'Simuler l’annulation', properties: [reason] },
    annul: { method: 'POST', target: `${SELF}/annulments`, title: 'Annuler le contrat', properties: [reason, note] },
    issueDuplicate: {
      method: 'POST',
      target: `${SELF}/duplicates`,
      title: 'Délivrer un duplicata',
      properties: [{ name: 'document', required: true, type: 'text' }, reason, note],
    },
    preparePolicyRenewal: { method: 'POST', target: `${SELF}/renewals`, title: 'Préparer le renouvellement', properties: [note] },
    declinePolicyRenewal: { method: 'POST', target: `${SELF}/non-renewal`, title: 'Ne pas renouveler', properties: [reason, note] },
  };
  return Object.fromEntries(names.map((name) => [name, all[name]!]));
}

/** Affaire nouvelle : première transaction du contrat, sans avenant. */
export const NEW_BUSINESS: PolicyTransaction = {
  id: '0194e5f6-0000-7000-8000-0000000000e1',
  sequence: 1,
  type: 'NEW_BUSINESS',
  effectiveOn: '2027-01-15',
  recordedAt: '2027-01-11T12:45:00Z',
  recordedBy: 'agent',
  endsOn: '2028-01-14',
  _links: {},
};

/** Résiliation pour vente du véhicule au 11 avril 2027, avec sa ristourne et son avenant n° 2. */
export const CANCELLATION: PolicyTransaction = {
  id: '0194e5f6-0000-7000-8000-0000000000e2',
  sequence: 2,
  type: 'CANCELLATION',
  effectiveOn: '2027-04-11',
  recordedAt: '2027-04-02T09:30:00Z',
  recordedBy: 'agent',
  reason: 'VEHICLE_SOLD',
  note: 'Vendu le 1er avril',
  refund: gnf('100635'),
  endsOn: '2028-01-14',
  _links: { endorsement: { href: `${SELF}/documents/${ENDORSEMENT_ID}` } },
};

/** Annulation pour erreur d'émission, depuis le début du contrat, avec le remboursement de la prime TTC. */
export const ANNULMENT: PolicyTransaction = {
  id: '0194e5f6-0000-7000-8000-0000000000e3',
  sequence: 2,
  type: 'ANNULMENT',
  effectiveOn: '2027-01-15',
  recordedAt: '2027-01-12T10:00:00Z',
  recordedBy: 'agent',
  reason: 'ISSUANCE_ERROR',
  refund: gnf('162000'),
  endsOn: '2028-01-14',
  _links: { endorsement: { href: `${SELF}/documents/${ENDORSEMENT_ID}` } },
};

export const DUPLICATE_ID = '0194e5f6-0000-7000-8000-0000000000b5';

/** Duplicata de l'attestation perdue, délivré le 2 février 2027. */
export const DUPLICATE: PolicyTransaction = {
  id: '0194e5f6-0000-7000-8000-0000000000e4',
  sequence: 2,
  type: 'DUPLICATE',
  effectiveOn: '2027-02-02',
  recordedAt: '2027-02-02T09:14:00Z',
  recordedBy: 'agent',
  reason: 'LOST',
  duplicateOf: 'ATTESTATION',
  endsOn: '2028-01-14',
  _links: { document: { href: `${SELF}/documents/${DUPLICATE_ID}` } },
};

/** Annulation simulée pour erreur d'émission : toute la prime TTC remboursée. */
export const ANNULMENT_SIMULATION: PolicyAnnulmentSimulation = {
  reason: 'ISSUANCE_ERROR',
  refund: gnf('162000'),
  attestationRevokedAt: '2027-01-12T10:00:00Z',
  statusAfter: 'VOID',
  cancelledInvoices: 0,
};

/** Page de transactions du contrat. */
export function transactions(...items: PolicyTransaction[]): PolicyTransactionPage {
  return { items, nextCursor: null, _links: { self: { href: `${SELF}/transactions` } } };
}

/** Résiliation simulée au 11 avril 2027 pour vente du véhicule. */
export const SIMULATION: PolicyCancellationSimulation = {
  effectiveOn: '2027-04-11',
  reason: 'VEHICLE_SOLD',
  refund: gnf('100635'),
  unexpiredDays: 279,
  termDays: 365,
  attestationRevokedFrom: '2027-04-11T00:00:00Z',
  statusAfter: 'CANCELLED',
  cancelledInvoices: 0,
};

/** Résumé d'un contrat dans une liste ; le n-ième contrat change de numéro et d'identifiant. */
export function policySummary(n = 1): PolicySummary {
  const full = policy();
  const id = n === 1 ? POLICY_ID : `0194e5f6-0000-7000-8000-${String(n).padStart(12, '0')}`;
  return {
    id,
    number: `POL-2027-${String(n).padStart(6, '0')}`,
    status: full.status,
    quote: full.quote,
    party: full.party,
    product: full.product,
    plan: full.plan,
    startsAt: full.startsAt,
    endsOn: full.endsOn,
    total: full.total,
    issuedAt: full.issuedAt,
    issuedBy: full.issuedBy,
    _links: { self: { href: `/api/v1/policies/${id}` } },
  };
}

export function policyPage(items: PolicySummary[], nextCursor: string | null = null): PolicyPage {
  return { items, nextCursor, _links: { self: { href: '/api/v1/policies' } } };
}

const ATTESTATION_SELF = `/api/v1/attestations/${ATTESTATION_ID}`;
export const VERIFICATION_URL = `http://localhost:8080/verify/attestations/${ATTESTATION_ID}?s=q3J9cT0pXnV2a1R4eWlQZw`;

/** Attestation du contrat, valide ; avec {@code revocable}, le lien d'annulation que reçoit l'administrateur. */
export function attestation(extra: Partial<Attestation> = {}, revocable = false): Attestation {
  return {
    id: ATTESTATION_ID,
    number: 'ATT-2027-000001',
    status: 'VALID',
    policy: { id: POLICY_ID, number: 'POL-2027-000001' },
    holder: 'Mamadou DIALLO',
    plate: 'RC-4521-AB',
    product: 'Auto Particulier Guinée',
    startsAt: '2027-01-15T00:00:00Z',
    endsOn: '2028-01-14',
    insurer: 'SkyRocket Guinée',
    issuedAt: '2027-01-11T12:45:00Z',
    issuedBy: 'agent',
    verificationUrl: VERIFICATION_URL,
    version: 0,
    _links: {
      self: { href: ATTESTATION_SELF },
      policy: { href: SELF },
      verification: { href: VERIFICATION_URL },
      ...(revocable ? { revoke: { href: `${ATTESTATION_SELF}/revocation` } } : {}),
    },
    ...extra,
  };
}

/** Attestation annulée par l'administrateur, avec son motif. */
export function revokedAttestation(): Attestation {
  return attestation({
    status: 'REVOKED',
    revokedAt: '2027-01-12T08:30:00Z',
    revokedBy: 'adm',
    revocationReason: 'Émise sur le mauvais véhicule',
    version: 1,
  });
}

/** Quittances du contrat trimestriel : identifiants et PDF de l'échéance 1. */
export const INVOICE_IDS = [1, 2, 3, 4, 5].map((n) => `0194e5f6-0000-7000-8000-0000000000c${n}`);
export const INSTALMENT_RECEIPT_ID = '0194e5f6-0000-7000-8000-0000000000b6';
export const INSTALMENT_2_RECEIPT_ID = '0194e5f6-0000-7000-8000-0000000000b7';

/** Quittance n du contrat : une échéance trimestrielle de 40 500 FG, émise sauf `extra`. */
export function invoice(n: number, extra: Partial<PolicyInvoice> = {}): PolicyInvoice {
  const id = INVOICE_IDS[n - 1] ?? INVOICE_IDS[0]!;
  return {
    id,
    number: `QUI-2027-00000${n}`,
    kind: 'PREMIUM',
    instalment: n,
    instalments: 4,
    dueDate: ['2027-01-15', '2027-04-15', '2027-07-15', '2027-10-15'][n - 1] ?? '2027-01-15',
    status: 'ISSUED',
    overdue: false,
    netPremium: gnf('33750'),
    policyFee: gnf(n === 1 ? '2000' : '0'),
    taxes: gnf('6075'),
    rounding: gnf('175'),
    total: gnf('40500'),
    issuedAt: '2027-01-11T12:45:00Z',
    version: 0,
    _links: { self: { href: `${SELF}/invoices/${id}` }, policy: { href: SELF } },
    ...extra,
  };
}

/** Échéance payée en espèces, avec son PDF. */
export function paidInvoice(n: number, documentId: string, extra: Partial<PolicyInvoice> = {}): PolicyInvoice {
  const base = invoice(n);
  return {
    ...base,
    status: 'PAID',
    paymentReference: 'PAI-9H3N2RW5VC',
    paymentMethod: 'CASH',
    paidAt: '2027-01-11T12:40:00Z',
    version: 1,
    _links: { ...base._links, document: { href: `${SELF}/documents/${documentId}` } },
    ...extra,
  };
}

/** Quittance de remboursement à émettre après l'annulation du contrat. */
export const REFUND_INVOICE: PolicyInvoice = (() => {
  const { instalment: _instalment, instalments: _instalments, ...base } = invoice(5);
  return { ...base, kind: 'REFUND', dueDate: '2027-01-18', refundOf: 'ANNULMENT' };
})();

/** Contrat trimestriel : échéance 1 payée, 2 à payer, 3 en retard, 4 annulée, et un remboursement à faire. */
export function quarterly(extra: Partial<Policy> = {}): Policy {
  const base = policy();
  return policy({
    invoices: [
      paidInvoice(1, INSTALMENT_RECEIPT_ID),
      invoice(2),
      invoice(3, { overdue: true }),
      invoice(4, { status: 'CANCELLED', cancelledAt: '2027-01-18T15:30:00Z', cancelReason: 'ISSUANCE_ERROR' }),
      REFUND_INVOICE,
    ],
    documents: [
      ...base.documents,
      {
        id: INSTALMENT_RECEIPT_ID,
        kind: 'INSTALMENT_RECEIPT',
        fileName: 'QUI-2027-000001-quittance.pdf',
        mediaType: 'application/pdf',
        size: 20480,
        sha256: 'd'.repeat(64),
        createdAt: '2027-01-11T12:45:00Z',
        _links: { download: { href: `${SELF}/documents/${INSTALMENT_RECEIPT_ID}` } },
      },
    ],
    ...extra,
  });
}

/** Lecture seule de l'échéance 2 : proposition (espèces sur le compte bancaire) et gabarit requestPayment. */
export function invoiceDetail(item: PolicyInvoice, extra: Partial<PolicyInvoice> = {}): PolicyInvoice {
  return { payments: [], ...item, ...extra };
}

export const INSTALMENT_2_PROPOSAL: NonNullable<PolicyInvoice['proposal']> = {
  amount: gnf('40500'),
  instalment: 2,
  instalments: 4,
  payerPhone: '+224622123456',
  methods: [{ method: 'CASH', merchant: { holderKind: 'DISTRIBUTOR', holderName: 'SkyRocket Insurance', accountCode: 'GN-ECOBANK-0001' } }],
};

/** Prime complémentaire d'un passage de 7 à 9 CV au 15 avril 2027 : 189 000 FG par an au lieu de 162 000. */
export const ENDORSEMENT_SIMULATION: PolicyEndorsementSimulation = {
  effectiveOn: '2027-04-15',
  reason: 'RISK_CHANGE',
  changes: [{ question: 'puissanceFiscale', label: 'Puissance fiscale (CV)', before: 7, after: 9 }],
  planBefore: 'TIERS',
  planAfter: 'TIERS',
  optionsBefore: [],
  optionsAfter: [],
  annualPremiumBefore: gnf('162000'),
  annualPremiumAfter: gnf('189000'),
  premiumChange: {
    netPremium: gnf('17150'),
    policyFee: gnf('0'),
    taxes: gnf('3087'),
    rounding: gnf('13'),
    total: gnf('20250'),
  },
  warnings: [],
  newAttestation: false,
};

/** Ristourne d'un passage de Tiers Plus à Tiers au 15 avril 2027 : 142 000 FG par an au lieu de 162 000. */
export const DOWNGRADE_SIMULATION: PolicyEndorsementSimulation = {
  ...ENDORSEMENT_SIMULATION,
  reason: 'PLAN_CHANGE',
  changes: [],
  planBefore: 'TIERS_PLUS',
  planAfter: 'TIERS',
  annualPremiumAfter: gnf('142000'),
  premiumChange: {
    netPremium: gnf('-12700'),
    policyFee: gnf('0'),
    taxes: gnf('-2286'),
    rounding: gnf('-14'),
    total: gnf('-15000'),
  },
};

export const ENDORSEMENT_INVOICE_ID = '0194e5f6-0000-7000-8000-0000000000c6';

/** Avenant n°2 enregistré : la puissance passe de 7 à 9 CV, avec sa prime complémentaire. */
export const ENDORSEMENT_DETAIL: PolicyEndorsement = {
  reason: 'RISK_CHANGE',
  changes: ENDORSEMENT_SIMULATION.changes,
  planBefore: 'TIERS',
  planAfter: 'TIERS',
  optionsBefore: [],
  optionsAfter: [],
  annualPremiumBefore: gnf('162000'),
  annualPremiumAfter: gnf('189000'),
  premiumChange: ENDORSEMENT_SIMULATION.premiumChange,
  invoice: { href: `${SELF}/invoices/${ENDORSEMENT_INVOICE_ID}` },
};

/** Transaction de l'avenant n°2, avec son PDF. */
export const ENDORSEMENT: PolicyTransaction = {
  id: '0194e5f6-0000-7000-8000-0000000000e5',
  sequence: 2,
  type: 'ENDORSEMENT',
  effectiveOn: '2027-04-15',
  recordedAt: '2027-04-10T10:00:00Z',
  recordedBy: 'agent',
  reason: 'RISK_CHANGE',
  note: 'Nouveau moteur',
  endorsement: ENDORSEMENT_DETAIL,
  endsOn: '2028-01-14',
  _links: { endorsement: { href: `${SELF}/documents/${ENDORSEMENT_ID}` } },
};

/** Prime complémentaire de l'avenant n°2, à payer. */
export const ENDORSEMENT_INVOICE: PolicyInvoice = (() => {
  const { instalment: _instalment, instalments: _instalments, ...base } = invoice(1);
  return {
    ...base,
    id: ENDORSEMENT_INVOICE_ID,
    number: 'QUI-2027-000006',
    endorsement: 2,
    dueDate: '2027-04-15',
    netPremium: gnf('17150'),
    policyFee: gnf('0'),
    taxes: gnf('3087'),
    rounding: gnf('13'),
    total: gnf('20250'),
    _links: { self: { href: `${SELF}/invoices/${ENDORSEMENT_INVOICE_ID}` }, policy: { href: SELF } },
  };
})();

/** Ristourne d'un avenant n°3, à rembourser. */
export const ENDORSEMENT_REFUND: PolicyInvoice = (() => {
  const { instalment: _instalment, instalments: _instalments, ...base } = invoice(5);
  return {
    ...base,
    number: 'QUI-2027-000007',
    kind: 'REFUND',
    endorsement: 3,
    dueDate: '2027-05-02',
    refundOf: 'ENDORSEMENT',
    total: gnf('8000'),
  };
})();

export const RENEWAL_ID = '0194e5f6-0000-7000-8000-0000000000d1';
export const RENEWAL_INVOICE_ID = '0194e5f6-0000-7000-8000-0000000000c7';

/** Prime TTC du terme proposé, avec sa remise de 10 % : 145 800 FG. */
const RENEWAL_PREMIUM = {
  netPremium: gnf('121500'),
  policyFee: gnf('2000'),
  taxes: gnf('22230'),
  rounding: gnf('70'),
  total: gnf('145800'),
};

/** Renouvellement simulé du contrat annuel : terme 2 du 15/01/2028 au 14/01/2029, remise portée à 10 %. */
export const RENEWAL_SIMULATION: PolicyRenewalSimulation = {
  term: 2,
  mode: 'TACIT',
  startsOn: '2028-01-15',
  endsOn: '2029-01-14',
  versionBefore: '0.1',
  versionAfter: '0.1',
  premiumBefore: gnf('162000'),
  premiumAfter: gnf('145800'),
  premium: RENEWAL_PREMIUM,
  changes: [{ question: 'remise', label: 'Remise commerciale (%)', before: -5, after: -10 }],
  warnings: [],
};

/** Proposition de renouvellement du terme 2, ouverte. */
export const RENEWAL: PolicyRenewal = {
  id: RENEWAL_ID,
  term: 2,
  state: 'PROPOSED',
  mode: 'TACIT',
  startsOn: '2028-01-15',
  endsOn: '2029-01-14',
  versionNumber: '0.1',
  plan: 'TIERS',
  options: [],
  changes: RENEWAL_SIMULATION.changes,
  total: gnf('145800'),
  premium: RENEWAL_PREMIUM,
  preparedAt: '2027-12-20T09:00:00Z',
  preparedBy: 'agent',
  _links: { self: { href: `${SELF}/renewal` }, policy: { href: SELF } },
};

/** Échéance unique du terme 2, émise avec la proposition. */
export const RENEWAL_INVOICE: PolicyInvoice = {
  ...invoice(1),
  id: RENEWAL_INVOICE_ID,
  number: 'QUI-2027-000007',
  instalment: 1,
  instalments: 1,
  term: 2,
  dueDate: '2028-01-15',
  netPremium: RENEWAL_PREMIUM.netPremium,
  policyFee: RENEWAL_PREMIUM.policyFee,
  taxes: RENEWAL_PREMIUM.taxes,
  rounding: RENEWAL_PREMIUM.rounding,
  total: RENEWAL_PREMIUM.total,
  issuedAt: '2027-12-20T09:00:00Z',
  _links: { self: { href: `${SELF}/invoices/${RENEWAL_INVOICE_ID}` }, policy: { href: SELF } },
};

/** Contrat du portefeuille à renouveler : n jours restants, prime TTC, proposition éventuelle. */
export function renewalCandidate(
  n: number,
  daysLeft: number,
  total: string,
  renewal?: RenewalSummary['renewal'],
): RenewalSummary {
  const id = `0194e5f6-0000-7000-8000-00000000010${n}`;
  return {
    id,
    number: `POL-2027-00000${n}`,
    status: 'IN_FORCE',
    party: { id: DIALLO.id, displayName: `Client ${n}` },
    product: { code: 'AUTO-PART-GN', name: 'Auto Particulier Guinée', version: '0.1' },
    plan: 'TIERS',
    term: 1,
    termStartsOn: '2027-01-15',
    endsOn: '2028-01-14',
    daysLeft,
    total: gnf(total),
    ...(renewal ? { renewal } : {}),
    _links: {
      self: { href: `/api/v1/policies/${id}` },
      ...(renewal ? { renewal: { href: `/api/v1/policies/${id}/renewal` } } : {}),
    },
  };
}

/** Page du portefeuille à renouveler. */
export function renewalPage(items: RenewalSummary[], nextCursor: string | null = null): RenewalPage {
  return { items, nextCursor, _links: { self: { href: '/api/v1/renewals' } } };
}

/**
 * Échéance n du portefeuille des impayés : quittance 2/4 du contrat n, payable le 15 avril 2027, en retard de
 * `daysOverdue` jours, à l'étape `stage`, avec sa prochaine étape éventuelle.
 */
export function receivable(
  n: number,
  daysOverdue: number,
  stage: Receivable['stage'],
  next?: { step: NonNullable<Receivable['nextStep']>; on: string },
): Receivable {
  const policyId = `0194e5f6-0000-7000-8000-00000000020${n}`;
  const invoiceId = `0194e5f6-0000-7000-8000-00000000030${n}`;
  return {
    invoice: { id: invoiceId, number: `QUI-2027-00010${n}`, instalment: 2, instalments: 4 },
    policy: { id: policyId, number: `POL-2027-00010${n}`, status: stage === 'SUSPENDED' ? 'SUSPENDED' : 'IN_FORCE' },
    party: { id: DIALLO.id, displayName: `Client ${n}` },
    dueDate: '2027-04-15',
    daysOverdue,
    total: gnf('40500'),
    stage,
    ...(next ? { nextStep: next.step, nextStepOn: next.on } : {}),
    _links: {
      self: { href: `/api/v1/policies/${policyId}/invoices/${invoiceId}` },
      policy: { href: `/api/v1/policies/${policyId}` },
    },
  };
}

/** Page du portefeuille des impayés. */
export function receivablePage(items: Receivable[], nextCursor: string | null = null): ReceivablePage {
  return { items, nextCursor, _links: { self: { href: '/api/v1/receivables' } } };
}

/** Agence générale Kaloum, intermédiaire des lignes de commission de test. */
export const KALOUM = { code: 'AG-KALOUM', name: 'Agence générale Kaloum' };

/**
 * Ligne de commission n du contrat POLICY_ID : quittance QUI-2027-00000n, assiette 33 750 GNF au taux de 12 %,
 * commission 4 050 GNF acquise à l'encaissement le 11 janvier 2027 par l'Agence générale Kaloum.
 */
export function commissionLine(n: number, extra: Partial<CommissionLine> = {}): CommissionLine {
  return {
    id: `0194e5f6-0000-7000-8000-0000000000d${n}`,
    policy: { id: POLICY_ID, number: 'POL-2027-000001' },
    invoice: { id: INVOICE_IDS[n - 1] ?? `0194e5f6-0000-7000-8000-0000000000c${n}`, number: `QUI-2027-00000${n}` },
    intermediary: KALOUM,
    channel: 'GENERAL_AGENT',
    base: gnf('33750'),
    rate: '12.0000',
    amount: gnf('4050'),
    status: 'ACQUIRED',
    acquisition: 'COLLECTION',
    acquiredOn: '2027-01-11',
    ...extra,
  };
}

/** Ligne de commission n en attente de l'encaissement de sa quittance, sans date d'acquisition. */
export function pendingCommissionLine(n: number): CommissionLine {
  const line = commissionLine(n, { status: 'PENDING' });
  delete line.acquiredOn;
  return line;
}

/** Reprise de la ligne 1 sur la quittance de remboursement n° 5 : assiette et commission négatives, le 28 janvier. */
export function commissionReversal(): CommissionLine {
  return commissionLine(5, {
    base: gnf('-24870'),
    amount: gnf('-2984'),
    acquiredOn: '2027-01-28',
    reverses: commissionLine(1).id,
  });
}

/** Commissions du contrat POLICY_ID visibles de l'appelant. */
export function policyCommissions(items: CommissionLine[] = []): PolicyCommissions {
  return { items, _links: { self: { href: `${SELF}/commissions` } } };
}

/** Bordereau du mois `period` de l'organisation `organization` (Kaloum par défaut), total calculé des lignes. */
export function commissionStatement(
  lines: CommissionLine[],
  period = '2027-01',
  organization: CommissionStatement['organization'] = { ...KALOUM, kind: 'GENERAL_AGENT' },
): CommissionStatement {
  const total = lines.reduce((sum, line) => sum + Number(line.amount.amount), 0);
  return {
    organization,
    period,
    lines,
    totals: lines.length === 0 ? [] : [gnf(String(total))],
    _links: { self: { href: `/api/v1/commission-statements?period=${period}&organization=${organization.code}` } },
  };
}

/** Organisation du locataire, rattachée au siège. */
export function organization(code: string, name: string, kind: Organization['kind']): Organization {
  return {
    code,
    name,
    kind,
    legalEntity: 'SKYROCKET-GN',
    ...(kind === 'HEAD_OFFICE' ? {} : { parent: 'SIEGE' }),
    status: 'ACTIVE',
    depth: kind === 'HEAD_OFFICE' ? 0 : 1,
    version: 0,
    _links: { self: { href: `/api/v1/organizations/${code}` } },
  };
}

/** Page d'organisations. */
export function organizationPage(items: Organization[]): OrganizationPage {
  return { items, nextCursor: null, _links: { self: { href: '/api/v1/organizations' } } };
}
