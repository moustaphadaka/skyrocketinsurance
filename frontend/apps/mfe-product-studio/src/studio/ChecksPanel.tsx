import { StatusBadge } from '@skyrocket/design-system';
import type { Locale } from '@skyrocket/i18n';
import { useTranslation } from '@skyrocket/i18n/react';
import { useQuery } from '@tanstack/react-query';
import { useApi } from '../api';
import { QueryError } from './QueryError';

/** Résultat des contrôles automatiques de la définition, constat par constat. */
export function ChecksPanel({ code, number, locale }: { code: string; number: string; locale: Locale }) {
  const { t } = useTranslation();
  const api = useApi();
  const checks = useQuery({
    queryKey: ['studio', 'checks', code, number, locale],
    queryFn: () => api.getProductVersionChecks(code, number),
  });

  if (checks.isPending) {
    return <p role="status">{t('common.loading')}</p>;
  }
  if (checks.isError) {
    return <QueryError error={checks.error} onRetry={() => void checks.refetch()} />;
  }
  return (
    <>
      <p>{t(checks.data.passed ? 'studio.checks.passed' : 'studio.checks.failed')}</p>
      <ul className="studio-checks">
        {checks.data.checks.map((check) => {
          const label = t(`studio.checks.codes.${check.code}`, { defaultValue: check.code });
          return (
            <li key={check.code} aria-label={label}>
              <span className="studio-check-name">{label}</span>
              <StatusBadge tone={check.status === 'PASSED' ? 'success' : 'danger'}>
                {t(`studio.checks.result.${check.status}`)}
              </StatusBadge>
              {check.findings.length > 0 ? (
                <ul>
                  {check.findings.map((finding) => (
                    <li key={`${finding.pointer} ${finding.message}`}>
                      {finding.message} <code>{finding.pointer}</code>
                    </li>
                  ))}
                </ul>
              ) : null}
            </li>
          );
        })}
      </ul>
    </>
  );
}
