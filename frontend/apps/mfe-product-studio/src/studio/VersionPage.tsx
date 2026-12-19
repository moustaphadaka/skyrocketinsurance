import type { StudioVersion, VersionWithEtag } from '@skyrocket/api-client';
import { Button, PageHeader, StatusBadge } from '@skyrocket/design-system';
import type { Locale } from '@skyrocket/i18n';
import { useTranslation } from '@skyrocket/i18n/react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { Link, useParams } from 'react-router';
import { useApi } from '../api';
import { ActionDialog } from './ActionDialog';
import { ActionsBar } from './ActionsBar';
import { ChecksPanel } from './ChecksPanel';
import { DefinitionView } from './DefinitionView';
import { HistoryPanel } from './HistoryPanel';
import { formatDate, formatInstant, localized, STATUS_TONE } from './labels';
import { QueryError } from './QueryError';

const TABS = ['definition', 'checks', 'history'] as const;
type Tab = (typeof TABS)[number];

function Approvals({ version, locale }: { version: StudioVersion; locale: Locale }) {
  const { t } = useTranslation();
  const rows: [string, StudioVersion['approvals']['legal']][] = [['legal', version.approvals.legal]];
  if (version.thirdPartyCarrier) {
    rows.push(['carrier', version.approvals.carrier]);
  }
  return (
    <dl className="studio-facts">
      {rows.map(([kind, approval]) => (
        <div key={kind}>
          <dt>{t(`studio.version.approvals.${kind}`)}</dt>
          <dd>
            {approval
              ? t('studio.version.approvals.given', { by: approval.by, at: formatInstant(approval.at, locale) })
              : t('studio.version.approvals.none')}
          </dd>
        </div>
      ))}
      {version.commercialStart ? (
        <div>
          <dt>{t('studio.version.commercialStart')}</dt>
          <dd>{formatDate(version.commercialStart, locale)}</dd>
        </div>
      ) : null}
    </dl>
  );
}

/**
 * Page d'une version : en-tête, actions proposées par le serveur (gabarits HAL-FORMS) et onglets
 * Définition, Contrôles et Historique.
 */
export function VersionPage({ locale }: { locale: Locale }) {
  const { t } = useTranslation();
  const api = useApi();
  const queryClient = useQueryClient();
  const { code = '', version: number = '' } = useParams();
  const versionKey = ['studio', 'version', code, number, locale];
  const query = useQuery({ queryKey: versionKey, queryFn: () => api.getProductVersion(code, number) });
  const [tab, setTab] = useState<Tab>('definition');
  const [openTemplate, setOpenTemplate] = useState<string | null>(null);
  const [stale, setStale] = useState(false);
  const ids = useId();

  if (query.isPending) {
    return <p role="status">{t('common.loading')}</p>;
  }
  if (query.isError) {
    return <QueryError error={query.error} onRetry={() => void query.refetch()} />;
  }

  const { version, etag } = query.data;
  const template = openTemplate ? version._templates[openTemplate] : undefined;

  function done(result: VersionWithEtag) {
    queryClient.setQueryData(versionKey, result);
    void queryClient.invalidateQueries({ queryKey: ['studio', 'checks', code, number] });
    void queryClient.invalidateQueries({ queryKey: ['studio', 'history', code, number] });
    void queryClient.invalidateQueries({ queryKey: ['studio', 'versions'] });
    setOpenTemplate(null);
  }

  async function reload() {
    await query.refetch();
    setStale(false);
  }

  return (
    <>
      <p>
        <Link to="/atelier">← {t('studio.version.back')}</Link>
      </p>
      <PageHeader
        title={localized(version.definition.name, locale) || version.code}
        subtitle={t('studio.version.subtitle', { code: version.code, number: version.number })}
        actions={<StatusBadge tone={STATUS_TONE[version.status]}>{t(`studio.status.${version.status}`)}</StatusBadge>}
      />
      <Approvals version={version} locale={locale} />
      {stale ? (
        <div role="alert" className="sr-remote-error">
          <p>{t('studio.version.stale')}</p>
          <Button variant="secondary" onClick={() => void reload()}>
            {t('studio.version.reload')}
          </Button>
        </div>
      ) : (
        <ActionsBar
          templates={version._templates}
          onOpen={(name) => {
            setOpenTemplate(name);
          }}
        />
      )}
      <div role="tablist" className="studio-tabs">
        {TABS.map((name) => (
          <button
            key={name}
            type="button"
            role="tab"
            id={`${ids}-tab-${name}`}
            aria-controls={`${ids}-panel-${name}`}
            aria-selected={tab === name}
            className="studio-tab"
            onClick={() => setTab(name)}
          >
            {t(`studio.version.tabs.${name}`)}
          </button>
        ))}
      </div>
      <div role="tabpanel" id={`${ids}-panel-${tab}`} aria-labelledby={`${ids}-tab-${tab}`} className="studio-panel">
        {tab === 'definition' ? <DefinitionView definition={version.definition} locale={locale} /> : null}
        {tab === 'checks' ? <ChecksPanel code={code} number={number} locale={locale} /> : null}
        {tab === 'history' ? <HistoryPanel code={code} number={number} locale={locale} /> : null}
      </div>
      {template ? (
        <ActionDialog
          template={template}
          etag={etag}
          onDone={done}
          onStale={() => {
            setStale(true);
            setOpenTemplate(null);
          }}
          onClose={() => setOpenTemplate(null)}
        />
      ) : null}
    </>
  );
}
