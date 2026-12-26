import { Button, PageHeader } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useInfiniteQuery, useQuery } from '@tanstack/react-query';
import { useApi } from '../api';
import { messageOf } from '../format';
import { Section } from '../sections';
import { PolicyTable } from './PolicyTable';

const PAGE_SIZE = 50;

/** Contrats du locataire, les plus récents d'abord, cinquante par page. */
export function PolicyListPage() {
  const { t } = useTranslation();
  const api = useApi();
  const pages = useInfiniteQuery({
    queryKey: ['policies', 'list'],
    queryFn: ({ pageParam }) => api.listPolicies({}, { ...(pageParam ? { cursor: pageParam } : {}), limit: PAGE_SIZE }),
    initialPageParam: '',
    getNextPageParam: (page) => page.nextCursor ?? undefined,
  });
  const items = pages.data?.pages.flatMap((page) => page.items) ?? [];
  return (
    <>
      <PageHeader title={t('subscription.policies.title')} subtitle={t('subscription.policies.subtitle')} />
      {pages.isLoading ? <p role="status">{t('subscription.loading')}</p> : null}
      {pages.isError ? (
        <p role="alert" className="subscription-error">
          {t('subscription.loadFailed', { message: messageOf(pages.error) })}
        </p>
      ) : null}
      {pages.data && items.length === 0 ? <p>{t('subscription.policies.empty')}</p> : null}
      {items.length > 0 ? <PolicyTable items={items} label={t('subscription.policies.title')} /> : null}
      {pages.hasNextPage ? (
        <Button variant="secondary" disabled={pages.isFetchingNextPage} onClick={() => void pages.fetchNextPage()}>
          {t('subscription.policies.more')}
        </Button>
      ) : null}
    </>
  );
}

/** Contrats d'un client, sur sa fiche. */
export function PartyPolicies({ partyId }: { partyId: string }) {
  const { t } = useTranslation();
  const api = useApi();
  const policies = useQuery({
    queryKey: ['policies', 'party', partyId],
    queryFn: () => api.listPolicies({ partyId }, { limit: PAGE_SIZE }),
  });
  return (
    <Section title={t('subscription.policies.partyTitle')}>
      {policies.isLoading ? <p role="status">{t('subscription.loading')}</p> : null}
      {policies.isError ? (
        <p role="alert" className="subscription-error">
          {t('subscription.loadFailed', { message: messageOf(policies.error) })}
        </p>
      ) : null}
      {policies.data && policies.data.items.length === 0 ? <p>{t('subscription.policies.partyEmpty')}</p> : null}
      {policies.data && policies.data.items.length > 0 ? (
        <PolicyTable items={policies.data.items} label={t('subscription.policies.partyTitle')} showParty={false} />
      ) : null}
    </Section>
  );
}
