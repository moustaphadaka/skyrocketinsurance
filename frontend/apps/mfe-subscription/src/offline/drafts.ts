import type { Vault } from '@skyrocket/offline';
import type { QuoteDraft } from '../quotes/quote-form-state';

/** En attente d'envoi ; à corriger (refusé par le serveur) ; envoi partiel (devis créé, pièces à envoyer). */
export type DraftStatus = 'PENDING' | 'INVALID' | 'PARTIAL';

/** Devis saisi sans réseau, gardé chiffré sur l'appareil jusqu'à son envoi. */
export interface OfflineDraft {
  id: string;
  partyId: string;
  partyName: string;
  productName: string;
  draft: QuoteDraft;
  /** Date ISO de l'enregistrement sur l'appareil, envoyée au serveur comme capturedOfflineAt. */
  capturedAt: string;
  status: DraftStatus;
  /** Erreurs du serveur à corriger, par pointeur JSON. */
  errors: Record<string, string>;
  /** Devis créé, quand l'envoi est partiel. */
  quoteId?: string;
  quoteNumber?: string;
}

export const DRAFT_KIND = 'draft';

export function newDraft(fields: Pick<OfflineDraft, 'partyId' | 'partyName' | 'productName' | 'draft'>): OfflineDraft {
  return {
    id: crypto.randomUUID(),
    ...fields,
    capturedAt: new Date().toISOString(),
    status: 'PENDING',
    errors: {},
  };
}

export function saveDraft(vault: Vault, draft: OfflineDraft): Promise<void> {
  return vault.put(DRAFT_KIND, draft.id, draft);
}

export function getDraft(vault: Vault, id: string): Promise<OfflineDraft | undefined> {
  return vault.get<OfflineDraft>(DRAFT_KIND, id);
}

export async function listDrafts(vault: Vault): Promise<OfflineDraft[]> {
  return (await vault.list<OfflineDraft>(DRAFT_KIND)).map(({ value }) => value);
}

export function removeDraft(vault: Vault, id: string): Promise<void> {
  return vault.remove(DRAFT_KIND, id);
}
