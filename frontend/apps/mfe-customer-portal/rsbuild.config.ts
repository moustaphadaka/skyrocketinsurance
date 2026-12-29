import { defineConfig } from '@rsbuild/core';
import { pluginReact } from '@rsbuild/plugin-react';

const port = Number(process.env.PORT ?? 3006);

/**
 * Espace client : application autonome, hors du shell et sans Module Federation (les clients n'ont pas de compte
 * Keycloak) ; ses routes commencent par le code public du locataire (/SKYROCKET/connexion).
 */
export default defineConfig({
  plugins: [pluginReact()],
  server: { port, strictPort: true, historyApiFallback: true },
  html: {
    title: 'Espace client',
    meta: { viewport: 'width=device-width, initial-scale=1', referrer: 'no-referrer' },
  },
});
