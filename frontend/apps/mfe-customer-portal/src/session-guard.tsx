import type { ReactNode } from 'react';
import { Navigate, useLocation } from 'react-router';
import { usePortal } from './portal';

/** Page réservée au client connecté : sans session, renvoie à la connexion (qui revient ici ensuite). */
export function RequireSession({ children }: { children: ReactNode }) {
  const { tenant, signedIn } = usePortal();
  const location = useLocation();
  if (!signedIn) {
    return <Navigate to={`/${tenant}/connexion`} replace state={{ from: location.pathname }} />;
  }
  return children;
}
