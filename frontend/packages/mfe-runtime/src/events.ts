/**
 * Événement émis sur window quand un microfrontend a modifié des tâches (prise, rendu, fin, création) :
 * le shell relit alors son compteur sans attendre sa relecture périodique. Pas de détail : le shell
 * redemande le résumé à l'API.
 */
export const TASKS_CHANGED_EVENT = 'skyrocket:tasks-changed';

/** Prévient le shell que les tâches ont changé. */
export function notifyTasksChanged(): void {
  window.dispatchEvent(new Event(TASKS_CHANGED_EVENT));
}
