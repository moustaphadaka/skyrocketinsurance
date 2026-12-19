import { ApiProblemError, type Problem, type VersionWithEtag } from '@skyrocket/api-client';
import { Button } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useState, type ChangeEvent } from 'react';
import { useApi } from '../api';

interface TableExcelActionsProps {
  code: string;
  number: string;
  table: string;
  etag: string;
  /** Vrai si l'utilisateur peut modifier la définition (gabarit updateDefinition proposé par le serveur). */
  canImport: boolean;
  onImported: (result: VersionWithEtag) => void;
  /** La version a changé depuis sa lecture (412) : la page propose de la recharger. */
  onStale: () => void;
}

type Outcome = { kind: 'imported'; rows: number } | { kind: 'refused'; problem: Problem | undefined } | { kind: 'exportFailed' };

/**
 * Export d'une table de décision vers Excel (à tout statut) et, pour qui peut modifier la définition, import d'un
 * classeur qui remplace la table (§4.3) ; les cellules refusées sont listées avec leur adresse.
 */
export function TableExcelActions({ code, number, table, etag, canImport, onImported, onStale }: TableExcelActionsProps) {
  const { t } = useTranslation();
  const api = useApi();
  const [busy, setBusy] = useState(false);
  const [outcome, setOutcome] = useState<Outcome | null>(null);

  async function exportTable() {
    setBusy(true);
    setOutcome(null);
    try {
      const workbook = await api.exportDecisionTable(code, number, table);
      const url = URL.createObjectURL(workbook);
      const link = document.createElement('a');
      link.href = url;
      link.download = `${code}-${number}-${table}.xlsx`;
      link.click();
      URL.revokeObjectURL(url);
    } catch {
      setOutcome({ kind: 'exportFailed' });
    } finally {
      setBusy(false);
    }
  }

  async function importTable(event: ChangeEvent<HTMLInputElement>) {
    const input = event.currentTarget;
    const file = input.files?.[0];
    if (!file) {
      return;
    }
    setBusy(true);
    setOutcome(null);
    try {
      const result = await api.importDecisionTable(code, number, table, file, etag);
      const rows = result.version.definition.pricing?.tables?.find((candidate) => candidate.code === table)?.rows?.length ?? 0;
      onImported(result);
      setOutcome({ kind: 'imported', rows });
    } catch (error) {
      const problem = error instanceof ApiProblemError ? error.problem : undefined;
      if (problem?.status === 412) {
        onStale();
      } else {
        setOutcome({ kind: 'refused', problem });
      }
    } finally {
      input.value = '';
      setBusy(false);
    }
  }

  return (
    <div role="group" aria-label={t('studio.excel.group', { table })} className="studio-actions studio-excel">
      <Button variant="secondary" disabled={busy} onClick={() => void exportTable()}>
        {t('studio.excel.export')}
      </Button>
      {canImport ? (
        <label className="studio-excel-import">
          <span>{t('studio.excel.import')}</span>
          <input
            type="file"
            accept=".xlsx,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            aria-label={t('studio.excel.file', { table })}
            disabled={busy}
            onChange={(event) => void importTable(event)}
          />
        </label>
      ) : null}
      <div aria-live="polite">
        {outcome?.kind === 'imported' ? (
          <p role="status">{t('studio.excel.imported', { table, count: outcome.rows })}</p>
        ) : null}
      </div>
      {outcome?.kind === 'refused' ? (
        <div role="alert" className="sr-remote-error">
          <p>{t('studio.excel.refused')}</p>
          {outcome.problem?.errors?.length ? (
            <ul>
              {outcome.problem.errors.map((violation, index) => (
                <li key={index}>{violation.message}</li>
              ))}
            </ul>
          ) : outcome.problem?.detail ? (
            <p>{outcome.problem.detail}</p>
          ) : null}
        </div>
      ) : null}
      {outcome?.kind === 'exportFailed' ? (
        <div role="alert" className="sr-remote-error">
          <p>{t('studio.excel.exportFailed')}</p>
        </div>
      ) : null}
    </div>
  );
}
