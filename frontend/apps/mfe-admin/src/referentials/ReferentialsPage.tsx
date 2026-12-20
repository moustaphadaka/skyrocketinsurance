import { ApiProblemError } from '@skyrocket/api-client';
import { Button, PageHeader, StatusBadge } from '@skyrocket/design-system';
import type { Locale } from '@skyrocket/i18n';
import { useTranslation } from '@skyrocket/i18n/react';
import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router';
import { useApi } from '../api';
import { jurisdictionLabel } from './labels';

/** Référentiels communs (§11.5) : une ligne par liste, avec ses juridictions, leur volume et leur statut. */
export function ReferentialsPage({ locale }: { locale: Locale }) {
  const { t } = useTranslation();
  const api = useApi();
  const referentials = useQuery({
    queryKey: ['admin', 'referentials', locale],
    queryFn: () => api.listReferentials({ limit: 100 }),
  });

  const header = <PageHeader title={t('admin.referentials.title')} subtitle={t('admin.referentials.subtitle')} />;
  if (referentials.isPending) {
    return (
      <>
        {header}
        <p role="status">{t('common.loading')}</p>
      </>
    );
  }
  if (referentials.isError) {
    const problem = referentials.error instanceof ApiProblemError ? referentials.error.problem : undefined;
    return (
      <>
        {header}
        <div role="alert" className="sr-remote-error">
          <strong>{problem?.title ?? referentials.error.message}</strong>
          {problem?.detail ? <p>{problem.detail}</p> : null}
          <Button variant="secondary" onClick={() => void referentials.refetch()}>
            {t('common.retry')}
          </Button>
        </div>
      </>
    );
  }

  return (
    <>
      {header}
      <table className="admin-table">
        <thead>
          <tr>
            <th scope="col">{t('admin.referentials.columns.referential')}</th>
            <th scope="col">{t('admin.referentials.columns.scopes')}</th>
          </tr>
        </thead>
        <tbody>
          {referentials.data.items.map((referential) => (
            <tr key={referential.code}>
              <td>
                <Link to={`/referentiels/${encodeURIComponent(referential.code)}`}>{referential.label}</Link>
                <br />
                <code>{referential.code}</code>
                {referential.description ? <p className="admin-code">{referential.description}</p> : null}
              </td>
              <td>
                {referential.scopes.length === 0 ? (
                  t('admin.referentials.noScope')
                ) : (
                  <ul className="admin-scopes">
                    {referential.scopes.map((scope) => (
                      <li key={scope.jurisdiction}>
                        <span>{jurisdictionLabel(scope.jurisdiction, t)}</span>
                        <span>{t('admin.referentials.items', { count: scope.itemCount })}</span>
                        <StatusBadge tone={scope.status === 'VALIDATED' ? 'success' : 'warning'}>
                          {t(`admin.status.${scope.status}`)}
                        </StatusBadge>
                      </li>
                    ))}
                  </ul>
                )}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </>
  );
}
