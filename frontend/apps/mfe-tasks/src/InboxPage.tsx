import type { Task, TaskQuery } from '@skyrocket/api-client';
import { Button, PageHeader, StatusBadge } from '@skyrocket/design-system';
import type { Locale } from '@skyrocket/i18n';
import { useTranslation } from '@skyrocket/i18n/react';
import { useInfiniteQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { useSearchParams } from 'react-router';
import { useApi } from './api';
import { dateTime, openInShell } from './format';
import { NewTaskForm } from './NewTaskForm';
import { TaskActions } from './TaskActions';

type View = 'todo' | 'done' | 'all';

/** Vue de la corbeille et paramètre d'adresse correspondant (?vue=…). */
const VIEWS: Record<View, { param: string | null; query: TaskQuery }> = {
  todo: { param: null, query: { status: 'OPEN' } },
  done: { param: 'terminees', query: { status: 'COMPLETED' } },
  all: { param: 'toutes', query: { assignee: 'all', status: 'OPEN' } },
};

function viewOf(param: string | null, tenantAdmin: boolean): View {
  if (param === 'terminees') {
    return 'done';
  }
  return param === 'toutes' && tenantAdmin ? 'all' : 'todo';
}

/** Titre de la tâche : lien vers son objet (autre module du back-office) quand elle en a un. */
function TaskTitle({ task }: { task: Task }) {
  return (
    <>
      {task.link ? (
        <a href={task.link} onClick={(event) => openInShell(event, task.link!)}>
          {task.title}
        </a>
      ) : (
        <span>{task.title}</span>
      )}
      {task.description ? <p className="tasks-hint">{task.description}</p> : null}
    </>
  );
}

function Subject({ task }: { task: Task }) {
  const { t } = useTranslation();
  return (
    <>
      {task.subject ? <span>{task.subject.label}</span> : null}
      <p className="tasks-hint">{t(`tasks.kinds.${task.kind}`)}</p>
    </>
  );
}

function OpenRow({ task, locale }: { task: Task; locale: Locale }) {
  const { t } = useTranslation();
  return (
    <tr>
      <td>
        <TaskTitle task={task} />
      </td>
      <td>
        <Subject task={task} />
      </td>
      <td>{task.queue ? t(`tasks.roles.${task.queue}`, { defaultValue: task.queue }) : t('tasks.none')}</td>
      <td>
        <span>{dateTime(task.dueAt, locale)}</span>
        {task.overdue ? (
          <>
            {' '}
            <StatusBadge tone="danger">{t('tasks.overdue')}</StatusBadge>
          </>
        ) : null}
      </td>
      <td>{task.assignee ?? t('tasks.claimable')}</td>
      <td>
        <TaskActions task={task} />
      </td>
    </tr>
  );
}

function DoneRow({ task, locale }: { task: Task; locale: Locale }) {
  const { t } = useTranslation();
  return (
    <tr>
      <td>
        <TaskTitle task={task} />
      </td>
      <td>
        <Subject task={task} />
      </td>
      <td>
        <span>{task.outcome ? t(`tasks.outcomes.${task.outcome}`, { defaultValue: task.outcome }) : t('tasks.none')}</span>
        {task.comment ? <p className="tasks-hint">{task.comment}</p> : null}
      </td>
      <td>{task.completedAt ? dateTime(task.completedAt, locale) : t('tasks.none')}</td>
      <td>{task.completedBy ?? t('tasks.none')}</td>
    </tr>
  );
}

/** Tâches d'une vue, par échéance (ordre de l'API), page après page. */
function TaskTable({ view, locale }: { view: View; locale: Locale }) {
  const { t } = useTranslation();
  const api = useApi();
  const tasks = useInfiniteQuery({
    queryKey: ['tasks', view],
    queryFn: ({ pageParam }) => api.listTasks(VIEWS[view].query, pageParam ? { cursor: pageParam } : {}),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
  });

  if (tasks.isPending) {
    return <p role="status">{t('tasks.loading')}</p>;
  }
  if (tasks.isError) {
    return (
      <p role="alert" className="tasks-error">
        {t('tasks.loadFailed')}
      </p>
    );
  }
  const items = tasks.data.pages.flatMap((page) => page.items);
  if (items.length === 0) {
    return <p>{t(`tasks.empty.${view}`)}</p>;
  }
  const done = view === 'done';
  return (
    <>
      <table className="tasks-table" aria-label={t('tasks.title')}>
        <thead>
          <tr>
            <th scope="col">{t('tasks.columns.title')}</th>
            <th scope="col">{t('tasks.columns.subject')}</th>
            {done ? (
              <>
                <th scope="col">{t('tasks.columns.outcome')}</th>
                <th scope="col">{t('tasks.columns.completedAt')}</th>
                <th scope="col">{t('tasks.columns.completedBy')}</th>
              </>
            ) : (
              <>
                <th scope="col">{t('tasks.columns.queue')}</th>
                <th scope="col">{t('tasks.columns.due')}</th>
                <th scope="col">{t('tasks.columns.assignee')}</th>
                <th scope="col">{t('tasks.columns.actions')}</th>
              </>
            )}
          </tr>
        </thead>
        <tbody>
          {items.map((task) =>
            done ? <DoneRow key={task.id} task={task} locale={locale} /> : <OpenRow key={task.id} task={task} locale={locale} />,
          )}
        </tbody>
      </table>
      {tasks.hasNextPage ? (
        <Button variant="secondary" disabled={tasks.isFetchingNextPage} onClick={() => void tasks.fetchNextPage()}>
          {t('tasks.more')}
        </Button>
      ) : null}
    </>
  );
}

/**
 * Corbeille : « À traiter » (tâches attribuées et à prendre dans mes files), « Terminées » (celles que
 * j'avais ou que j'ai terminées) et, pour l'administrateur du locataire, « Toutes » les tâches ouvertes,
 * avec la création d'une tâche libre.
 */
export function InboxPage({ locale, tenantAdmin }: { locale: Locale; tenantAdmin: boolean }) {
  const { t } = useTranslation();
  const [params, setParams] = useSearchParams();
  const view = viewOf(params.get('vue'), tenantAdmin);
  const [creating, setCreating] = useState(false);
  const [created, setCreated] = useState(false);
  const views: View[] = tenantAdmin ? ['todo', 'done', 'all'] : ['todo', 'done'];

  const select = (next: View) => {
    const param = VIEWS[next].param;
    setParams(param ? { vue: param } : {});
  };

  return (
    <section>
      <PageHeader
        title={t('tasks.title')}
        subtitle={t('tasks.subtitle')}
        actions={
          tenantAdmin && !creating ? (
            <Button
              onClick={() => {
                setCreated(false);
                setCreating(true);
              }}
            >
              {t('tasks.form.open')}
            </Button>
          ) : undefined
        }
      />
      {creating ? (
        <NewTaskForm
          onCancel={() => setCreating(false)}
          onCreated={() => {
            setCreating(false);
            setCreated(true);
          }}
        />
      ) : null}
      {created ? (
        <p role="status" className="tasks-success">
          {t('tasks.form.created')}
        </p>
      ) : null}
      <div role="tablist" aria-label={t('tasks.tabs.label')} className="tasks-tabs">
        {views.map((candidate) => (
          <button
            key={candidate}
            type="button"
            role="tab"
            id={`tasks-tab-${candidate}`}
            aria-selected={candidate === view}
            aria-controls="tasks-panel"
            onClick={() => select(candidate)}
          >
            {t(`tasks.tabs.${candidate}`)}
          </button>
        ))}
      </div>
      <div role="tabpanel" id="tasks-panel" aria-labelledby={`tasks-tab-${view}`}>
        <TaskTable key={view} view={view} locale={locale} />
      </div>
    </section>
  );
}
