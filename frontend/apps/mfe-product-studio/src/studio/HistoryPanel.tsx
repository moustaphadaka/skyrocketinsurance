import type { HistoryEntry } from '@skyrocket/api-client';
import { Button } from '@skyrocket/design-system';
import type { Locale } from '@skyrocket/i18n';
import { useTranslation } from '@skyrocket/i18n/react';
import { useInfiniteQuery } from '@tanstack/react-query';
import { useApi } from '../api';
import { formatDate, formatInstant } from './labels';
import { QueryError } from './QueryError';

const PAGE_SIZE = 50;

function text(value: unknown): string | undefined {
  return typeof value === 'string' && value !== '' ? value : undefined;
}

/** Détails lisibles d'une entrée : changement de statut, commentaire ou motif, date de commercialisation. */
function Details({ entry, locale }: { entry: HistoryEntry; locale: Locale }) {
  const { t } = useTranslation();
  const from = text(entry.details.from);
  const to = text(entry.details.to);
  const note = text(entry.details.comment) ?? text(entry.details.reason);
  const commercialStart = text(entry.details.commercialStart);
  const parts: string[] = [];
  if (from && to) {
    parts.push(`${t(`studio.status.${from}`, { defaultValue: from })} → ${t(`studio.status.${to}`, { defaultValue: to })}`);
  }
  if (commercialStart) {
    parts.push(t('studio.history.commercialStart', { date: formatDate(commercialStart, locale) }));
  }
  if (note) {
    parts.push(`« ${note} »`);
  }
  return <>{parts.join(' · ')}</>;
}

/**
 * Trace d'une action faite au nom du valideur attendu (ADR-0049) : au nom de qui, pourquoi, et si le contrôle à
 * quatre yeux a été levé.
 */
function OnBehalfNote({ entry }: { entry: HistoryEntry }) {
  const { t } = useTranslation();
  if (entry.details.onBehalf !== true) {
    return null;
  }
  const role = text(entry.details.onBehalfOf) ?? '';
  const of = t(`studio.onBehalf.of.${role}`, { defaultValue: role });
  const lifted = entry.details.fourEyesLifted === true ? ` ${t('studio.history.fourEyesLifted')}` : '';
  return (
    <>
      {' '}
      <span className="studio-on-behalf">
        {t('studio.history.onBehalf', { of, reason: text(entry.details.onBehalfReason) ?? '' })}
        {lifted}
      </span>
    </>
  );
}

/** Historique de la version, lu dans le journal d'audit chaîné, dans l'ordre du journal. */
export function HistoryPanel({ code, number, locale }: { code: string; number: string; locale: Locale }) {
  const { t } = useTranslation();
  const api = useApi();
  const history = useInfiniteQuery({
    queryKey: ['studio', 'history', code, number, locale],
    queryFn: ({ pageParam }) =>
      api.listProductVersionHistory(code, number, { limit: PAGE_SIZE, ...(pageParam ? { cursor: pageParam } : {}) }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (page) => page.nextCursor ?? undefined,
  });

  if (history.isPending) {
    return <p role="status">{t('common.loading')}</p>;
  }
  if (history.isError) {
    return <QueryError error={history.error} onRetry={() => void history.refetch()} />;
  }
  const entries = history.data.pages.flatMap((page) => page.items);
  if (entries.length === 0) {
    return <p>{t('studio.history.empty')}</p>;
  }
  return (
    <>
      <table className="studio-table">
        <thead>
          <tr>
            <th scope="col">{t('studio.history.columns.when')}</th>
            <th scope="col">{t('studio.history.columns.action')}</th>
            <th scope="col">{t('studio.history.columns.actor')}</th>
            <th scope="col">{t('studio.history.columns.details')}</th>
          </tr>
        </thead>
        <tbody>
          {entries.map((entry) => (
            <tr key={entry.sequence}>
              <td>{formatInstant(entry.occurredAt, locale)}</td>
              <td>{t(`studio.history.actions.${entry.action}`, { defaultValue: entry.action })}</td>
              <td>
                {entry.actorName}
                <OnBehalfNote entry={entry} />
              </td>
              <td>
                <Details entry={entry} locale={locale} />
              </td>
            </tr>
          ))}
        </tbody>
      </table>
      {history.hasNextPage ? (
        <Button variant="secondary" disabled={history.isFetchingNextPage} onClick={() => void history.fetchNextPage()}>
          {t('studio.history.more')}
        </Button>
      ) : null}
    </>
  );
}
