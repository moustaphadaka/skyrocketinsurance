import { ApiProblemError, type Problem, type ReferentialScope } from '@skyrocket/api-client';
import { Button } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useState, type ChangeEvent } from 'react';
import { useApi } from '../api';

interface ReferentialExcelProps {
  code: string;
  jurisdiction: string;
  /** Révision lue de la portée (0 si la juridiction n'a pas encore d'éléments), envoyée en If-Match. */
  revision: number;
  canImport: boolean;
  onImported: (scope: ReferentialScope) => void;
  /** La liste a changé depuis sa lecture (412) : la page la recharge. */
  onStale: () => void;
}

type Outcome =
  | { kind: 'imported'; scope: ReferentialScope }
  | { kind: 'refused'; problem: Problem | undefined }
  | { kind: 'stale' }
  | { kind: 'exportFailed' };

/**
 * Export du classeur d'une juridiction (à tous) et, pour l'administrateur de la plateforme, import d'un classeur qui
 * en remplace les éléments ; les cellules refusées sont listées avec leur adresse.
 */
export function ReferentialExcel({ code, jurisdiction, revision, canImport, onImported, onStale }: ReferentialExcelProps) {
  const { t } = useTranslation();
  const api = useApi();
  const [busy, setBusy] = useState(false);
  const [outcome, setOutcome] = useState<Outcome | null>(null);

  async function exportWorkbook() {
    setBusy(true);
    setOutcome(null);
    try {
      const workbook = await api.exportReferential(code, jurisdiction);
      const url = URL.createObjectURL(workbook);
      const link = document.createElement('a');
      link.href = url;
      link.download = `${code}-${jurisdiction === '*' ? 'ALL' : jurisdiction}.xlsx`;
      link.click();
      URL.revokeObjectURL(url);
    } catch {
      setOutcome({ kind: 'exportFailed' });
    } finally {
      setBusy(false);
    }
  }

  async function importWorkbook(event: ChangeEvent<HTMLInputElement>) {
    const input = event.currentTarget;
    const file = input.files?.[0];
    if (!file) {
      return;
    }
    setBusy(true);
    setOutcome(null);
    try {
      const scope = await api.importReferential(code, jurisdiction, file, revision);
      onImported(scope);
      setOutcome({ kind: 'imported', scope });
    } catch (error) {
      const problem = error instanceof ApiProblemError ? error.problem : undefined;
      if (problem?.status === 412) {
        onStale();
        setOutcome({ kind: 'stale' });
      } else {
        setOutcome({ kind: 'refused', problem });
      }
    } finally {
      input.value = '';
      setBusy(false);
    }
  }

  return (
    <div role="group" aria-label={t('admin.referential.excel')} className="admin-actions">
      <Button variant="secondary" disabled={busy} onClick={() => void exportWorkbook()}>
        {t('admin.referential.export')}
      </Button>
      {canImport ? (
        <label className="admin-field admin-excel-import">
          <span>{t('admin.referential.import')}</span>
          <input
            type="file"
            accept=".xlsx,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            aria-label={t('admin.referential.file')}
            disabled={busy}
            onChange={(event) => void importWorkbook(event)}
          />
        </label>
      ) : null}
      <div aria-live="polite">
        {outcome?.kind === 'imported' ? (
          <p role="status">
            {t('admin.referential.imported', { count: outcome.scope.itemCount, revision: outcome.scope.revision })}
          </p>
        ) : null}
      </div>
      {outcome?.kind === 'refused' ? (
        <div role="alert" className="sr-remote-error">
          <p>{t('admin.referential.refused')}</p>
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
      {outcome?.kind === 'stale' ? (
        <div role="alert" className="sr-remote-error">
          <p>{t('admin.referential.stale')}</p>
        </div>
      ) : null}
      {outcome?.kind === 'exportFailed' ? (
        <div role="alert" className="sr-remote-error">
          <p>{t('admin.referential.exportFailed')}</p>
        </div>
      ) : null}
    </div>
  );
}
