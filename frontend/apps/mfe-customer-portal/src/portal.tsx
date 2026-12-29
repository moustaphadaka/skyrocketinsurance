import type { PortalBrand, PortalClient } from '@skyrocket/api-client';
import { createContext, useContext } from 'react';
import type { SessionStore } from './session';

/** Contexte d'un espace client ouvert : locataire, marque, client d'API et session. */
export interface Portal {
  tenant: string;
  brand: PortalBrand;
  client: PortalClient;
  session: SessionStore;
  /** Vrai quand un jeton d'accès valide est gardé. */
  signedIn: boolean;
  /** À appeler après avoir gardé ou effacé la session. */
  refreshSession: () => void;
  /**
   * Traite une erreur d'appel : un 401 (jeton expiré ou refusé) efface la session, ce qui renvoie à la connexion ;
   * vrai si l'erreur est ainsi traitée.
   */
  expireOn: (error: unknown) => boolean;
}

export const PortalContext = createContext<Portal | null>(null);

export function usePortal(): Portal {
  const portal = useContext(PortalContext);
  if (!portal) {
    throw new Error('usePortal doit être appelé dans un espace client.');
  }
  return portal;
}
