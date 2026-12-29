import type { DocumentType, QuoteInput } from '@skyrocket/api-client';
import type { Vault } from '@skyrocket/offline';
import type { QuoteDraft } from '../quotes/quote-form-state';

/** Pièce capturée sur l'appareil ; ses octets sont gardés chiffrés à part, sous le même identifiant. */
export interface OfflinePiece {
  id: string;
  type: DocumentType;
  fileName: string;
  mimeType: string;
  size: number;
  /** Motif du refus par le serveur : la pièce reste sur l'appareil, à reprendre ou à retirer. */
  error?: string;
}

/** En attente d'envoi ; à corriger (refusé par le serveur) ; envoi partiel (devis créé, pièces à envoyer). */
export type DraftStatus = 'PENDING' | 'INVALID' | 'PARTIAL';

/** Devis saisi sans réseau, gardé chiffré sur l'appareil jusqu'à son envoi. */
export interface OfflineDraft {
  id: string;
  partyId: string;
  partyName: string;
  productName: string;
  draft: QuoteDraft;
  /** Saisie contrôlée sur l'appareil, envoyée telle quelle à la création du devis. */
  input: QuoteInput;
  /** Date ISO de l'enregistrement sur l'appareil, envoyée au serveur comme capturedOfflineAt. */
  capturedAt: string;
  status: DraftStatus;
  /** Erreurs du serveur à corriger, par pointeur JSON. */
  errors: Record<string, string>;
  /** Pièces capturées, envoyées après la création du devis. */
  pieces: OfflinePiece[];
  /** Devis créé, quand l'envoi est partiel. */
  quoteId?: string;
  quoteNumber?: string;
}

export const DRAFT_KIND = 'draft';

export function newDraft(
  fields: Pick<OfflineDraft, 'partyId' | 'partyName' | 'productName' | 'draft' | 'input'>,
): OfflineDraft {
  return {
    id: crypto.randomUUID(),
    ...fields,
    capturedAt: new Date().toISOString(),
    status: 'PENDING',
    errors: {},
    pieces: [],
  };
}

/** Reprise d'un brouillon : même identifiant et mêmes pièces, saisie et date mises à jour, erreurs du serveur effacées. */
export function resumeDraft(
  draft: OfflineDraft,
  fields: Partial<Pick<OfflineDraft, 'partyId' | 'partyName' | 'productName' | 'draft' | 'input'>>,
  now: Date = new Date(),
): OfflineDraft {
  return { ...draft, ...fields, capturedAt: now.toISOString(), status: 'PENDING', errors: {} };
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

/** Retire le brouillon et les octets de ses pièces. */
export async function removeDraft(vault: Vault, id: string): Promise<void> {
  const draft = await getDraft(vault, id).catch(() => undefined);
  for (const piece of draft?.pieces ?? []) {
    await vault.removeBlob(piece.id);
  }
  await vault.remove(DRAFT_KIND, id);
}

/** Garde les octets de la pièce, puis l'ajoute au brouillon relu au coffre. */
export async function addPiece(vault: Vault, draftId: string, piece: OfflinePiece, content: Blob): Promise<OfflineDraft> {
  await vault.putBlob(piece.id, content);
  const draft = await getDraft(vault, draftId);
  if (!draft) {
    await vault.removeBlob(piece.id);
    throw new Error('Brouillon introuvable sur cet appareil.');
  }
  const saved = { ...draft, pieces: [...draft.pieces, piece] };
  await saveDraft(vault, saved);
  return saved;
}

export async function removePiece(vault: Vault, draftId: string, pieceId: string): Promise<OfflineDraft | undefined> {
  const draft = await getDraft(vault, draftId);
  if (!draft) {
    return undefined;
  }
  const saved = { ...draft, pieces: draft.pieces.filter((piece) => piece.id !== pieceId) };
  await saveDraft(vault, saved);
  await vault.removeBlob(pieceId);
  return saved;
}
