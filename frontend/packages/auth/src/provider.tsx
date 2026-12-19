import type { User } from 'oidc-client-ts';
import { createContext, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import type { Auth } from './auth';
import { rolesFromAccessToken } from './tokens';

export interface AuthState {
  /** loading tant que la session stockée n'a pas été relue. */
  status: 'loading' | 'authenticated' | 'anonymous';
  user: User | null;
  roles: string[];
  login: Auth['login'];
  logout: Auth['logout'];
  getAccessToken: Auth['getAccessToken'];
}

const AuthContext = createContext<AuthState | null>(null);

/** Rend la session OIDC disponible à l'application et la tient à jour (connexion, renouvellement, expiration). */
export function AuthProvider({ auth, children }: { auth: Auth; children: ReactNode }) {
  const [status, setStatus] = useState<AuthState['status']>('loading');
  const [user, setUser] = useState<User | null>(null);

  useEffect(() => {
    let active = true;
    const apply = (next: User | null) => {
      if (active) {
        const valid = next && !next.expired ? next : null;
        setUser(valid);
        setStatus(valid ? 'authenticated' : 'anonymous');
      }
    };
    const unload = () => apply(null);
    const events = auth.userManager.events;
    events.addUserLoaded(apply);
    events.addUserUnloaded(unload);
    events.addAccessTokenExpired(unload);
    void auth.userManager.getUser().then(apply, unload);
    return () => {
      active = false;
      events.removeUserLoaded(apply);
      events.removeUserUnloaded(unload);
      events.removeAccessTokenExpired(unload);
    };
  }, [auth]);

  const value = useMemo<AuthState>(
    () => ({
      status,
      user,
      roles: user ? rolesFromAccessToken(user.access_token) : [],
      login: auth.login,
      logout: auth.logout,
      getAccessToken: auth.getAccessToken,
    }),
    [status, user, auth],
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
