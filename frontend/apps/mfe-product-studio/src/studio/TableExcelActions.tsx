import type { VersionWithEtag } from '@skyrocket/api-client';
import { useTranslation } from '@skyrocket/i18n/react';
import { useApi } from '../api';
import { WorkbookActions } from './WorkbookActions';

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

/**
 * Export d'une table de décision vers Excel (à tout statut) et, pour qui peut modifier la définition, import d'un
 * classeur qui remplace la table (§4.3) ; les cellules refusées sont listées avec leur adresse.
 */
export function TableExcelActions({ code, number, table, etag, canImport, onImported, onStale }: TableExcelActionsProps) {
  const { t } = useTranslation();
  const api = useApi();
  return (
    <WorkbookActions
      labels={{
        group: t('studio.excel.group', { table }),
        export: t('studio.excel.export'),
        import: t('studio.excel.import'),
        file: t('studio.excel.file', { table }),
      }}
      fileName={`${code}-${number}-${table}.xlsx`}
      exportWorkbook={() => api.exportDecisionTable(code, number, table)}
      importWorkbook={(file) => api.importDecisionTable(code, number, table, file, etag)}
      importedMessage={(result) =>
        t('studio.excel.imported', {
          table,
          count: result.version.definition.pricing?.tables?.find((candidate) => candidate.code === table)?.rows?.length ?? 0,
        })
      }
      canImport={canImport}
      onImported={onImported}
      onStale={onStale}
    />
  );
}
