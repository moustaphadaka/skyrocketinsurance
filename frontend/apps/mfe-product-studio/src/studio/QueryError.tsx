import { ApiProblemError } from '@skyrocket/api-client';
import { Button } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';

/** Erreur de lecture : titre et détail du problème renvoyé par l'API, et bouton pour réessayer. */
export function QueryError({ error, onRetry }: { error: Error; onRetry: () => void }) {
  const { t } = useTranslation();
  const problem = error instanceof ApiProblemError ? error.problem : undefined;
  return (
    <div role="alert" className="sr-remote-error">
      <strong>{problem?.title ?? error.message}</strong>
      {problem?.detail ? <p>{problem.detail}</p> : null}
      <Button variant="secondary" onClick={onRetry}>
        {t('common.retry')}
      </Button>
    </div>
  );
}
