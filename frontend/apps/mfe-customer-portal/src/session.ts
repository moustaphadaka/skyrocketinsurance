import type { PortalSession } from '@skyrocket/api-client';

interface StoredAccess {
  accessToken: string;
  expiresAt: string;
}

/**
 * Session du client dans ce navigateur, propre à un locataire : le jeton d'accès (30 minutes) en sessionStorage, effacé
 * à la fermeture de l'onglet ; le jeton de l'appareil en localStorage, seulement si le client a fait confiance à
 * l'appareil. Aucun des deux ne quitte le navigateur, sinon vers l'API.
 */
export class SessionStore {
  private readonly accessKey: string;
  private readonly deviceKey: string;

  constructor(tenant: string) {
    this.accessKey = `skyrocket.portal.${tenant}.session`;
    this.deviceKey = `skyrocket.portal.${tenant}.device`;
  }

  /** Jeton d'accès encore valide, ou undefined. */
  accessToken(): string | undefined {
    const raw = sessionStorage.getItem(this.accessKey);
    if (!raw) {
      return undefined;
    }
    try {
      const stored = JSON.parse(raw) as StoredAccess;
      if (typeof stored.accessToken === 'string' && Date.parse(stored.expiresAt) > Date.now()) {
        return stored.accessToken;
      }
    } catch {
      // valeur illisible : traitée comme absente
    }
    sessionStorage.removeItem(this.accessKey);
    return undefined;
  }

  /** Garde la session ouverte ; le jeton d'appareil, rendu une seule fois, seulement s'il est présent. */
  save(session: PortalSession) {
    const stored: StoredAccess = { accessToken: session.accessToken, expiresAt: session.expiresAt };
    sessionStorage.setItem(this.accessKey, JSON.stringify(stored));
    if (session.deviceToken) {
      localStorage.setItem(this.deviceKey, session.deviceToken);
    }
  }

  deviceToken(): string | undefined {
    return localStorage.getItem(this.deviceKey) ?? undefined;
  }

  forgetDevice() {
    localStorage.removeItem(this.deviceKey);
  }

  /** Oublie le jeton d'accès (expiré ou refusé), sans toucher à l'appareil. */
  endAccess() {
    sessionStorage.removeItem(this.accessKey);
  }

  clear() {
    this.endAccess();
    this.forgetDevice();
  }
}
