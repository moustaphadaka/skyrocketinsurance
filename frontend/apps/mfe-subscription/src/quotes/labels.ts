import type { PolicyInvoice, PolicyStatus, ProductOffer, QuoteStatus } from '@skyrocket/api-client';
import type { StatusTone } from '@skyrocket/design-system';

/** Couleur de l'état d'un devis. */
export function quoteTone(status: QuoteStatus): StatusTone {
  switch (status) {
    case 'ISSUED':
    case 'ACCEPTED':
    case 'READY_TO_BIND':
    case 'BOUND':
      return 'success';
    case 'PRICED':
    case 'TRANSFERRED':
      return 'info';
    case 'EXPIRED':
    case 'REFERRED':
      return 'warning';
    case 'CANCELLED':
    case 'DECLINED':
      return 'danger';
    default:
      return 'neutral';
  }
}

/** Nom d'une formule de l'offre, sinon son code. */
export function planName(offer: ProductOffer | undefined, plan: string): string {
  return offer?.plans.find((candidate) => candidate.code === plan)?.name ?? plan;
}

/** Nom d'une garantie de l'offre, sinon son code. */
export function coverageName(offer: ProductOffer | undefined, code: string): string {
  for (const plan of offer?.plans ?? []) {
    const coverage = plan.coverages.find((candidate) => candidate.code === code);
    if (coverage) {
      return coverage.name;
    }
  }
  return code;
}

/** Libellé d'une variable de l'offre, sinon son code. */
export function variableLabel(offer: ProductOffer | undefined, code: string): string {
  return offer?.variables.find((variable) => variable.code === code)?.label ?? code;
}

/** Taux décimal (« 0.12 ») en pourcentage (« 12 % »). */
export function formatRate(rate: string, locale: string): string {
  return new Intl.NumberFormat(locale, { style: 'percent', maximumFractionDigits: 6 }).format(rate as `${number}`);
}

/** Identifiant d'un devis au bout de son lien (« /api/v1/quotes/{id} »). */
export function quoteIdOf(href: string): string {
  return href.split('/').filter(Boolean).pop() ?? '';
}

/** Couleur de l'état d'un contrat : en vigueur, ou expiré passé son dernier jour couvert. */
export function policyTone(status: PolicyStatus): StatusTone {
  switch (status) {
    case 'IN_FORCE':
      return 'success';
    case 'SUSPENDED':
      return 'warning';
    case 'CANCELLED':
    case 'VOID':
      return 'danger';
    default:
      return 'neutral';
  }
}

/** Couleur d'une quittance : réglée, annulée, en retard, ou à payer ou à rembourser. */
export function invoiceTone(invoice: Pick<PolicyInvoice, 'status' | 'overdue'>): StatusTone {
  switch (invoice.status) {
    case 'PAID':
    case 'REFUNDED':
      return 'success';
    case 'CANCELLED':
      return 'neutral';
    default:
      return invoice.overdue ? 'danger' : 'warning';
  }
}

/**
 * Objet d'une quittance, en clé sous « subscription.policy.invoice » et ses paramètres : prime complémentaire ou
 * ristourne d'un avenant (par son numéro), remboursement, échéance « k sur n » d'un terme renouvelé, sinon échéance
 * « k sur n ».
 */
export function invoiceSubject(
  invoice: Pick<PolicyInvoice, 'kind' | 'endorsement' | 'instalment' | 'instalments' | 'term'>,
): [key: string, params: Record<string, number | undefined>] {
  const refund = invoice.kind === 'REFUND';
  if (invoice.endorsement !== undefined) {
    return [refund ? 'endorsementRefund' : 'endorsementPremium', { endorsement: invoice.endorsement }];
  }
  if (refund) {
    return ['refundKind', {}];
  }
  const renewed = invoice.term !== undefined && invoice.term > 1;
  return [renewed ? 'renewalInstalmentOf' : 'instalmentOf', { instalment: invoice.instalment, instalments: invoice.instalments }];
}
