import { ApiProblemError, type PricingModel, type StudioVersion, type VersionWithEtag } from '@skyrocket/api-client';
import { Button } from '@skyrocket/design-system';
import type { Locale } from '@skyrocket/i18n';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation } from '@tanstack/react-query';
import { useReducer, useState, type FormEvent } from 'react';
import { useApi } from '../api';
import { ChecksPanel } from './ChecksPanel';
import { fieldErrors } from './fields';
import { emptyPricing, emptyTable, emptyVariable, pricingReducer } from './pricing-state';
import { TableEditor, tablePointers } from './TableEditor';
import { VariableEditor, variablePointers } from './VariableEditor';

interface PricingEditorProps {
  version: StudioVersion;
  etag: string;
  locale: Locale;
  onSaved: (result: VersionWithEtag) => void;
  /** Relit la version ; renvoie la version relue, ou undefined si la lecture échoue. */
  onReload: () => Promise<VersionWithEtag | undefined>;
  onClose: () => void;
}

function pricingOf(version: StudioVersion): PricingModel {
  return version.definition.pricing ?? emptyPricing();
}

function shownPointers(pricing: PricingModel): Set<string> {
  const pointers: string[] = [];
  (pricing.variables ?? []).forEach((variable, index) => pointers.push(...variablePointers(variable, index)));
  (pricing.tables ?? []).forEach((table, index) => pointers.push(...tablePointers(table, index)));
  return new Set(pointers);
}

/**
 * Éditeur du modèle tarifaire d'un brouillon : variables et tables de décision. « Enregistrer »
 * envoie la définition lue avec le modèle édité et l'ETag ; une erreur 400 s'affiche à côté du
 * champ que désigne son pointeur ; une version modifiée ailleurs (412) n'est rechargée qu'à la demande.
 */
export function PricingEditor({ version, etag, locale, onSaved, onReload, onClose }: PricingEditorProps) {
  const { t } = useTranslation();
  const api = useApi();
  const [pricing, dispatch] = useReducer(pricingReducer, version, pricingOf);
  const [saved, setSaved] = useState(false);
  const save = useMutation({
    mutationFn: () =>
      api.updateProductDefinition(version.code, version.number, { ...version.definition, pricing }, etag),
    onSuccess: (result) => {
      dispatch({ type: 'reset', pricing: pricingOf(result.version) });
      setSaved(true);
      onSaved(result);
    },
  });

  const problem = save.error instanceof ApiProblemError ? save.error.problem : undefined;
  const stale = problem?.status === 412;
  const errors = fieldErrors(problem);
  const shown = shownPointers(pricing);
  const unplaced = [...errors.entries()].filter(([pointer]) => !shown.has(pointer));
  const variables = pricing.variables ?? [];
  const tables = pricing.tables ?? [];

  function submit(event: FormEvent) {
    event.preventDefault();
    setSaved(false);
    save.mutate();
  }

  async function reload() {
    const fresh = await onReload();
    if (fresh) {
      dispatch({ type: 'reset', pricing: pricingOf(fresh.version) });
      save.reset();
    }
  }

  return (
    <form aria-label={t('studio.pricingEditor.formLabel')} className="studio-editor" onSubmit={submit} noValidate>
      {stale ? (
        <div role="alert" className="sr-remote-error">
          <p>{t('studio.editor.stale')}</p>
          <Button variant="secondary" onClick={() => void reload()}>
            {t('studio.version.reload')}
          </Button>
        </div>
      ) : save.isError ? (
        <div role="alert" className="sr-remote-error">
          <strong>{problem?.title ?? t('studio.dialog.networkError')}</strong>
          {problem?.detail ? <p>{problem.detail}</p> : null}
          {unplaced.length > 0 ? (
            <ul>
              {unplaced.map(([pointer, message]) => (
                <li key={pointer}>
                  {message} <code>{pointer}</code>
                </li>
              ))}
            </ul>
          ) : null}
        </div>
      ) : null}

      <h3>{t('studio.pricing.variables')}</h3>
      {variables.map((variable, index) => (
        <VariableEditor key={index} variable={variable} index={index} errors={errors} dispatch={dispatch} />
      ))}
      <Button variant="secondary" onClick={() => dispatch({ type: 'addVariable', variable: emptyVariable() })}>
        {t('studio.pricingEditor.addVariable')}
      </Button>

      <h3>{t('studio.pricing.tables')}</h3>
      {tables.map((table, index) => (
        <TableEditor key={index} table={table} index={index} variables={variables} errors={errors} dispatch={dispatch} />
      ))}
      <Button variant="secondary" onClick={() => dispatch({ type: 'addTable', table: emptyTable() })}>
        {t('studio.pricingEditor.addTable')}
      </Button>

      <div className="studio-dialog-buttons">
        <Button type="submit" disabled={save.isPending}>
          {t('studio.editor.save')}
        </Button>
        <Button variant="ghost" onClick={onClose}>
          {t('studio.editor.close')}
        </Button>
        {saved ? <p role="status">{t('studio.pricingEditor.saved')}</p> : null}
      </div>

      <h3>{t('studio.version.tabs.checks')}</h3>
      <ChecksPanel code={version.code} number={version.number} locale={locale} />
    </form>
  );
}
