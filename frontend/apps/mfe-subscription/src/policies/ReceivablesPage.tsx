import type { Receivable } from '@skyrocket/api-client';
import { Button, MoneyText, PageHeader } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useInfiniteQuery } from '@tanstack/react-query';
import { Link } from 'react-router';
import { useApi } from '../api';
import { day, messageOf } from '../format';

const PAGE_SIZE = 50;

/** Rôles qui suivent les impayés et voient le portefeuille « Impayés ». */
export const RECEIVABLE_ROLES: readonly string[] = ['UNDERWRITER', 'TENANT_ADMIN'];

/**
 * Portefeuille « Impayés » (§5.7, §5.11) : échéances de prime passées des contrats en vigueur ou suspendus, dans
 * l'ordre du serveur (les plus en retard d'abord, puis les montants les plus élevés), avec l'étape de la procédure de
 * non-paiement et la suivante, cinquante par page.
 */
export function ReceivablesPage() {
  const { t } = useTranslation();
  const api = useApi();
  const pages = useInfiniteQuery({
    queryKey: ['receivables'],
    queryFn: ({ pageParam }) => api.listReceivables({ ...(pageParam ? { cursor: pageParam } : {}), limit: PAGE_SIZE }),
    initialPageParam: '',
    getNextPageParam: (page) => page.nextCursor ?? undefined,
  });
  const items = pages.data?.pages.flatMap((page) => page.items) ?? [];
  return (
    <>
      <PageHeader title={t('subscription.receivables.title')} subtitle={t('subscription.receivables.subtitle')} />
      {pages.isLoading ? <p role="status">{t('subscription.loading')}</p> : null}
      {pages.isError ? (
        <p role="alert" className="subscription-error">
          {t('subscription.loadFailed', { message: messageOf(pages.error) })}
        </p>
      ) : null}
      {pages.data && items.length === 0 ? <p>{t('subscription.receivables.empty')}</p> : null}
      {items.length > 0 ? <ReceivableTable items={items} /> : null}
      {pages.hasNextPage ? (
        <Button variant="secondary" disabled={pages.isFetchingNextPage} onClick={() => void pages.fetchNextPage()}>
          {t('subscription.receivables.more')}
        </Button>
      ) : null}
    </>
  );
}

function ReceivableTable({ items }: { items: readonly Receivable[] }) {
  const { t, locale } = useTranslation();
  const invoiceOf = (item: Receivable) =>
    item.invoice.instalment !== undefined && item.invoice.instalments !== undefined
      ? t('subscription.receivables.invoiceOf', {
          number: item.invoice.number,
          instalment: item.invoice.instalment,
          instalments: item.invoice.instalments,
        })
      : item.invoice.number;
  const nextOf = (item: Receivable) =>
    item.nextStep && item.nextStepOn
      ? t(`subscription.receivables.nextSteps.${item.nextStep}`, { date: day(item.nextStepOn, locale) })
      : t('subscription.receivables.noNextStep');
  return (
    <table className="subscription-table" aria-label={t('subscription.receivables.title')}>
      <thead>
        <tr>
          <th scope="col">{t('subscription.receivables.columns.number')}</th>
          <th scope="col">{t('subscription.receivables.columns.client')}</th>
          <th scope="col">{t('subscription.receivables.columns.invoice')}</th>
          <th scope="col">{t('subscription.receivables.columns.dueDate')}</th>
          <th scope="col">{t('subscription.receivables.columns.daysOverdue')}</th>
          <th scope="col">{t('subscription.receivables.columns.total')}</th>
          <th scope="col">{t('subscription.receivables.columns.stage')}</th>
          <th scope="col">{t('subscription.receivables.columns.next')}</th>
        </tr>
      </thead>
      <tbody>
        {items.map((item) => (
          <tr key={item.invoice.id}>
            <th scope="row">
              <Link to={`/contrats/${item.policy.id}`}>{item.policy.number}</Link>
            </th>
            <td>
              <Link to={`/clients/${item.party.id}`}>{item.party.displayName}</Link>
            </td>
            <td>{invoiceOf(item)}</td>
            <td>{day(item.dueDate, locale)}</td>
            <td>{t('subscription.receivables.daysOverdue', { count: item.daysOverdue })}</td>
            <td>
              <MoneyText money={item.total} locale={locale} />
            </td>
            <td>{t(`subscription.receivables.stages.${item.stage}`)}</td>
            <td>{nextOf(item)}</td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}
