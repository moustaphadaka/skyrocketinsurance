import { useAuth } from '@skyrocket/auth';
import { TASKS_CHANGED_EVENT } from '@skyrocket/mfe-runtime';
import { useEffect, useState } from 'react';
import { canOpen } from './navigation';
import { useShellLocation } from './router';

/** Relecture périodique du compteur. */
export const TASK_COUNT_REFRESH_MS = 60_000;

/**
 * Lit le nombre de tâches ouvertes pour l'utilisateur dans le résumé de la corbeille, par un simple fetch
 * (le shell n'embarque pas de client d'API). Échoue si la session, la réponse ou son contenu manquent.
 */
async function readOpenTasks(
  apiBaseUrl: string,
  getAccessToken: () => Promise<string | undefined>,
  signal: AbortSignal,
): Promise<number> {
  const token = await getAccessToken();
  if (!token) {
    throw new Error('Aucune session.');
  }
  // Concaténation et non new URL(path, base) : un chemin absolu effacerait le préfixe de la racine.
  const response = await fetch(`${apiBaseUrl.replace(/\/+$/, '')}/api/v1/tasks/summary`, {
    headers: { Accept: 'application/json', Authorization: `Bearer ${token}` },
    signal,
  });
  if (!response.ok) {
    throw new Error(`Résumé des tâches : HTTP ${response.status}.`);
  }
  const open: unknown = ((await response.json()) as { open?: unknown }).open;
  if (typeof open !== 'number') {
    throw new Error('Résumé des tâches sans nombre de tâches ouvertes.');
  }
  return open;
}

/**
 * Nombre de tâches ouvertes pour l'utilisateur connecté, relu toutes les 60 s, à chaque navigation du shell
 * et quand un microfrontend signale un changement (TASKS_CHANGED_EVENT). undefined tant qu'il n'est pas
 * connu, sans session, ou si la dernière lecture a échoué : l'entrée « Tâches » s'affiche alors sans nombre.
 */
export function useTaskCount(apiBaseUrl: string): number | undefined {
  const { status, roles, getAccessToken } = useAuth();
  const { path } = useShellLocation();
  const enabled = status === 'authenticated' && canOpen('tasks', roles);
  const [count, setCount] = useState<number>();
  const [tick, setTick] = useState(0);

  useEffect(() => {
    if (!enabled) {
      return undefined;
    }
    const refresh = () => setTick((n) => n + 1);
    const timer = window.setInterval(refresh, TASK_COUNT_REFRESH_MS);
    window.addEventListener(TASKS_CHANGED_EVENT, refresh);
    return () => {
      window.clearInterval(timer);
      window.removeEventListener(TASKS_CHANGED_EVENT, refresh);
    };
  }, [enabled]);

  useEffect(() => {
    if (!enabled) {
      return undefined;
    }
    const controller = new AbortController();
    readOpenTasks(apiBaseUrl, getAccessToken, controller.signal).then(
      (open) => {
        if (!controller.signal.aborted) {
          setCount(open);
        }
      },
      () => {
        if (!controller.signal.aborted) {
          setCount(undefined);
        }
      },
    );
    return () => controller.abort();
  }, [enabled, apiBaseUrl, getAccessToken, path, tick]);

  return enabled ? count : undefined;
}
