import { ApiProblemError } from '@skyrocket/api-client';
import { Button, PageHeader, StatusBadge } from '@skyrocket/design-system';
import type { Locale } from '@skyrocket/i18n';
import { useTranslation } from '@skyrocket/i18n/react';
import { useInfiniteQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { Link } from 'react-router';
import { useApi } from '../api';
import { formatInstant, STATUS_TONE, versionRoute } from './labels';

const PAGE_SIZE = 50;

type Filter = 'todo' | 'all';

/**
 * Liste des versions de l'atelier. « À traiter » garde les versions pour lesquelles le serveur propose
 * au moins une action à l'utilisateur (un gabarit) : l'écran ne connaît aucune règle du cycle de vie.
 */
export function StudioListPage({ locale }: { locale: Locale }) {
  const { t } = useTranslation();
  const api = useApi();
  const [filter, setFilter] = useState<Filter>('todo');
  const versions = useInfiniteQuery({
    queryKey: ['studio', 'versions', locale],
    queryFn: ({ pageParam }) =>
      api.listProductVersions({ limit: PAGE_SIZE, ...(pageParam ? { cursor: pageParam } : {}) }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (page) => page.nextCursor ?? undefined,
  });

  const header = <PageHeader title={t('studio.list.title')} subtitle={t('studio.list.subtitle')} />;

  if (versions.isPending) {
    return (
      <>
        {header}
        <p role="status">{t('common.loading')}</p>
      </>
    );
  }
  if (versions.isError) {
    const problem = versions.error instanceof ApiProblemError ? versions.error.problem : undefined;
    return (
      <>
        {header}
        <div role="alert" className="sr-remote-error">
          <strong>{problem?.title ?? versions.error.message}</strong>
          {problem?.detail ? <p>{problem.detail}</p> : null}
          <Button variant="secondary" onClick={() => void versions.refetch()}>
            {t('common.retry')}
          </Button>
        </div>
      </>
    );
  }

  const all = versions.data.pages.flatMap((page) => page.items);
  const shown = filter === 'all' ? all : all.filter((version) => Object.keys(version._templates).length > 0);
  const create = versions.data.pages[0]?._templates.createProduct;
  return (
    <>
      <PageHeader
        title={t('studio.list.title')}
        subtitle={t('studio.list.subtitle')}
        actions={
          create ? (
            <Link to="/atelier/nouveau" className="sr-button" data-variant="primary">
              {create.title}
            </Link>
          ) : undefined
        }
      />
      <div role="group" aria-label={t('studio.list.filterLabel')} className="studio-filter">
        {(['todo', 'all'] as const).map((option) => (
          <Button
            key={option}
            variant={filter === option ? 'primary' : 'secondary'}
            aria-pressed={filter === option}
            onClick={() => setFilter(option)}
          >
            {t(`studio.list.${option}`)}
          </Button>
        ))}
      </div>
      {shown.length === 0 ? (
        <p>{t(filter === 'todo' ? 'studio.list.emptyTodo' : 'studio.list.emptyAll')}</p>
      ) : (
        <table className="studio-table">
          <thead>
            <tr>
              <th scope="col">{t('studio.list.columns.product')}</th>
              <th scope="col">{t('studio.list.columns.code')}</th>
              <th scope="col">{t('studio.list.columns.version')}</th>
              <th scope="col">{t('studio.list.columns.lineOfBusiness')}</th>
              <th scope="col">{t('studio.list.columns.status')}</th>
              <th scope="col">{t('studio.list.columns.statusChangedAt')}</th>
            </tr>
          </thead>
          <tbody>
            {shown.map((version) => (
              <tr key={`${version.code} ${version.number}`}>
                <td>
                  <Link to={versionRoute(version.code, version.number)}>{version.name}</Link>
                </td>
                <td>
                  <code>{version.code}</code>
                </td>
                <td>{version.number}</td>
                <td>{t(`studio.lineOfBusiness.${version.lineOfBusiness}`, { defaultValue: version.lineOfBusiness })}</td>
                <td>
                  <StatusBadge tone={STATUS_TONE[version.status]}>{t(`studio.status.${version.status}`)}</StatusBadge>
                </td>
                <td>{formatInstant(version.statusChangedAt, locale)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      {versions.hasNextPage ? (
        <Button variant="secondary" disabled={versions.isFetchingNextPage} onClick={() => void versions.fetchNextPage()}>
          {t('studio.catalog.more')}
        </Button>
      ) : null}
    </>
  );
}
