import { ApiProblemError, newIdempotencyKey, type CreateVersionRequest } from '@skyrocket/api-client';
import { Button } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useId, useState, type FormEvent } from 'react';
import { useNavigate } from 'react-router';
import { useApi } from '../api';
import { versionRoute } from './labels';

/** Ouverture d'une nouvelle version (mineure ou majeure) à partir de la version affichée. */
export function NewVersionDialog({ code, basedOn, onClose }: { code: string; basedOn: string; onClose: () => void }) {
  const { t } = useTranslation();
  const api = useApi();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const titleId = useId();
  const [kind, setKind] = useState<CreateVersionRequest['kind']>('MINOR');
  const [idempotencyKey, setIdempotencyKey] = useState(newIdempotencyKey);
  const create = useMutation({
    mutationFn: () => api.createProductVersion(code, { basedOn, kind }, idempotencyKey),
    onSuccess: ({ version }) => {
      void queryClient.invalidateQueries({ queryKey: ['studio', 'versions'] });
      onClose();
      void navigate(versionRoute(version.code, version.number));
    },
  });

  function submit(event: FormEvent) {
    event.preventDefault();
    create.mutate();
  }

  const problem = create.error instanceof ApiProblemError ? create.error.problem : undefined;
  return (
    <div className="studio-dialog-backdrop">
      <div
        role="dialog"
        aria-modal="true"
        aria-labelledby={titleId}
        className="studio-dialog"
        onKeyDown={(event) => {
          if (event.key === 'Escape') {
            onClose();
          }
        }}
      >
        <h2 id={titleId}>{t('studio.newVersion.title')}</h2>
        <form onSubmit={submit}>
          <fieldset className="studio-fieldset">
            <legend>{t('studio.newVersion.kind')}</legend>
            {(['MINOR', 'MAJOR'] as const).map((option, index) => (
              <label key={option} className="studio-radio">
                <input
                  type="radio"
                  name="kind"
                  value={option}
                  checked={kind === option}
                  autoFocus={index === 0}
                  onChange={() => {
                    setKind(option);
                    setIdempotencyKey(newIdempotencyKey());
                  }}
                />
                {t(`studio.newVersion.${option}`)}
              </label>
            ))}
          </fieldset>
          {create.isError ? (
            <div role="alert" className="sr-remote-error">
              <strong>{problem?.title ?? t('studio.dialog.networkError')}</strong>
              {problem?.detail ? <p>{problem.detail}</p> : null}
            </div>
          ) : null}
          <div className="studio-dialog-buttons">
            <Button variant="ghost" onClick={onClose}>
              {t('studio.dialog.cancel')}
            </Button>
            <Button type="submit" disabled={create.isPending}>
              {t('studio.newVersion.submit')}
            </Button>
          </div>
        </form>
      </div>
    </div>
  );
}
