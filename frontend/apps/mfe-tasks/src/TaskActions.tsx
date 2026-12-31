import type { Task } from '@skyrocket/api-client';
import { Button } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { notifyTasksChanged } from '@skyrocket/mfe-runtime';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useApi } from './api';
import { messageOf } from './format';

type Action = { kind: 'claim' } | { kind: 'release' } | { kind: 'complete'; comment: string };

/** Tâches qui se terminent dans la corbeille, après traitement, et non depuis l'objet qu'elles concernent. */
const MANUAL_KINDS: ReadonlySet<Task['kind']> = new Set(['MANUAL', 'PAYMENT_ANOMALY', 'INFORMATION_NOTICE']);

/**
 * Actions permises sur une tâche, d'après ses liens : prendre, rendre, terminer (tâche libre, avec un
 * commentaire facultatif). Une tâche du circuit se termine depuis son objet. Après chaque action, la
 * corbeille est relue et le shell prévenu (compteur).
 */
export function TaskActions({ task }: { task: Task }) {
  const { t } = useTranslation();
  const api = useApi();
  const queryClient = useQueryClient();
  const commentId = useId();
  const [completing, setCompleting] = useState(false);
  const [comment, setComment] = useState('');

  const action = useMutation({
    mutationFn: (request: Action) => {
      switch (request.kind) {
        case 'claim':
          return api.claimTask(task.id);
        case 'release':
          return api.releaseTask(task.id);
        case 'complete':
          return api.completeTask(task.id, request.comment.trim() || undefined);
      }
    },
    onSuccess: async () => {
      setCompleting(false);
      setComment('');
      notifyTasksChanged();
      await queryClient.invalidateQueries({ queryKey: ['tasks'] });
    },
  });

  const links = task._links;
  return (
    <div className="tasks-actions">
      {links.claim ? (
        <Button variant="secondary" disabled={action.isPending} onClick={() => action.mutate({ kind: 'claim' })}>
          {t('tasks.actions.claim')}
        </Button>
      ) : null}
      {links.release ? (
        <Button variant="ghost" disabled={action.isPending} onClick={() => action.mutate({ kind: 'release' })}>
          {t('tasks.actions.release')}
        </Button>
      ) : null}
      {links.complete && !completing ? (
        <Button disabled={action.isPending} onClick={() => setCompleting(true)}>
          {t('tasks.actions.complete')}
        </Button>
      ) : null}
      {task.status === 'OPEN' && !MANUAL_KINDS.has(task.kind) ? <p className="tasks-hint">{t('tasks.viaSubject')}</p> : null}
      {completing ? (
        <form
          className="tasks-complete"
          onSubmit={(event) => {
            event.preventDefault();
            action.mutate({ kind: 'complete', comment });
          }}
        >
          <label htmlFor={commentId}>{t('tasks.actions.comment')}</label>
          <textarea id={commentId} value={comment} maxLength={2000} rows={2} onChange={(event) => setComment(event.target.value)} />
          <div className="tasks-actions">
            <Button type="submit" disabled={action.isPending}>
              {t('tasks.actions.confirm')}
            </Button>
            <Button variant="ghost" onClick={() => setCompleting(false)}>
              {t('tasks.actions.cancel')}
            </Button>
          </div>
        </form>
      ) : null}
      {action.isError ? (
        <p role="alert" className="tasks-error">
          {t('tasks.actions.failed', { message: messageOf(action.error) })}
        </p>
      ) : null}
    </div>
  );
}
