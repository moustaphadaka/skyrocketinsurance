import type { DocumentReview, DocumentReviewKind } from '@skyrocket/api-client';
import { Button, PageHeader, StatusBadge } from '@skyrocket/design-system';
import type { Locale } from '@skyrocket/i18n';
import { useTranslation } from '@skyrocket/i18n/react';
import { useInfiniteQuery } from '@tanstack/react-query';
import { Link, useSearchParams } from 'react-router';
import { useApi } from './api';
import { dateTime } from './format';

type Queue = 'review' | 'audit';

const KINDS: Record<Queue, DocumentReviewKind> = { review: 'REVIEW', audit: 'AUDIT' };

/** Chemin de la page de revue d'une pièce, relatif au chemin de montage de la console. */
export function reviewPath(review: Pick<DocumentReview, 'quoteId' | 'pieceId'>): string {
  return `/devis/${review.quoteId}/pieces/${review.pieceId}`;
}

function ReviewRow({ review, locale, queue }: { review: DocumentReview; locale: Locale; queue: Queue }) {
  const { t } = useTranslation();
  return (
    <tr>
      <td>
        <Link to={reviewPath(review)} state={{ queue }}>
          {review.label}
        </Link>
      </td>
      <td>{review.partyName ?? t('review.none')}</td>
      <td>{review.quoteReference}</td>
      <td>{review.instruction ?? t('review.none')}</td>
      <td>
        <span>{dateTime(review.dueAt, locale)}</span>
        {review.overdue ? (
          <>
            {' '}
            <StatusBadge tone="danger">{t('review.overdue')}</StatusBadge>
          </>
        ) : null}
      </td>
    </tr>
  );
}

/** Pièces d'une file, par échéance croissante (ordre de l'API), page après page. */
function QueueTable({ queue, locale }: { queue: Queue; locale: Locale }) {
  const { t } = useTranslation();
  const api = useApi();
  const reviews = useInfiniteQuery({
    queryKey: ['document-reviews', queue],
    queryFn: ({ pageParam }) => api.listDocumentReviews(KINDS[queue], pageParam ? { cursor: pageParam } : {}),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
  });

  if (reviews.isPending) {
    return <p role="status">{t('review.loading')}</p>;
  }
  if (reviews.isError) {
    return (
      <p role="alert" className="review-error">
        {t('review.loadFailed')}
      </p>
    );
  }
  const items = reviews.data.pages.flatMap((page) => page.items);
  if (items.length === 0) {
    return <p>{t(`review.empty.${queue}`)}</p>;
  }
  return (
    <>
      <table className="review-table" aria-label={t(`review.tables.${queue}`)}>
        <thead>
          <tr>
            <th scope="col">{t('review.columns.piece')}</th>
            <th scope="col">{t('review.columns.party')}</th>
            <th scope="col">{t('review.columns.quote')}</th>
            <th scope="col">{t('review.columns.instruction')}</th>
            <th scope="col">{t('review.columns.due')}</th>
          </tr>
        </thead>
        <tbody>
          {items.map((review) => (
            <ReviewRow key={review.pieceId} review={review} locale={locale} queue={queue} />
          ))}
        </tbody>
      </table>
      {reviews.hasNextPage ? (
        <Button variant="secondary" disabled={reviews.isFetchingNextPage} onClick={() => void reviews.fetchNextPage()}>
          {t('review.more')}
        </Button>
      ) : null}
    </>
  );
}

/**
 * File de la console de revue (§7.7, §7.8) : « À vérifier » (pièces que l'IA n'a pas validées seule) et « Audit »
 * (validations automatiques tirées pour l'audit), chacune par échéance, la file choisie dans l'adresse (?file=audit).
 */
export function QueuePage({ locale }: { locale: Locale }) {
  const { t } = useTranslation();
  const [params, setParams] = useSearchParams();
  const queue: Queue = params.get('file') === 'audit' ? 'audit' : 'review';
  const queues: Queue[] = ['review', 'audit'];

  return (
    <section>
      <PageHeader title={t('review.title')} subtitle={t('review.subtitle')} />
      <div role="tablist" aria-label={t('review.tabs.label')} className="review-tabs">
        {queues.map((candidate) => (
          <button
            key={candidate}
            type="button"
            role="tab"
            id={`review-tab-${candidate}`}
            aria-selected={candidate === queue}
            aria-controls="review-panel"
            onClick={() => setParams(candidate === 'audit' ? { file: 'audit' } : {})}
          >
            {t(`review.tabs.${candidate}`)}
          </button>
        ))}
      </div>
      <div role="tabpanel" id="review-panel" aria-labelledby={`review-tab-${queue}`}>
        <QueueTable key={queue} queue={queue} locale={locale} />
      </div>
    </section>
  );
}
