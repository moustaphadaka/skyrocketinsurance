import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';

/**
 * Configuration de test commune aux paquets : environnement DOM (jsdom) pour les composants React. Les parcours
 * d'écran (saisie au clavier simulée) prennent une seconde seuls mais jusqu'à cinq fois plus quand `pnpm verify`
 * lance les 27 tâches en parallèle : le délai par test est porté à 15 secondes.
 */
export function testConfig(options: { dom?: boolean } = {}) {
  return defineConfig({
    plugins: [react()],
    test: {
      environment: options.dom ? 'jsdom' : 'node',
      setupFiles: options.dom ? [new URL('./vitest.setup-dom.ts', import.meta.url).pathname] : [],
      restoreMocks: true,
      testTimeout: 15_000,
    },
  });
}
