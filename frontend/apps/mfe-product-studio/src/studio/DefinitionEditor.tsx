import { ApiProblemError, type ProductDefinition, type StudioVersion, type VersionWithEtag } from '@skyrocket/api-client';
import { Button } from '@skyrocket/design-system';
import type { Locale } from '@skyrocket/i18n';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation } from '@tanstack/react-query';
import { useReducer, useState, type FormEvent } from 'react';
import { useApi } from '../api';
import { ChecksPanel } from './ChecksPanel';
import { CoverageEditor, coveragePointers } from './CoverageEditor';
import { bilingual, definitionReducer, emptyCoverage, emptyPlan } from './definition-state';
import { fieldErrors, TextField } from './fields';
import { PlanEditor, PlanMatrix, planPointers } from './PlanEditor';

interface DefinitionEditorProps {
  version: StudioVersion;
  etag: string;
  locale: Locale;
  onSaved: (result: VersionWithEtag) => void;
  /** Relit la version ; renvoie la version relue, ou undefined si la lecture échoue. */
  onReload: () => Promise<VersionWithEtag | undefined>;
  onClose: () => void;
}

function definitionPointers(definition: ProductDefinition): Set<string> {
  const pointers = ['/name', '/name/fr', '/name/en', '/description', '/description/fr', '/description/en'];
  definition.coverages.forEach((coverage, index) => pointers.push(...coveragePointers(coverage, index)));
  definition.plans.forEach((_, index) => pointers.push(...planPointers(index)));
  return new Set(pointers);
}

/**
 * Éditeur de la définition d'un brouillon. « Enregistrer » envoie la définition entière avec l'ETag
 * lu ; une erreur 400 s'affiche à côté du champ que désigne son pointeur ; une version modifiée
 * ailleurs (412) n'est rechargée qu'à la demande, pour ne pas perdre la saisie par surprise.
 */
export function DefinitionEditor({ version, etag, locale, onSaved, onReload, onClose }: DefinitionEditorProps) {
  const { t } = useTranslation();
  const api = useApi();
  const [definition, dispatch] = useReducer(definitionReducer, version.definition);
  const [saved, setSaved] = useState(false);
  const save = useMutation({
    mutationFn: () => api.updateProductDefinition(version.code, version.number, definition, etag),
    onSuccess: (result) => {
      dispatch({ type: 'reset', definition: result.version.definition });
      setSaved(true);
      onSaved(result);
    },
  });

  const problem = save.error instanceof ApiProblemError ? save.error.problem : undefined;
  const stale = problem?.status === 412;
  const errors = fieldErrors(problem);
  const shown = definitionPointers(definition);
  const unplaced = [...errors.entries()].filter(([pointer]) => !shown.has(pointer));

  function submit(event: FormEvent) {
    event.preventDefault();
    setSaved(false);
    save.mutate();
  }

  async function reload() {
    const fresh = await onReload();
    if (fresh) {
      dispatch({ type: 'reset', definition: fresh.version.definition });
      save.reset();
    }
  }

  return (
    <form aria-label={t('studio.editor.formLabel')} className="studio-editor" onSubmit={submit} noValidate>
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

      <fieldset className="studio-fieldset">
        <legend>{t('studio.editor.general')}</legend>
        <div className="studio-grid">
          <TextField
            label={t('studio.editor.nameFr')}
            value={definition.name.fr}
            error={errors.get('/name/fr') ?? errors.get('/name')}
            onChange={(fr) => dispatch({ type: 'setName', name: bilingual(fr, definition.name.en) })}
          />
          <TextField
            label={t('studio.editor.nameEn')}
            value={definition.name.en ?? ''}
            error={errors.get('/name/en')}
            onChange={(en) => dispatch({ type: 'setName', name: bilingual(definition.name.fr, en) })}
          />
          <TextField
            label={t('studio.editor.descriptionFr')}
            value={definition.description?.fr ?? ''}
            error={errors.get('/description/fr') ?? errors.get('/description')}
            onChange={(fr) =>
              dispatch({
                type: 'setDescription',
                description: fr || definition.description?.en ? bilingual(fr, definition.description?.en) : undefined,
              })
            }
          />
          <TextField
            label={t('studio.editor.descriptionEn')}
            value={definition.description?.en ?? ''}
            error={errors.get('/description/en')}
            onChange={(en) =>
              dispatch({
                type: 'setDescription',
                description: en || definition.description?.fr ? bilingual(definition.description?.fr ?? '', en) : undefined,
              })
            }
          />
        </div>
      </fieldset>

      <h3>{t('studio.definition.coverages')}</h3>
      {definition.coverages.map((coverage, index) => (
        <CoverageEditor
          key={index}
          coverage={coverage}
          index={index}
          currency={version.currency}
          locale={locale}
          errors={errors}
          dispatch={dispatch}
        />
      ))}
      <Button variant="secondary" onClick={() => dispatch({ type: 'addCoverage', coverage: emptyCoverage() })}>
        {t('studio.editor.addCoverage')}
      </Button>

      <h3>{t('studio.definition.plans')}</h3>
      {definition.plans.map((plan, index) => (
        <PlanEditor key={index} plan={plan} index={index} errors={errors} dispatch={dispatch} />
      ))}
      <Button variant="secondary" onClick={() => dispatch({ type: 'addPlan', plan: emptyPlan() })}>
        {t('studio.editor.addPlan')}
      </Button>
      <PlanMatrix coverages={definition.coverages} plans={definition.plans} locale={locale} dispatch={dispatch} />

      <div className="studio-dialog-buttons">
        <Button type="submit" disabled={save.isPending}>
          {t('studio.editor.save')}
        </Button>
        <Button variant="ghost" onClick={onClose}>
          {t('studio.editor.close')}
        </Button>
        {saved ? <p role="status">{t('studio.editor.saved')}</p> : null}
      </div>

      <h3>{t('studio.version.tabs.checks')}</h3>
      <ChecksPanel code={version.code} number={version.number} locale={locale} />
    </form>
  );
}
