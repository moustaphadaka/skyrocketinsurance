import { ApiProblemError, type ApiClient } from '@skyrocket/api-client';
import type { Vault } from '@skyrocket/offline';
import { DRAFT_KIND, getDraft, listDrafts, saveDraft, type OfflineDraft } from './drafts';
import { isNetworkFailure } from './offline-cache';

/** Devis créé à partir d'un brouillon de l'appareil, gardé 7 jours pour la page Brouillons. */
export interface SentQuote {
  draftId: string;
  quoteId: string;
  quoteNumber: string;
  partyName: string;
  sentAt: string;
}

export const SENT_KIND = 'sent';
const SENT_LIFETIME_MS = 7 * 24 * 60 * 60 * 1000;

export interface SyncReport {
  /** Brouillons devenus des devis, pièces comprises, pendant cet envoi. */
  sent: number;
  /** Brouillons qui attendent une correction de l'agent : saisie refusée, ou pièce refusée. */
  toCorrect: number;
  /** Brouillons qui attendent encore un envoi. */
  waiting: number;
  /** Envoi arrêté : session à rouvrir, ou réseau ou serveur indisponible. */
  stopped?: 'unauthorized' | 'unavailable';
}

type Outcome = 'sent' | 'refused' | 'unauthorized' | 'unavailable';

/** Il reste quelque chose à envoyer : le devis, ou une pièce qui n'a pas été refusée. */
export function hasWork(draft: OfflineDraft): boolean {
  return (
    draft.status === 'PENDING' ||
    (draft.status === 'PARTIAL' && (draft.pieces.length === 0 || draft.pieces.some((piece) => !piece.error)))
  );
}

/** L'agent doit corriger la saisie ou reprendre une pièce refusée. */
export function needsCorrection(draft: OfflineDraft): boolean {
  return (
    draft.status === 'INVALID' ||
    (draft.status === 'PARTIAL' && draft.pieces.length > 0 && draft.pieces.every((piece) => piece.error))
  );
}

function classify(error: unknown): Exclude<Outcome, 'sent'> {
  if (isNetworkFailure(error) || !(error instanceof ApiProblemError)) {
    return 'unavailable';
  }
  if (error.status === 401) {
    return 'unauthorized';
  }
  // À réessayer : panne, limite de débit, ou même envoi encore en cours (un autre onglet, par exemple).
  if (error.problem.retryable || error.status >= 500 || error.status === 429 || error.status === 408) {
    return 'unavailable';
  }
  return 'refused';
}

function reasonOf(error: unknown): string {
  return error instanceof ApiProblemError ? (error.problem.detail ?? error.problem.title) : String(error);
}

/** Erreurs du serveur par pointeur JSON ; celles sans champ sous la clé vide. */
function errorsOf(error: unknown): Record<string, string> {
  const errors: Record<string, string> = {};
  const listed = error instanceof ApiProblemError ? (error.problem.errors ?? []) : [];
  for (const { pointer, message } of listed) {
    const key = pointer ?? '';
    errors[key] = errors[key] ? `${errors[key]} ${message}` : message;
  }
  if (listed.length === 0) {
    errors[''] = reasonOf(error);
  }
  return errors;
}

/** Relit le brouillon au coffre et l'écrit modifié : une pièce ajoutée pendant l'envoi n'est pas perdue. */
async function update(
  vault: Vault,
  id: string,
  change: (draft: OfflineDraft) => OfflineDraft,
): Promise<OfflineDraft | undefined> {
  const current = await getDraft(vault, id);
  if (!current) {
    return undefined;
  }
  const changed = change(current);
  await saveDraft(vault, changed);
  return changed;
}

