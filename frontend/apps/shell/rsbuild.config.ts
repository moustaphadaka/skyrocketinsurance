import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { pluginModuleFederation } from '@module-federation/rsbuild-plugin';
import { defineConfig } from '@rsbuild/core';
import { pluginReact } from '@rsbuild/plugin-react';
import { shared, shareStrategy } from '../../module-federation.shared.ts';

const port = Number(process.env.PORT ?? 3000);
const productStudioUrl = process.env.PUBLIC_PRODUCT_STUDIO_URL ?? 'http://localhost:3001';
const adminUrl = process.env.PUBLIC_ADMIN_URL ?? 'http://localhost:3002';
const tasksUrl = process.env.PUBLIC_TASKS_URL ?? 'http://localhost:3003';
const subscriptionUrl = process.env.PUBLIC_SUBSCRIPTION_URL ?? 'http://localhost:3004';
const docaiReviewUrl = process.env.PUBLIC_DOCAI_REVIEW_URL ?? 'http://localhost:3005';
const remoteOrigins = [productStudioUrl, adminUrl, tasksUrl, subscriptionUrl, docaiReviewUrl].map((url) => new URL(url).origin);
// Retire de la page de développement le service worker hors ligne qu'un build de production a pu laisser sur la même
// origine : il y servirait des fichiers périmés et la page se rechargerait en boucle (voir le script).
const retireServiceWorker = readFileSync(join(dirname(fileURLToPath(import.meta.url)), 'dev', 'retire-service-worker.js'), 'utf8');

/** Shell du back-office : hôte Module Federation 2 des microfrontends. */
export default defineConfig(({ command }) => ({
  plugins: [
    pluginReact(),
    pluginModuleFederation({
      name: 'shell',
      remotes: {
        mfe_product_studio: `mfe_product_studio@${productStudioUrl}/mf-manifest.json`,
        mfe_admin: `mfe_admin@${adminUrl}/mf-manifest.json`,
        mfe_tasks: `mfe_tasks@${tasksUrl}/mf-manifest.json`,
        mfe_subscription: `mfe_subscription@${subscriptionUrl}/mf-manifest.json`,
        mfe_docai_review: `mfe_docai_review@${docaiReviewUrl}/mf-manifest.json`,
      },
      shared,
      shareStrategy,
      dts: false,
    }),
  ],
  // Origines des distants, transmises au service worker hors ligne (public/sw.js) qui garde leurs fichiers.
  source: { define: { 'import.meta.env.REMOTE_ORIGINS': JSON.stringify(remoteOrigins.join(',')) } },
  // dist/manifest.json : liste des fichiers du shell, gardés par le service worker à son installation.
  output: { manifest: true },
  server: { port, strictPort: true, historyApiFallback: true },
  html: {
    title: 'SkyRocket — Back-office',
    ...(command === 'dev' ? { tags: [{ tag: 'script', head: true, append: false, children: retireServiceWorker }] } : {}),
  },
}));
