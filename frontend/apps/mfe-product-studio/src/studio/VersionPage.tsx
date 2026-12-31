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
import { ComparisonPanel } from './ComparisonPanel';
import { DefinitionEditor } from './DefinitionEditor';
import { DefinitionView } from './DefinitionView';
import { HistoryPanel } from './HistoryPanel';
import { JurisdictionPackPanel } from './JurisdictionPackPanel';
import { formatDate, formatInstant, localized, STATUS_TONE } from './labels';
import { NewVersionDialog } from './NewVersionDialog';
import { PricingEditor } from './PricingEditor';
import { PricingView } from './PricingView';
import { QueryError } from './QueryError';
import { QuestionnaireEditor } from './QuestionnaireEditor';
import { QuestionnaireView } from './QuestionnaireView';
import { SimulatorPanel } from './SimulatorPanel';
import { TableExcelActions } from './TableExcelActions';
import { TestsExcelActions } from './TestsExcelActions';
import { TestResultsPanel } from './TestResultsPanel';

const TABS = ['definition', 'pricing', 'questionnaire', 'tests', 'simulator', 'comparison', 'checks', 'history'] as const;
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
 * Définition, Tarification, Questionnaire, Tests, Simulateur, Comparaison, Contrôles et Historique.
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
  const [editing, setEditing] = useState(false);
  const [editingPricing, setEditingPricing] = useState(false);
  const [editingQuestionnaire, setEditingQuestionnaire] = useState(false);
  const [newVersion, setNewVersion] = useState(false);
  const ids = useId();

  if (query.isPending) {
    return <p role="status">{t('common.loading')}</p>;
  }
  if (query.isError) {
    return <QueryError error={query.error} onRetry={() => void query.refetch()} />;
  }

  const { version, etag } = query.data;
  const template = openTemplate ? version._templates[openTemplate] : undefined;
  const editTemplate = version._templates.updateDefinition;

  /** Version modifiée par l'utilisateur : elle remplace la version lue, et ce qui en dépend est relu. */
  function changed(result: VersionWithEtag) {
    queryClient.setQueryData(versionKey, result);
    void queryClient.invalidateQueries({ queryKey: ['studio', 'checks', code, number] });
    void queryClient.invalidateQueries({ queryKey: ['studio', 'test-results', code, number] });
    void queryClient.invalidateQueries({ queryKey: ['studio', 'history', code, number] });
    // Toute comparaison où figure ce produit peut changer : la version modifiée sert aussi de référence.
    void queryClient.invalidateQueries({ queryKey: ['studio', 'regression', code] });
    void queryClient.invalidateQueries({ queryKey: ['studio', 'versions'] });
  }

  function done(result: VersionWithEtag) {
    changed(result);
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
      {version.status === 'PUBLISHED' ? (
        <div className="studio-actions">
          <Button variant="secondary" onClick={() => setNewVersion(true)}>
            {t('studio.newVersion.title')}
          </Button>
        </div>
      ) : null}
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
        {tab === 'definition' && editing && editTemplate ? (
          <DefinitionEditor
            version={version}
            etag={etag}
            locale={locale}
            onSaved={changed}
            onReload={async () => (await query.refetch()).data}
            onClose={() => setEditing(false)}
          />
        ) : null}
        {tab === 'definition' && !(editing && editTemplate) ? (
          <>
            {editTemplate ? (
              <div className="studio-actions">
                <Button variant="secondary" onClick={() => setEditing(true)}>
                  {editTemplate.title}
                </Button>
              </div>
            ) : null}
            <DefinitionView definition={version.definition} locale={locale} />
          </>
        ) : null}
        {tab === 'pricing' && editingPricing && editTemplate ? (
          <PricingEditor
            version={version}
            etag={etag}
            locale={locale}
            onSaved={changed}
            onReload={async () => (await query.refetch()).data}
            onClose={() => setEditingPricing(false)}
          />
        ) : null}
        {tab === 'pricing' && !(editingPricing && editTemplate) ? (
          <>
            {editTemplate ? (
              <div className="studio-actions">
                <Button variant="secondary" onClick={() => setEditingPricing(true)}>
                  {t('studio.pricingEditor.open')}
                </Button>
              </div>
            ) : null}
            <PricingView
              definition={version.definition}
              locale={locale}
              tableActions={(table) => (
                <TableExcelActions
                  code={code}
                  number={number}
                  table={table.code}
                  etag={etag}
                  canImport={Boolean(editTemplate)}
                  onImported={changed}
                  onStale={() => setStale(true)}
                />
              )}
            />
            <JurisdictionPackPanel
              jurisdiction={version.jurisdiction}
              date={version.commercialStart ?? undefined}
              locale={locale}
            />
          </>
        ) : null}
        {tab === 'questionnaire' && editingQuestionnaire && editTemplate ? (
          <QuestionnaireEditor
            version={version}
            etag={etag}
            locale={locale}
            onSaved={changed}
            onReload={async () => (await query.refetch()).data}
            onClose={() => setEditingQuestionnaire(false)}
          />
        ) : null}
        {tab === 'questionnaire' && !(editingQuestionnaire && editTemplate) ? (
          <>
            {editTemplate ? (
              <div className="studio-actions">
                <Button variant="secondary" onClick={() => setEditingQuestionnaire(true)}>
                  {t(version.definition.questionnaire ? 'studio.questionnaire.edit' : 'studio.questionnaire.create')}
                </Button>
              </div>
            ) : null}
            <QuestionnaireView
              key={etag}
              definition={version.definition}
              currency={version.currency}
              locale={locale}
            />
          </>
        ) : null}
        {tab === 'tests' ? (
          <TestResultsPanel
            code={code}
            number={number}
            currency={version.currency}
            locale={locale}
            actions={
              <TestsExcelActions
                code={code}
                number={number}
                etag={etag}
                canImport={Boolean(editTemplate)}
                editing={editingPricing}
                onImported={changed}
                onStale={() => setStale(true)}
              />
            }
          />
        ) : null}
        {tab === 'simulator' ? (
          <SimulatorPanel
            key={etag}
            code={code}
            number={number}
            definition={version.definition}
            locale={locale}
          />
        ) : null}
        {tab === 'comparison' ? (
          <ComparisonPanel code={code} number={number} currency={version.currency} locale={locale} />
        ) : null}
        {tab === 'checks' ? <ChecksPanel code={code} number={number} locale={locale} /> : null}
        {tab === 'history' ? <HistoryPanel code={code} number={number} locale={locale} /> : null}
      </div>
      {template ? (
        <ActionDialog
          name={openTemplate ?? undefined}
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
      {newVersion ? <NewVersionDialog code={version.code} basedOn={version.number} onClose={() => setNewVersion(false)} /> : null}
    </>
  );
}
