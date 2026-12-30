import type { RenewalSummary } from '@skyrocket/api-client';
import { Button, MoneyText, PageHeader } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useInfiniteQuery } from '@tanstack/react-query';
import { Link } from 'react-router';
import { useApi } from '../api';
import { day, messageOf } from '../format';

const PAGE_SIZE = 50;

/** Rôles qui préparent les renouvellements et voient le portefeuille « À renouveler ». */
export const RENEWAL_ROLES: readonly string[] = ['UNDERWRITER', 'TENANT_ADMIN'];

/**
 * Portefeuille « À renouveler » (§5.7) : contrats en vigueur dont l'échéance tombe dans la fenêtre de renouvellement,
 * et propositions ouvertes, dans l'ordre du serveur (jours restants, puis prime TTC décroissante), cinquante par page.
 */
export function RenewalsPage() {
  const { t } = useTranslation();
  const api = useApi();
  const pages = useInfiniteQuery({
    queryKey: ['renewals'],
    queryFn: ({ pageParam }) => api.listRenewals({ ...(pageParam ? { cursor: pageParam } : {}), limit: PAGE_SIZE }),
    initialPageParam: '',
    getNextPageParam: (page) => page.nextCursor ?? undefined,
  });
  const items = pages.data?.pages.flatMap((page) => page.items) ?? [];
  return (
    <>
      <PageHeader title={t('subscription.renewals.title')} subtitle={t('subscription.renewals.subtitle')} />
      {pages.isLoading ? <p role="status">{t('subscription.loading')}</p> : null}
      {pages.isError ? (
        <p role="alert" className="subscription-error">
          {t('subscription.loadFailed', { message: messageOf(pages.error) })}
        </p>
      ) : null}
      {pages.data && items.length === 0 ? <p>{t('subscription.renewals.empty')}</p> : null}
      {items.length > 0 ? <RenewalTable items={items} /> : null}
      {pages.hasNextPage ? (
        <Button variant="secondary" disabled={pages.isFetchingNextPage} onClick={() => void pages.fetchNextPage()}>
          {t('subscription.renewals.more')}
        </Button>
      ) : null}
    </>
  );
}

function RenewalTable({ items }: { items: readonly RenewalSummary[] }) {
  const { t, locale } = useTranslation();
  const daysLeft = (count: number) =>
    count > 0
      ? t('subscription.renewals.daysLeft', { count })
      : count === 0
        ? t('subscription.renewals.dueToday')
        : t('subscription.renewals.overdue', { count: -count });
  return (
    <table className="subscription-table" aria-label={t('subscription.renewals.title')}>
      <thead>
        <tr>
          <th scope="col">{t('subscription.renewals.columns.number')}</th>
          <th scope="col">{t('subscription.renewals.columns.client')}</th>
          <th scope="col">{t('subscription.renewals.columns.product')}</th>
          <th scope="col">{t('subscription.renewals.columns.term')}</th>
          <th scope="col">{t('subscription.renewals.columns.endsOn')}</th>
          <th scope="col">{t('subscription.renewals.columns.daysLeft')}</th>
          <th scope="col">{t('subscription.renewals.columns.total')}</th>
          <th scope="col">{t('subscription.renewals.columns.renewal')}</th>
        </tr>
      </thead>
      <tbody>
        {items.map((item) => (
          <tr key={item.id}>
            <th scope="row">
              <Link to={`/contrats/${item.id}`}>{item.number}</Link>
            </th>
            <td>
              <Link to={`/clients/${item.party.id}`}>{item.party.displayName}</Link>
            </td>
            <td>
              {item.product.name} ({item.product.version})
            </td>
            <td>{t('subscription.policy.renewal.termValue', { term: item.term })}</td>
            <td>{day(item.endsOn, locale)}</td>
            <td>{daysLeft(item.daysLeft)}</td>
            <td>
              <MoneyText money={item.total} locale={locale} />
            </td>
            <td>
              {item.renewal
                ? t('subscription.renewals.proposed', {
                    state: t(`subscription.policy.renewal.states.${item.renewal.state}`),
                    mode: t(`subscription.renewals.modes.${item.renewal.mode}`),
                  })
                : t('subscription.renewals.toPropose')}
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}
