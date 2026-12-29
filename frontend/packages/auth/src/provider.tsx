import type { User } from 'oidc-client-ts';
import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import type { Auth } from './auth';
import { clearOfflineProfile, readOfflineProfile, saveOfflineProfile, type OfflineProfile } from './offline-profile';
import { rolesFromAccessToken, tenantFromAccessToken } from './tokens';

export interface AuthState {
  /**
   * loading tant que la session stockée n'a pas été relue ; offline quand, sans réseau ni session valide, le profil
   * de la dernière session en ligne de l'appareil (moins de 7 jours) rouvre le back-office sans jeton.
   */
  status: 'loading' | 'authenticated' | 'anonymous' | 'offline';
  user: User | null;
  /** Identifiant de l'utilisateur (sub), en ligne comme hors ligne. */
  userId: string | undefined;
  /** Nom d'utilisateur affiché. */
  username: string | undefined;
  roles: string[];
  login: Auth['login'];
  logout: Auth['logout'];
  getAccessToken: Auth['getAccessToken'];
}

const AuthContext = createContext<AuthState | null>(null);

function isOffline(): boolean {
  return typeof navigator !== 'undefined' && navigator.onLine === false;
}

function profileOf(user: User): OfflineProfile {
  const tenantId = tenantFromAccessToken(user.access_token);
  return {
    sub: user.profile.sub,
    username: user.profile.preferred_username ?? user.profile.sub,
    roles: rolesFromAccessToken(user.access_token),
    ...(tenantId ? { tenantId } : {}),
    savedAt: new Date().toISOString(),
  };
}

/**
 * Rend la session OIDC disponible à l'application et la tient à jour (connexion, renouvellement, expiration). Chaque
 * session en ligne garde le profil hors ligne ; sans réseau ni session valide, ce profil ouvre une session hors ligne,
 * relue au retour du réseau.
 */
export function AuthProvider({ auth, children }: { auth: Auth; children: ReactNode }) {
  const [status, setStatus] = useState<AuthState['status']>('loading');
  const [user, setUser] = useState<User | null>(null);
  const [offlineProfile, setOfflineProfile] = useState<OfflineProfile | undefined>();

  useEffect(() => {
    let active = true;
    const apply = (next: User | null) => {
      if (!active) {
        return;
      }
      const valid = next && !next.expired ? next : null;
      setUser(valid);
      if (valid) {
        saveOfflineProfile(profileOf(valid));
        setOfflineProfile(undefined);
        setStatus('authenticated');
        return;
      }
      const profile = isOffline() ? readOfflineProfile() : undefined;
      setOfflineProfile(profile);
      setStatus(profile ? 'offline' : 'anonymous');
    };
    const reload = () => void auth.userManager.getUser().then(apply, unload);
    const unload = () => apply(null);
    const events = auth.userManager.events;
    events.addUserLoaded(apply);
    events.addUserUnloaded(unload);
    events.addAccessTokenExpired(unload);
    window.addEventListener('online', reload);
    window.addEventListener('offline', reload);
    reload();
    return () => {
      active = false;
      events.removeUserLoaded(apply);
      events.removeUserUnloaded(unload);
      events.removeAccessTokenExpired(unload);
      window.removeEventListener('online', reload);
      window.removeEventListener('offline', reload);
    };
  }, [auth]);

  const logout = useCallback(() => {
    clearOfflineProfile();
    return auth.logout();
  }, [auth]);

  const value = useMemo<AuthState>(
    () => ({
      status,
      user,
      userId: user?.profile.sub ?? offlineProfile?.sub,
      username: user ? (user.profile.preferred_username ?? user.profile.sub) : offlineProfile?.username,
      roles: user ? rolesFromAccessToken(user.access_token) : (offlineProfile?.roles ?? []),
      login: auth.login,
      logout,
      getAccessToken: auth.getAccessToken,
    }),
    [status, user, offlineProfile, auth, logout],
  );
  return <AuthContext value={value}>{children}</AuthContext>;
}

export function useAuth(): AuthState {
  const state = useContext(AuthContext);
  if (!state) {
    throw new Error('useAuth doit être appelé sous un AuthProvider.');
  }
  return state;
}
