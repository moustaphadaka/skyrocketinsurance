import { useQueryClient } from '@tanstack/react-query';
import { createContext, useCallback, useContext, useEffect, useRef, useState, type ReactNode } from 'react';
import { useApi } from '../api';
import { listDrafts } from './drafts';
import { useOffline } from './OfflineContext';
import { hasWork, synchronize, type SyncReport } from './sync';

/** Intervalle de reprise tant qu'un brouillon attend son envoi. */
const RETRY_MS = 60_000;

export interface OfflineSyncState {
  syncing: boolean;
  last: SyncReport | undefined;
  /** Lance un envoi tout de suite (sans effet hors ligne ou si un envoi est en cours). */
  syncNow(): void;
}

const OfflineSyncContext = createContext<OfflineSyncState>({ syncing: false, last: undefined, syncNow: () => undefined });

/**
 * Envoie les brouillons de l'appareil à l'ouverture en ligne, au retour du réseau, puis toutes les 60 s tant qu'un
 * brouillon attend ; un seul envoi à la fois.
 */
export function OfflineSyncProvider({ children }: { children: ReactNode }) {
  const api = useApi();
  const { vault, offline } = useOffline();
  const queryClient = useQueryClient();
  const running = useRef(false);
  const [state, setState] = useState<{ syncing: boolean; last: SyncReport | undefined }>({
    syncing: false,
    last: undefined,
  });

  const run = useCallback(async () => {
    if (!vault || offline || running.current) {
      return;
    }
    running.current = true;
    setState((current) => ({ ...current, syncing: true }));
    try {
      const report = await synchronize(vault, api);
      setState({ syncing: false, last: report });
      await queryClient.invalidateQueries({ queryKey: ['offline-draft'] });
      await queryClient.invalidateQueries({ queryKey: ['offline-drafts'] });
      if (report.sent > 0) {
        await queryClient.invalidateQueries({ queryKey: ['quotes'] });
      }
    } catch {
      // Coffre illisible ou erreur inattendue : les brouillons restent, l'envoi reprendra au prochain passage.
      setState((current) => ({ ...current, syncing: false }));
    } finally {
      running.current = false;
    }
  }, [vault, offline, api, queryClient]);

  useEffect(() => {
    if (!vault || offline) {
      return;
    }
    void run();
    const timer = setInterval(() => {
      void listDrafts(vault)
        .then((drafts) => (drafts.some(hasWork) ? run() : undefined))
        .catch(() => undefined);
    }, RETRY_MS);
    return () => clearInterval(timer);
  }, [vault, offline, run]);

  const syncNow = useCallback(() => void run(), [run]);
  return <OfflineSyncContext value={{ ...state, syncNow }}>{children}</OfflineSyncContext>;
}

export function useOfflineSync(): OfflineSyncState {
  return useContext(OfflineSyncContext);
}
