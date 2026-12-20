import type { Locale } from '@skyrocket/i18n';

/**
 * Propriétés que le shell transmet à chaque microfrontend : c'est tout ce qu'ils partagent. Pas d'état
 * global commun : un microfrontend lit ses données par l'API, avec le jeton fourni.
 */
export interface MicrofrontendProps {
  /** Racine de l'API, par exemple http://localhost:8080. */
  apiBaseUrl: string;
  /** Langue de l'interface choisie dans le shell. */
  locale: Locale;
  /** Jeton d'accès courant (renouvelé par le shell), ou undefined hors session. */
  getAccessToken(): Promise<string | undefined>;
  /** Chemin sous lequel le shell monte le microfrontend, par exemple /produits. */
  basePath: string;
  /**
   * Rôles métier de l'utilisateur (jeton du shell), pour n'afficher que les actions permises ; l'API vérifie
   * elle-même chaque autorisation. Absent : aucun rôle.
   */
  roles?: readonly string[];
}
