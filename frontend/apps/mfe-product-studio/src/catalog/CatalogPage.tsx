import { ApiProblemError, type CatalogVersionStatus } from '@skyrocket/api-client';
import { Button, PageHeader, StatusBadge, type StatusTone } from '@skyrocket/design-system';
import type { Locale } from '@skyrocket/i18n';
import { useInfiniteQuery } from '@tanstack/react-query';
import { useTranslation } from '@skyrocket/i18n/react';
import { useApi } from '../api';

const PAGE_SIZE = 50;

const STATUS_TONE: Record<CatalogVersionStatus, StatusTone> = {
  PUBLISHED: 'success',
  SUSPENDED: 'warning',
  RETIRED: 'neutral',
};

/** Date du calendrier (AAAA-MM-JJ) écrite sans conversion de fuseau horaire. */
function formatDate(isoDate: string, locale: Locale): string {
  return new Intl.DateTimeFormat(locale, { dateStyle: 'medium', timeZone: 'UTC' }).format(new Date(`${isoDate}T00:00:00Z`));
}

/** Catalogue des produits publiés du locataire (§4.4) : point de départ de la souscription. */
export function CatalogPage({ locale }: { locale: Locale }) {
  const { t } = useTranslation();
  const api = useApi();
  const catalog = useInfiniteQuery({
    queryKey: ['catalog', 'products', locale],
    queryFn: ({ pageParam }) => api.listCatalogProducts({ limit: PAGE_SIZE, ...(pageParam ? { cursor: pageParam } : {}) }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (page) => page.nextCursor ?? undefined,
  });

  const header = <PageHeader title={t('studio.catalog.title')} subtitle={t('studio.catalog.subtitle')} />;

  if (catalog.isPending) {
    return (
      <>
        {header}
        <p role="status">{t('common.loading')}</p>
      </>
    );
  }
  if (catalog.isError) {
    const problem = catalog.error instanceof ApiProblemError ? catalog.error.problem : undefined;
    return (
      <>
        {header}
        <div role="alert" className="sr-remote-error">
          <strong>{problem?.title ?? catalog.error.message}</strong>
          {problem?.detail ? <p>{problem.detail}</p> : null}
          <Button variant="secondary" onClick={() => void catalog.refetch()}>
            {t('common.retry')}
          </Button>
        </div>
      </>
    );
  }

  const products = catalog.data.pages.flatMap((page) => page.items);
  return (
    <>
      {header}
      {products.length === 0 ? (
        <p>{t('studio.catalog.empty')}</p>
      ) : (
        <table className="studio-table">
          <thead>
            <tr>
              <th scope="col">{t('studio.catalog.columns.product')}</th>
              <th scope="col">{t('studio.catalog.columns.code')}</th>
              <th scope="col">{t('studio.catalog.columns.lineOfBusiness')}</th>
              <th scope="col">{t('studio.catalog.columns.jurisdiction')}</th>
              <th scope="col">{t('studio.catalog.columns.version')}</th>
              <th scope="col">{t('studio.catalog.columns.status')}</th>
              <th scope="col">{t('studio.catalog.columns.commercialStart')}</th>
            </tr>
          </thead>
          <tbody>
            {products.map((product) => (
              <tr key={product.code}>
                <td>{product.name}</td>
                <td>
                  <code>{product.code}</code>
                </td>
                <td>{t(`studio.lineOfBusiness.${product.lineOfBusiness}`, { defaultValue: product.lineOfBusiness })}</td>
                <td>{product.jurisdiction}</td>
                <td>{product.currentVersion.number}</td>
                <td>
                  <StatusBadge tone={STATUS_TONE[product.currentVersion.status]}>
                    {t(`studio.status.${product.currentVersion.status}`)}
                  </StatusBadge>
                </td>
                <td>{formatDate(product.currentVersion.commercialStart, locale)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      {catalog.hasNextPage ? (
        <Button variant="secondary" disabled={catalog.isFetchingNextPage} onClick={() => void catalog.fetchNextPage()}>
          {t('studio.catalog.more')}
        </Button>
      ) : null}
    </>
  );
}
