import { pluginModuleFederation } from '@module-federation/rsbuild-plugin';
import { defineConfig } from '@rsbuild/core';
import { pluginReact } from '@rsbuild/plugin-react';
import { shared, shareStrategy } from '../../module-federation.shared.ts';

const port = Number(process.env.PORT ?? 3005);
// Seul le shell charge le distant : serveurs de dev et de prévisualisation ouverts à sa seule origine.
const shellOrigin = process.env.PUBLIC_SHELL_URL ?? 'http://localhost:3000';

/** Microfrontend de la console de revue des pièces : expose « ./App » au shell (manifeste mf-manifest.json). */
export default defineConfig({
  plugins: [
    pluginReact(),
    pluginModuleFederation({
      name: 'mfe_docai_review',
      exposes: { './App': './src/App.tsx' },
      shared,
      shareStrategy,
      dts: false,
    }),
  ],
  server: { port, strictPort: true, historyApiFallback: true, cors: { origin: [shellOrigin] } },
  html: { title: 'SkyRocket — Revue des pièces (autonome)' },
  output: {
    // Les fichiers du distant sont chargés depuis le shell : leur adresse est déduite du script d'entrée.
    assetPrefix: 'auto',
  },
});
