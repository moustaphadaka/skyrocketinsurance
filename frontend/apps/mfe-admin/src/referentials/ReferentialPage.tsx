import { ApiProblemError, type Referential, type ReferentialItem } from '@skyrocket/api-client';
import { Button, PageHeader, StatusBadge } from '@skyrocket/design-system';
import type { Locale } from '@skyrocket/i18n';
import { useTranslation } from '@skyrocket/i18n/react';
import { useInfiniteQuery, useQuery, useQueryClient } from '@tanstack/react-query';
import { useDeferredValue, useState } from 'react';
import { Link, useParams } from 'react-router';
import { useApi } from '../api';
import { formatAttribute, formatDate, jurisdictionLabel, KNOWN_JURISDICTIONS } from './labels';
import { ReferentialExcel } from './ReferentialExcel';

const PAGE_SIZE = 100;

interface Ancestor {
  code: string;
  label: string;
}

/** Juridictions à proposer : celles qui ont des éléments, puis celles du plan directeur. */
function jurisdictionsOf(referential: Referential): string[] {
  const withItems = referential.scopes.map((scope) => scope.jurisdiction);
  return [...withItems, ...KNOWN_JURISDICTIONS.filter((code) => !withItems.includes(code))];
}

function ProblemAlert({ error, onRetry }: { error: Error; onRetry: () => void }) {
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

/**
 * Un référentiel : choix de la juridiction, statut de validation et source, éléments (par niveau pour une liste
 * hiérarchique, avec fil d'Ariane), recherche, export et, pour l'administrateur de la plateforme, import Excel.
 */
export function ReferentialPage({ locale, canImport }: { locale: Locale; canImport: boolean }) {
  const { t } = useTranslation();
  const api = useApi();
  const queryClient = useQueryClient();
  const { code = '' } = useParams();
  const [chosenJurisdiction, setChosenJurisdiction] = useState<string | null>(null);
  const [trail, setTrail] = useState<Ancestor[]>([]);
  const [search, setSearch] = useState('');
  const q = useDeferredValue(search.trim());

  const referential = useQuery({
    queryKey: ['admin', 'referential', code, locale],
    queryFn: () => api.getReferential(code),
  });
  const jurisdiction = chosenJurisdiction ?? referential.data?.scopes[0]?.jurisdiction ?? 'GN';
  const parent = trail.at(-1);
  const hierarchical = referential.data?.hierarchical ?? false;
  const items = useInfiniteQuery({
    queryKey: ['admin', 'referential', code, 'items', locale, jurisdiction, q, parent?.code ?? null],
    queryFn: ({ pageParam }) =>
      api.listReferentialItems(code, {
        jurisdiction,
        ...(q ? { q } : parent ? { parent: parent.code } : hierarchical ? { roots: true } : {}),
        limit: PAGE_SIZE,
        ...(pageParam ? { cursor: pageParam } : {}),
      }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (page) => page.nextCursor ?? undefined,
    enabled: referential.isSuccess,
  });

  const back = (
    <p>
      <Link to="/referentiels">{t('admin.referentials.back')}</Link>
    </p>
  );
  if (referential.isPending) {
    return (
      <>
        {back}
        <p role="status">{t('common.loading')}</p>
      </>
    );
  }
  if (referential.isError) {
    return (
      <>
        {back}
        <ProblemAlert error={referential.error} onRetry={() => void referential.refetch()} />
      </>
    );
  }

  const list = referential.data;
  const scope = list.scopes.find((candidate) => candidate.jurisdiction === jurisdiction);
  const attributes = list.attributes;
  const showParent = list.parentList !== null && (!hierarchical || q !== '');

  function changeJurisdiction(next: string) {
    setChosenJurisdiction(next);
    setTrail([]);
  }

  function refresh() {
    void queryClient.invalidateQueries({ queryKey: ['admin', 'referential', code] });
    void queryClient.invalidateQueries({ queryKey: ['admin', 'referentials'] });
  }

  function validity(item: ReferentialItem): string {
    if (item.validFrom && item.validTo) {
      return t('admin.referential.validBetween', {
        from: formatDate(item.validFrom, locale),
        to: formatDate(item.validTo, locale),
      });
    }
    if (item.validFrom) {
      return t('admin.referential.validFrom', { date: formatDate(item.validFrom, locale) });
    }
    if (item.validTo) {
      return t('admin.referential.validTo', { date: formatDate(item.validTo, locale) });
    }
    return '';
  }

  const rows = items.data?.pages.flatMap((page) => page.items) ?? [];
  let empty = t('admin.referential.empty');
  if (q) {
    empty = t('admin.referential.noMatch', { q });
  } else if (parent) {
    empty = t('admin.referential.emptyChildren', { label: parent.label });
  }

  return (
    <>
      {back}
      <PageHeader title={list.label} {...(list.description ? { subtitle: list.description } : {})} />
      <div className="admin-toolbar">
        <label className="admin-field">
          <span>{t('admin.referential.jurisdiction')}</span>
          <select value={jurisdiction} onChange={(event) => changeJurisdiction(event.currentTarget.value)}>
            {jurisdictionsOf(list).map((candidate) => (
              <option key={candidate} value={candidate}>
                {jurisdictionLabel(candidate, t)}
              </option>
            ))}
          </select>
        </label>
        <label className="admin-field">
          <span>{t('admin.referential.search')}</span>
          <input
            type="search"
            value={search}
            placeholder={t('admin.referential.searchHint')}
            onChange={(event) => setSearch(event.currentTarget.value)}
          />
        </label>
      </div>

      <div role="note" className="admin-note" data-status={scope?.status ?? 'NONE'}>
        {scope ? (
          <>
            <StatusBadge tone={scope.status === 'VALIDATED' ? 'success' : 'warning'}>
              {t(`admin.status.${scope.status}`)}
            </StatusBadge>{' '}
            {t(`admin.referential.statusNote.${scope.status}`)}
            {scope.source ? <p>{t('admin.referential.source', { source: scope.source })}</p> : null}
            <p className="admin-code">
              {t('admin.referentials.items', { count: scope.itemCount })} · {t('admin.referential.revision', { revision: scope.revision })}
            </p>
          </>
        ) : (
          t('admin.referential.statusNote.NONE')
        )}
      </div>

      <ReferentialExcel
        key={jurisdiction}
        code={list.code}
        jurisdiction={jurisdiction}
        revision={scope?.revision ?? 0}
        canImport={canImport}
        onImported={refresh}
        onStale={refresh}
      />

      {hierarchical && !q ? (
        <nav aria-label={t('admin.referential.trail')} className="admin-trail">
          <ol>
            <li>
              {trail.length === 0 ? (
                <span aria-current="location">{t('admin.referential.root')}</span>
              ) : (
                <button type="button" className="admin-link-button" onClick={() => setTrail([])}>
                  {t('admin.referential.root')}
                </button>
              )}
            </li>
            {trail.map((ancestor, index) => (
              <li key={ancestor.code}>
                {index === trail.length - 1 ? (
                  <span aria-current="location">{ancestor.label}</span>
                ) : (
                  <button
                    type="button"
                    className="admin-link-button"
                    onClick={() => setTrail(trail.slice(0, index + 1))}
                  >
                    {ancestor.label}
                  </button>
                )}
              </li>
            ))}
          </ol>
        </nav>
      ) : null}

      {items.isError ? (
        <ProblemAlert error={items.error} onRetry={() => void items.refetch()} />
      ) : items.isPending ? (
        <p role="status">{t('common.loading')}</p>
      ) : rows.length === 0 ? (
        <p>{empty}</p>
      ) : (
        <>
          <table className="admin-table" aria-label={t('admin.referential.table')}>
            <thead>
              <tr>
                <th scope="col">{t('admin.referential.columns.code')}</th>
                <th scope="col">{t('admin.referential.columns.label')}</th>
                {showParent ? <th scope="col">{t('admin.referential.columns.parent')}</th> : null}
                {attributes.map((attribute) => (
                  <th key={attribute.code} scope="col">
                    {attribute.label}
                  </th>
                ))}
                <th scope="col">{t('admin.referential.columns.validity')}</th>
                {hierarchical && !q ? <th scope="col">{t('admin.referential.columns.children')}</th> : null}
              </tr>
            </thead>
            <tbody>
              {rows.map((item) => (
                <tr key={item.code}>
                  <td>
                    <code>{item.code}</code>
                  </td>
                  <td>{item.label}</td>
                  {showParent ? <td>{item.parent ? <code>{item.parent}</code> : null}</td> : null}
                  {attributes.map((attribute) => (
                    <td key={attribute.code}>{formatAttribute(item.attributes[attribute.code], attribute.type, locale)}</td>
                  ))}
                  <td>{validity(item)}</td>
                  {hierarchical && !q ? (
                    <td>
                      <button
                        type="button"
                        className="admin-link-button"
                        aria-label={t('admin.referential.open', { label: item.label })}
                        onClick={() => setTrail([...trail, { code: item.code, label: item.label }])}
                      >
                        {t('admin.referential.openShort')}
                      </button>
                    </td>
                  ) : null}
                </tr>
              ))}
            </tbody>
          </table>
          {items.hasNextPage ? (
            <Button variant="secondary" disabled={items.isFetchingNextPage} onClick={() => void items.fetchNextPage()}>
              {t('admin.referential.more')}
            </Button>
          ) : null}
        </>
      )}
    </>
  );
}
