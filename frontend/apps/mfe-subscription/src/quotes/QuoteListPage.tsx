import type { QuoteStatus } from '@skyrocket/api-client';
import { Button, PageHeader } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useInfiniteQuery, useQuery } from '@tanstack/react-query';
import { useSearchParams } from 'react-router';
import { useApi } from '../api';
import { messageOf } from '../format';
import { Section } from '../sections';
import { QuoteTable } from './QuoteTable';

const STATUSES: readonly QuoteStatus[] = [
  'DRAFT',
  'PRICED',
  'REFERRED',
  'DECLINED',
  'ISSUED',
  'ACCEPTED',
  'TRANSFERRED',
  'READY_TO_BIND',
  'BOUND',
  'EXPIRED',
  'SUPERSEDED',
  'CANCELLED',
];
const PAGE_SIZE = 50;

/** Devis du locataire, les plus récents d'abord ; filtres par état et « Mes devis », gardés dans l'adresse. */
export function QuoteListPage() {
  const { t } = useTranslation();
  const api = useApi();
  const [params, setParams] = useSearchParams();
  const status = STATUSES.find((candidate) => candidate === params.get('etat'));
  const mine = params.get('mes') === '1';
  const pages = useInfiniteQuery({
    queryKey: ['quotes', 'list', status ?? null, mine],
    queryFn: ({ pageParam }) =>
      api.listQuotes(
        { ...(status ? { status: [status] } : {}), ...(mine ? { mine: true } : {}) },
        { ...(pageParam ? { cursor: pageParam } : {}), limit: PAGE_SIZE },
      ),
    initialPageParam: '',
    getNextPageParam: (page) => page.nextCursor ?? undefined,
  });
  const filter = (name: string, value: string | undefined) => {
    const next = new URLSearchParams(params);
    if (value) {
      next.set(name, value);
    } else {
      next.delete(name);
    }
    setParams(next, { replace: true });
  };
  const items = pages.data?.pages.flatMap((page) => page.items) ?? [];

  return (
    <>
      <PageHeader title={t('subscription.quotes.title')} subtitle={t('subscription.quotes.subtitle')} />
      <div className="subscription-row subscription-filters">
        <div className="subscription-field">
          <label>
            {t('subscription.quotes.status')}
            <select value={status ?? ''} onChange={(event) => filter('etat', event.target.value || undefined)}>
              <option value="">{t('subscription.quotes.all')}</option>
              {STATUSES.map((candidate) => (
                <option key={candidate} value={candidate}>
                  {t(`subscription.quote.statuses.${candidate}`)}
                </option>
              ))}
            </select>
          </label>
        </div>
        <label className="subscription-check">
          <input type="checkbox" checked={mine} onChange={(event) => filter('mes', event.target.checked ? '1' : undefined)} />{' '}
          {t('subscription.quotes.mine')}
        </label>
      </div>
      {pages.isLoading ? <p role="status">{t('subscription.loading')}</p> : null}
      {pages.isError ? (
        <p role="alert" className="subscription-error">
          {t('subscription.loadFailed', { message: messageOf(pages.error) })}
        </p>
      ) : null}
      {pages.data && items.length === 0 ? <p>{t('subscription.quotes.empty')}</p> : null}
      {items.length > 0 ? <QuoteTable items={items} label={t('subscription.quotes.title')} /> : null}
      {pages.hasNextPage ? (
        <Button variant="secondary" disabled={pages.isFetchingNextPage} onClick={() => void pages.fetchNextPage()}>
          {t('subscription.quotes.more')}
        </Button>
      ) : null}
    </>
  );
}

/** Devis d'un client, sur sa fiche. */
export function PartyQuotes({ partyId }: { partyId: string }) {
  const { t } = useTranslation();
  const api = useApi();
  const quotes = useQuery({
    queryKey: ['quotes', 'party', partyId],
    queryFn: () => api.listQuotes({ party: partyId }, { limit: PAGE_SIZE }),
  });
  return (
    <Section title={t('subscription.quotes.partyTitle')}>
      {quotes.isLoading ? <p role="status">{t('subscription.loading')}</p> : null}
      {quotes.isError ? (
        <p role="alert" className="subscription-error">
          {t('subscription.loadFailed', { message: messageOf(quotes.error) })}
        </p>
      ) : null}
      {quotes.data && quotes.data.items.length === 0 ? <p>{t('subscription.quotes.partyEmpty')}</p> : null}
      {quotes.data && quotes.data.items.length > 0 ? (
        <QuoteTable items={quotes.data.items} label={t('subscription.quotes.partyTitle')} showParty={false} />
      ) : null}
    </Section>
  );
}
