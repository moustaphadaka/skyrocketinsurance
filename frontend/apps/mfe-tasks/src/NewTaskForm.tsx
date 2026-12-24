import type { CreateTaskRequest } from '@skyrocket/api-client';
import { Button } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { notifyTasksChanged } from '@skyrocket/mfe-runtime';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useId, useState, type ReactNode } from 'react';
import { useApi } from './api';
import { fieldErrors, problemOf } from './format';
import { QUEUES } from './i18n';

type Target = 'queue' | 'person';

/** Champ libellé, avec son explication et son erreur rattachées (aria-describedby). */
function Field({
  label,
  error,
  hint,
  children,
}: {
  label: string;
  error?: string | undefined;
  hint?: string | undefined;
  children: (props: { id: string; 'aria-invalid'?: true; 'aria-describedby'?: string }) => ReactNode;
}) {
  const id = useId();
  const described = [hint ? `${id}-hint` : null, error ? `${id}-error` : null].filter(Boolean).join(' ');
  return (
    <div className="tasks-field">
      <label htmlFor={id}>{label}</label>
      {children({ id, ...(error ? { 'aria-invalid': true as const } : {}), ...(described ? { 'aria-describedby': described } : {}) })}
      {hint ? (
        <p id={`${id}-hint`} className="tasks-hint">
          {hint}
        </p>
      ) : null}
      {error ? (
        <p id={`${id}-error`} className="tasks-field-error">
          {error}
        </p>
      ) : null}
    </div>
  );
}

/** Tâche libre (TENANT_ADMIN) : titre, description, file ou personne, échéance facultative. */
export function NewTaskForm({ onCreated, onCancel }: { onCreated(): void; onCancel(): void }) {
  const { t } = useTranslation();
  const api = useApi();
  const queryClient = useQueryClient();
  const [title, setTitle] = useState('');
  const [description, setDescription] = useState('');
  const [target, setTarget] = useState<Target>('queue');
  const [queue, setQueue] = useState('');
  const [assignee, setAssignee] = useState('');
  const [dueDate, setDueDate] = useState('');

  const create = useMutation({
    mutationFn: (request: CreateTaskRequest) => api.createTask(request),
    onSuccess: async () => {
      notifyTasksChanged();
      await queryClient.invalidateQueries({ queryKey: ['tasks'] });
      onCreated();
    },
  });
  const errors = fieldErrors(problemOf(create.error));

  const submit = () => {
    const request: CreateTaskRequest = { title: title.trim() };
    if (description.trim()) {
      request.description = description.trim();
    }
    if (target === 'queue' && queue) {
      request.queue = queue;
    }
    if (target === 'person' && assignee.trim()) {
      request.assignee = assignee.trim();
    }
    if (dueDate) {
      request.dueDate = dueDate;
    }
    create.mutate(request);
  };

  return (
    <form
      className="tasks-form"
      aria-labelledby="tasks-form-heading"
      onSubmit={(event) => {
        event.preventDefault();
        submit();
      }}
    >
      <h2 id="tasks-form-heading">{t('tasks.form.heading')}</h2>
      {create.isError ? (
        <p role="alert" className="tasks-error">
          {errors.size > 0 ? t('tasks.form.failed') : (problemOf(create.error)?.detail ?? t('tasks.form.failed'))}
        </p>
      ) : null}
      <Field label={t('tasks.form.title')} error={errors.get('/title')}>
        {(props) => <input {...props} required maxLength={200} value={title} onChange={(event) => setTitle(event.target.value)} />}
      </Field>
      <Field label={t('tasks.form.description')} error={errors.get('/description')}>
        {(props) => (
          <textarea {...props} rows={3} maxLength={2000} value={description} onChange={(event) => setDescription(event.target.value)} />
        )}
      </Field>
      <fieldset className="tasks-target">
        <legend>{t('tasks.form.target')}</legend>
        {(['queue', 'person'] as const).map((candidate) => (
          <label key={candidate}>
            <input type="radio" name="target" value={candidate} checked={target === candidate} onChange={() => setTarget(candidate)} />{' '}
            {t(candidate === 'queue' ? 'tasks.form.toQueue' : 'tasks.form.toPerson')}
          </label>
        ))}
      </fieldset>
      {target === 'queue' ? (
        <Field label={t('tasks.form.queue')} error={errors.get('/queue')}>
          {(props) => (
            <select {...props} required value={queue} onChange={(event) => setQueue(event.target.value)}>
              <option value="">{t('tasks.form.chooseQueue')}</option>
              {QUEUES.map((role) => (
                <option key={role} value={role}>
                  {t(`tasks.roles.${role}`)}
                </option>
              ))}
            </select>
          )}
        </Field>
      ) : (
        <Field label={t('tasks.form.assignee')} error={errors.get('/assignee')}>
          {(props) => <input {...props} required value={assignee} onChange={(event) => setAssignee(event.target.value)} />}
        </Field>
      )}
      <Field label={t('tasks.form.due')} hint={t('tasks.form.dueHint')} error={errors.get('/dueDate')}>
        {(props) => <input {...props} type="date" value={dueDate} onChange={(event) => setDueDate(event.target.value)} />}
      </Field>
      <div className="tasks-actions">
        <Button type="submit" disabled={create.isPending}>
          {t('tasks.form.submit')}
        </Button>
        <Button variant="ghost" onClick={onCancel}>
          {t('tasks.form.cancel')}
        </Button>
      </div>
    </form>
  );
}
