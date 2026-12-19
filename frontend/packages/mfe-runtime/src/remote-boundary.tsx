import { commonResources, createI18n, type Locale } from '@skyrocket/i18n';
import type { TFunction } from 'i18next';
import { Component, Suspense, type ErrorInfo, type ReactNode } from 'react';

const translators = new Map<Locale, TFunction>();

function translator(locale: Locale): TFunction {
  let t = translators.get(locale);
  if (!t) {
    t = createI18n(locale, commonResources).t;
    translators.set(locale, t);
  }
  return t;
}

interface ErrorBoundaryProps {
  name: string;
  fallback: (retry: () => void) => ReactNode;
  onRetry: (() => void) | undefined;
  children: ReactNode;
}

class ErrorBoundary extends Component<ErrorBoundaryProps, { failed: boolean }> {
  override state = { failed: false };

  static getDerivedStateFromError() {
    return { failed: true };
  }

  override componentDidCatch(error: Error, info: ErrorInfo) {
    console.error(`Microfrontend « ${this.props.name} » en échec`, error, info.componentStack);
  }

  private readonly retry = () => {
    this.props.onRetry?.();
    this.setState({ failed: false });
  };

  override render() {
    return this.state.failed ? this.props.fallback(this.retry) : this.props.children;
  }
}

export interface RemoteBoundaryProps {
  /** Nom du module, affiché à l'utilisateur en cas d'échec. */
  name: string;
  locale?: Locale;
  /**
   * Appelé quand l'utilisateur réessaie, avant le nouveau rendu : le shell y recrée le chargement du
   * distant (un composant React.lazy garde son échec en mémoire).
   */
  onRetry?: () => void;
  children: ReactNode;
}

/**
 * Isole un microfrontend : pendant son chargement, un indicateur ; s'il échoue (distant injoignable,
 * erreur de rendu), un message localisé et un bouton pour réessayer, sans interrompre le shell.
 */
export function RemoteBoundary({ name, locale = 'fr', onRetry, children }: RemoteBoundaryProps) {
  const t = translator(locale);
  return (
    <ErrorBoundary
      name={name}
      onRetry={onRetry}
      fallback={(retry) => (
        <div role="alert" className="sr-remote-error">
          <strong>{t('common.moduleUnavailable')}</strong>
          <p>{t('common.moduleUnavailableDetail', { name })}</p>
          <button type="button" className="sr-button" data-variant="secondary" onClick={retry}>
            {t('common.retry')}
          </button>
        </div>
      )}
    >
      <Suspense fallback={<p role="status">{t('common.loading')}</p>}>{children}</Suspense>
    </ErrorBoundary>
  );
}
