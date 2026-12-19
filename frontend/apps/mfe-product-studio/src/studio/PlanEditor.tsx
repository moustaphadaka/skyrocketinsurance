import type { Coverage, Plan } from '@skyrocket/api-client';
import { Button } from '@skyrocket/design-system';
import type { Locale } from '@skyrocket/i18n';
import { useTranslation } from '@skyrocket/i18n/react';
import { bilingual, type DefinitionAction, type Inclusion } from './definition-state';
import { TextField } from './fields';
import { localized } from './labels';

/** Identité d'une formule : code et nom bilingue. */
export function PlanEditor({
  plan,
  index,
  errors,
  dispatch,
}: {
  plan: Plan;
  index: number;
  errors: Map<string, string>;
  dispatch: (action: DefinitionAction) => void;
}) {
  const { t } = useTranslation();
  const at = (path: string) => errors.get(`/plans/${index}/${path}`);
  const update = (changes: Partial<Plan>) => dispatch({ type: 'updatePlan', index, changes });
  return (
    <fieldset className="studio-fieldset">
      <legend>{t('studio.editor.plan', { n: index + 1 })}</legend>
      <div className="studio-grid">
        <TextField label={t('studio.editor.code')} value={plan.code} error={at('code')} onChange={(code) => update({ code })} />
        <TextField
          label={t('studio.editor.nameFr')}
          value={plan.name.fr}
          error={at('name/fr') ?? at('name')}
          onChange={(fr) => update({ name: bilingual(fr, plan.name.en) })}
        />
        <TextField
          label={t('studio.editor.nameEn')}
          value={plan.name.en ?? ''}
          error={at('name/en')}
          onChange={(en) => update({ name: bilingual(plan.name.fr, en) })}
        />
      </div>
      <div className="studio-row-end">
        <Button variant="ghost" onClick={() => dispatch({ type: 'removePlan', index })}>
          {t('studio.editor.removePlan', { n: index + 1 })}
        </Button>
      </div>
    </fieldset>
  );
}

export function planPointers(index: number): string[] {
  return ['code', 'name', 'name/fr', 'name/en'].map((path) => `/plans/${index}/${path}`);
}

/** Matrice formules × garanties : chaque case dit si la garantie est incluse, optionnelle ou absente. */
export function PlanMatrix({
  coverages,
  plans,
  locale,
  dispatch,
}: {
  coverages: Coverage[];
  plans: Plan[];
  locale: Locale;
  dispatch: (action: DefinitionAction) => void;
}) {
  const { t } = useTranslation();
  if (coverages.length === 0 || plans.length === 0) {
    return null;
  }
  const planLabel = (plan: Plan, index: number) =>
    localized(plan.name, locale) || plan.code || t('studio.editor.plan', { n: index + 1 });
  return (
    <table className="studio-table">
      <caption>{t('studio.editor.matrix')}</caption>
      <thead>
        <tr>
          <th scope="col">{t('studio.definition.columns.name')}</th>
          {plans.map((plan, index) => (
            <th scope="col" key={index}>
              {planLabel(plan, index)}
            </th>
          ))}
        </tr>
      </thead>
      <tbody>
        {coverages.map((coverage, coverageIndex) => {
          const coverageLabel =
            localized(coverage.name, locale) || coverage.code || t('studio.editor.coverage', { n: coverageIndex + 1 });
          return (
            <tr key={coverageIndex}>
              <th scope="row">{coverageLabel}</th>
              {plans.map((plan, planIndex) => {
                const inclusion = plan.coverages.find((item) => item.coverageCode === coverage.code)?.inclusion ?? '';
                return (
                  <td key={planIndex}>
                    <select
                      aria-label={`${planLabel(plan, planIndex)} · ${coverageLabel}`}
                      value={inclusion}
                      disabled={coverage.code === ''}
                      onChange={(event) =>
                        dispatch({
                          type: 'setPlanCoverage',
                          planIndex,
                          coverageCode: coverage.code,
                          inclusion: event.target.value === '' ? null : (event.target.value as Inclusion),
                        })
                      }
                    >
                      <option value="">{t('studio.editor.absent')}</option>
                      <option value="INCLUDED">{t('studio.definition.inclusion.INCLUDED')}</option>
                      <option value="OPTIONAL">{t('studio.definition.inclusion.OPTIONAL')}</option>
                    </select>
                  </td>
                );
              })}
            </tr>
          );
        })}
      </tbody>
    </table>
  );
}
