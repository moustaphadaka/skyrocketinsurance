import type { MicrofrontendProps } from '@skyrocket/mfe-runtime';
import type { ComponentType } from 'react';

export type RemoteModule = { default: ComponentType<MicrofrontendProps> };

/** Chargement des microfrontends ; remplaçable (tests, distant de secours). */
export interface Remotes {
  productStudio: () => Promise<RemoteModule>;
  admin: () => Promise<RemoteModule>;
  tasks: () => Promise<RemoteModule>;
  subscription: () => Promise<RemoteModule>;
  docaiReview: () => Promise<RemoteModule>;
}
