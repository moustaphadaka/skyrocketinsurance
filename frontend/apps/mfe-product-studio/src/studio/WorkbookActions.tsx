import { ApiProblemError, type Problem, type VersionWithEtag } from '@skyrocket/api-client';
import { Button } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useState, type ChangeEvent } from 'react';

export interface WorkbookLabels {
  /** Nom du groupe d'actions. */
  group: string;
  export: string;
  import: string;
  /** Nom accessible du champ de fichier. */
  file: string;
}

interface WorkbookActionsProps {
  labels: WorkbookLabels;
  /** Nom proposé au téléchargement. */
  fileName: string;
  exportWorkbook: () => Promise<Blob>;
  importWorkbook: (file: File) => Promise<VersionWithEtag>;
  /** Message annoncé après un import réussi. */
  importedMessage: (result: VersionWithEtag) => string;
  /** Vrai si l'utilisateur peut modifier la définition (gabarit updateDefinition proposé par le serveur). */
  canImport: boolean;
  /** Raison affichée à la place de l'import quand il est momentanément indisponible. */
  importBlocked?: string | undefined;
  onImported: (result: VersionWithEtag) => void;
  /** La version a changé depuis sa lecture (412) : la page propose de la recharger. */
  onStale: () => void;
}

type Outcome = { kind: 'imported'; message: string } | { kind: 'refused'; problem: Problem | undefined } | { kind: 'exportFailed' };

/**
 * Export d'un classeur Excel (à tout statut) et, pour qui peut modifier la définition, import d'un classeur qui
 * remplace une partie de la définition ; les cellules refusées sont listées avec leur adresse.
 */
export function WorkbookActions({
  labels,
  fileName,
  exportWorkbook,
  importWorkbook,
  importedMessage,
  canImport,
  importBlocked,
  onImported,
  onStale,
}: WorkbookActionsProps) {
  const { t } = useTranslation();
  const [busy, setBusy] = useState(false);
  const [outcome, setOutcome] = useState<Outcome | null>(null);

  async function download() {
    setBusy(true);
    setOutcome(null);
    try {
      const workbook = await exportWorkbook();
      const url = URL.createObjectURL(workbook);
      const link = document.createElement('a');
      link.href = url;
      link.download = fileName;
      link.click();
      URL.revokeObjectURL(url);
    } catch {
      setOutcome({ kind: 'exportFailed' });
    } finally {
      setBusy(false);
    }
  }

  async function upload(event: ChangeEvent<HTMLInputElement>) {
    const input = event.currentTarget;
    const file = input.files?.[0];
    if (!file) {
      return;
    }
    setBusy(true);
    setOutcome(null);
    try {
      const result = await importWorkbook(file);
      onImported(result);
      setOutcome({ kind: 'imported', message: importedMessage(result) });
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
    <div role="group" aria-label={labels.group} className="studio-actions studio-excel">
      <Button variant="secondary" disabled={busy} onClick={() => void download()}>
        {labels.export}
      </Button>
      {canImport && importBlocked ? <p>{importBlocked}</p> : null}
      {canImport && !importBlocked ? (
        <label className="studio-excel-import">
          <span>{labels.import}</span>
          <input
            type="file"
            accept=".xlsx,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            aria-label={labels.file}
            disabled={busy}
            onChange={(event) => void upload(event)}
          />
        </label>
      ) : null}
      <div aria-live="polite">{outcome?.kind === 'imported' ? <p role="status">{outcome.message}</p> : null}</div>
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
