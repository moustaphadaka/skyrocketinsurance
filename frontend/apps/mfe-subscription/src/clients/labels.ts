import type { KycLevel, MatchReason } from '@skyrocket/api-client';
import type { StatusTone } from '@skyrocket/design-system';
import type { TFunction } from 'i18next';

/** Raisons d'une correspondance, dans l'ordre du contrat : « nom approché, nom qui se prononce pareil ». */
export function reasonsText(t: TFunction, reasons: readonly MatchReason[]): string {
  return reasons.map((reason) => t(`subscription.reasons.${reason}`)).join(', ');
}

/** Couleur du niveau de KYC. */
export function kycTone(level: KycLevel): StatusTone {
  switch (level) {
    case 'VERIFIED':
    case 'IDENTIFIED':
      return 'success';
    case 'BASIC':
      return 'info';
    default:
      return 'warning';
  }
}
