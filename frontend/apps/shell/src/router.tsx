import { createContext, useCallback, useContext, useEffect, useMemo, useState, type MouseEvent, type ReactNode } from 'react';

/**
 * Routage minimal du shell, fondé sur l'adresse du navigateur. Le shell ne fait que choisir le module à
 * monter ; chaque microfrontend possède son propre routeur sous son chemin de montage. Après chaque
 * navigation, un événement popstate prévient ces routeurs, qui relisent l'adresse.
 */
interface ShellLocation {
  /** Chemin et paramètres courants, par exemple /produits/catalogue?page=2. */
  path: string;
  navigate(to: string, options?: { replace?: boolean }): void;
}

const LocationContext = createContext<ShellLocation | null>(null);

function currentPath(): string {
  return window.location.pathname + window.location.search;
}

export function ShellRouter({ children }: { children: ReactNode }) {
  const [path, setPath] = useState(currentPath);

  useEffect(() => {
    const sync = () => setPath(currentPath());
    window.addEventListener('popstate', sync);
    return () => window.removeEventListener('popstate', sync);
  }, []);

  const navigate = useCallback((to: string, options?: { replace?: boolean }) => {
    if (options?.replace) {
      window.history.replaceState(null, '', to);
    } else {
      window.history.pushState(null, '', to);
    }
    window.dispatchEvent(new PopStateEvent('popstate', { state: null }));
  }, []);

  const value = useMemo(() => ({ path, navigate }), [path, navigate]);
  return <LocationContext value={value}>{children}</LocationContext>;
}

export function useShellLocation(): ShellLocation {
  const location = useContext(LocationContext);
  if (!location) {
    throw new Error('useShellLocation doit être appelé sous un ShellRouter.');
  }
  return location;
}

/** Chemin sans paramètres ni ancre. */
export function pathname(path: string): string {
  return path.split(/[?#]/)[0] ?? '/';
}

/** Vrai si le chemin est le préfixe donné ou l'un de ses sous-chemins (/produits, /produits/catalogue). */
export function underPrefix(path: string, prefix: string): boolean {
  const current = pathname(path);
  return current === prefix || current.startsWith(`${prefix}/`);
}

/**
 * Lien interne : navigation sans rechargement, sauf si l'utilisateur demande un nouvel onglet. Le lien
 * est marqué comme page courante sous activePrefix.
 */
export function Link({ to, activePrefix, children }: { to: string; activePrefix?: string; children: ReactNode }) {
  const { path, navigate } = useShellLocation();
  const active = activePrefix ? underPrefix(path, activePrefix) : pathname(path) === to;
  const onClick = (event: MouseEvent<HTMLAnchorElement>) => {
    if (event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) {
      return;
    }
    event.preventDefault();
    navigate(to);
  };
  return (
    <a href={to} onClick={onClick} aria-current={active ? 'page' : undefined} className={active ? 'active' : undefined}>
      {children}
    </a>
  );
}
