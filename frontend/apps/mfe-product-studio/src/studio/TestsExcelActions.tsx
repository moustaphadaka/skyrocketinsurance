import type { VersionWithEtag } from '@skyrocket/api-client';
import { useTranslation } from '@skyrocket/i18n/react';
import { useApi } from '../api';
import { WorkbookActions } from './WorkbookActions';

interface TestsExcelActionsProps {
  code: string;
  number: string;
  etag: string;
  /** Vrai si l'utilisateur peut modifier la définition (gabarit updateDefinition proposé par le serveur). */
  canImport: boolean;
  /** L'éditeur de tarification est ouvert : son enregistrement réécrirait les jeux importés, l'import attend. */
  editing: boolean;
  onImported: (result: VersionWithEtag) => void;
  /** La version a changé depuis sa lecture (412) : la page propose de la recharger. */
  onStale: () => void;
}

/**
 * Devis de référence (§4.3) : export des jeux de tests vers Excel, à tout statut, et, pour qui peut modifier la
 * définition, import d'un classeur qui remplace tous les jeux de tests.
 */
export function TestsExcelActions({ code, number, etag, canImport, editing, onImported, onStale }: TestsExcelActionsProps) {
  const { t } = useTranslation();
  const api = useApi();
  return (
    <WorkbookActions
      labels={{
        group: t('studio.excel.tests.group'),
        export: t('studio.excel.tests.export'),
        import: t('studio.excel.tests.import'),
        file: t('studio.excel.tests.file'),
      }}
      fileName={`${code}-${number}-tests.xlsx`}
      exportWorkbook={() => api.exportPricingTests(code, number)}
      importWorkbook={(file) => api.importPricingTests(code, number, file, etag)}
      importedMessage={(result) =>
        t('studio.excel.tests.imported', { count: result.version.definition.pricing?.tests?.length ?? 0 })
      }
      canImport={canImport}
      importBlocked={editing ? t('studio.excel.tests.closeEditor') : undefined}
      onImported={onImported}
      onStale={onStale}
    />
  );
}