async function send(vault: Vault, api: ApiClient, draft: OfflineDraft, now: () => Date): Promise<Outcome> {
  let current: OfflineDraft | undefined = draft;
  if (!current.quoteId) {
    try {
      // Clé d'idempotence = brouillon et date de sa saisie : un envoi rejoué rend le même devis, et un brouillon corrigé
      // part sous une nouvelle clé (le serveur garde aussi ses refus, la même clé avec une autre saisie serait refusée).
      const { quote } = await api.createQuote(
        { ...current.input, capturedOfflineAt: current.capturedAt },
        `${current.id}/${current.capturedAt}`,
      );
      current = await update(vault, draft.id, (kept) => ({
        ...kept,
        quoteId: quote.id,
        quoteNumber: quote.number,
        status: 'PARTIAL',
        errors: {},
      }));
    } catch (error) {
      const outcome = classify(error);
      if (outcome === 'refused') {
        await update(vault, draft.id, (kept) => ({ ...kept, status: 'INVALID', errors: errorsOf(error) }));
      }
      return outcome;
    }
  }
  for (const piece of current?.pieces.filter((candidate) => !candidate.error) ?? []) {
    const content = await vault.getBlob(piece.id).catch(() => undefined);
    const quoteId = current!.quoteId!;
    if (content) {
      try {
        // Clé d'idempotence = identifiant de la pièce : une pièce renvoyée n'est déposée qu'une fois.
        await api.uploadQuoteDocument(quoteId, piece.type, content, piece.fileName, piece.id);
      } catch (error) {
        const outcome = classify(error);
        if (outcome !== 'refused') {
          return outcome;
        }
        current = await update(vault, draft.id, (kept) => ({
          ...kept,
          pieces: kept.pieces.map((candidate) =>
            candidate.id === piece.id ? { ...candidate, error: reasonOf(error) } : candidate,
          ),
        }));
        continue;
      }
    }
    // Déposée, ou octets introuvables : la pièce quitte l'appareil.
    current = await update(vault, draft.id, (kept) => ({
      ...kept,
      pieces: kept.pieces.filter((candidate) => candidate.id !== piece.id),
    }));
    await vault.removeBlob(piece.id);
  }
  current = await getDraft(vault, draft.id);
  if (!current?.quoteId || current.pieces.length > 0) {
    return 'refused';
  }
  const sent: SentQuote = {
    draftId: current.id,
    quoteId: current.quoteId,
    quoteNumber: current.quoteNumber ?? '',
    partyName: current.partyName,
    sentAt: now().toISOString(),
  };
  await vault.put(SENT_KIND, current.id, sent);
  await vault.remove(DRAFT_KIND, current.id);
  return 'sent';
}

/**
 * Envoie les brouillons de l'appareil, du plus ancien au plus récent : création du devis, puis dépôt de ses pièces. Le
 * serveur revalide tout. Une saisie refusée rend le brouillon « À corriger », une pièce refusée reste sur l'appareil
 * avec son motif ; une session expirée ou une panne arrête l'envoi, qui reprendra plus tard sans doublon.
 */
export async function synchronize(vault: Vault, api: ApiClient, now: () => Date = () => new Date()): Promise<SyncReport> {
  for (const { id, value } of await vault.list<SentQuote>(SENT_KIND)) {
    if (now().getTime() - Date.parse(value.sentAt) > SENT_LIFETIME_MS) {
      await vault.remove(SENT_KIND, id);
    }
  }
  let sent = 0;
  let stopped: SyncReport['stopped'];
  for (const draft of await listDrafts(vault)) {
    if (!hasWork(draft)) {
      continue;
    }
    const outcome = await send(vault, api, draft, now);
    if (outcome === 'sent') {
      sent += 1;
    } else if (outcome === 'unauthorized' || outcome === 'unavailable') {
      stopped = outcome;
      break;
    }
  }
  const remaining = await listDrafts(vault);
  return {
    sent,
    toCorrect: remaining.filter(needsCorrection).length,
    waiting: remaining.filter(hasWork).length,
    ...(stopped ? { stopped } : {}),
  };
}
