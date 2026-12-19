import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';

/** Configuration de test commune aux paquets : environnement DOM (jsdom) pour les composants React. */
export function testConfig(options: { dom?: boolean } = {}) {
  return defineConfig({
    plugins: [react()],
    test: {
      environment: options.dom ? 'jsdom' : 'node',
      setupFiles: options.dom ? [new URL('./vitest.setup-dom.ts', import.meta.url).pathname] : [],
      restoreMocks: true,
    },
  });
}
