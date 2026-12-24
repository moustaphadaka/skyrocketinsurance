import {
  ApiProblemError,
  type PricingVariable,
  type Questionnaire,
  type QuestionnaireCondition,
  type QuestionnaireQuestion,
  type QuestionnaireStep,
  type StudioVersion,
  type VersionWithEtag,
} from '@skyrocket/api-client';
import { Button } from '@skyrocket/design-system';
import type { Locale } from '@skyrocket/i18n';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation } from '@tanstack/react-query';
import { useReducer, useState, type Dispatch, type FormEvent } from 'react';
import { useApi } from '../api';
import { bilingual } from './definition-state';
import { CheckboxField, CommaListField, fieldErrors, SelectField, TextField } from './fields';
import {
  emptyOption,
  emptyQuestion,
  emptyStep,
  PURPOSES,
  QUESTION_TYPES,
  questionnaireForSave,
  questionnaireFromVariables,
  questionnaireReducer,
  type QuestionnaireAction,
} from './questionnaire-state';

interface QuestionnaireEditorProps {
  version: StudioVersion;
  etag: string;
  locale: Locale;
  onSaved: (result: VersionWithEtag) => void;
  /** Relit la version ; renvoie la version relue, ou undefined si la lecture échoue. */
  onReload: () => Promise<VersionWithEtag | undefined>;
  onClose: () => void;
}

const STEP_FIELDS = ['code', 'title', 'title/fr', 'title/en', 'purpose'];
const QUESTION_FIELDS = [
  'code', 'step', 'type', 'label', 'label/fr', 'label/en', 'help', 'help/fr', 'help/en', 'variable', 'required',
  'contractual', 'options', 'minimum', 'maximum', 'maxLength', 'showIf', 'showIf/0', 'showIf/0/question',
  'showIf/0/values', 'showIf/0/minimum', 'showIf/0/maximum',
];

/** Questionnaire de la version, ou celui que donnent ses variables tarifaires quand elle n'en a pas. */
function questionnaireOf(version: StudioVersion): Questionnaire {
  return version.definition.questionnaire ?? questionnaireFromVariables(version.definition.pricing);
}

function shownPointers(questionnaire: Questionnaire): Set<string> {
  const pointers = ['/questionnaire', '/questionnaire/steps', '/questionnaire/questions'];
  questionnaire.steps.forEach((_, index) => {
    const at = `/questionnaire/steps/${index}`;
    pointers.push(at, ...STEP_FIELDS.map((field) => `${at}/${field}`));
  });
  questionnaire.questions.forEach((question, index) => {
    const at = `/questionnaire/questions/${index}`;
    pointers.push(at, ...QUESTION_FIELDS.map((field) => `${at}/${field}`));
    (question.options ?? []).forEach((_, option) =>
      pointers.push(`${at}/options/${option}`, `${at}/options/${option}/value`, `${at}/options/${option}/label`, `${at}/options/${option}/label/fr`),
    );
  });
  return new Set(pointers);
}

function firstError(errors: Map<string, string>, pointers: string[]): string | undefined {
  return pointers.map((pointer) => errors.get(pointer)).find((message) => message !== undefined);
}

function StepEditor({
  step,
  index,
  count,
  errors,
  dispatch,
}: {
  step: QuestionnaireStep;
  index: number;
  count: number;
  errors: Map<string, string>;
  dispatch: Dispatch<QuestionnaireAction>;
}) {
  const { t } = useTranslation();
  const at = (path: string) => errors.get(`/questionnaire/steps/${index}/${path}`);
  const update = (changes: Partial<QuestionnaireStep>) => dispatch({ type: 'updateStep', index, changes });
  return (
    <fieldset className="studio-fieldset">
      <legend>{t('studio.questionnaireEditor.step', { n: index + 1 })}</legend>
      {errors.get(`/questionnaire/steps/${index}`) ? (
        <p className="studio-field-error">{errors.get(`/questionnaire/steps/${index}`)}</p>
      ) : null}
      <div className="studio-grid">
        <TextField label={t('studio.editor.code')} value={step.code} error={at('code')} onChange={(code) => update({ code })} />
        <TextField
          label={t('studio.questionnaireEditor.titleFr')}
          value={step.title.fr}
          error={at('title/fr') ?? at('title')}
          onChange={(fr) => update({ title: bilingual(fr, step.title.en) })}
        />
        <TextField
          label={t('studio.questionnaireEditor.titleEn')}
          value={step.title.en ?? ''}
          error={at('title/en')}
          onChange={(en) => update({ title: bilingual(step.title.fr, en) })}
        />
        <SelectField
          label={t('studio.questionnaireEditor.purpose')}
          value={step.purpose}
          error={at('purpose')}
          options={PURPOSES.map((purpose) => ({ value: purpose, label: t(`questionnaire.purpose.${purpose}`) }))}
          onChange={(purpose) => update({ purpose })}
        />
      </div>
      <div className="studio-actions">
        <Button variant="ghost" disabled={index === 0} onClick={() => dispatch({ type: 'moveStep', index, delta: -1 })}>
          {t('studio.questionnaireEditor.up')}
        </Button>
        <Button variant="ghost" disabled={index === count - 1} onClick={() => dispatch({ type: 'moveStep', index, delta: 1 })}>
          {t('studio.questionnaireEditor.down')}
        </Button>
        <Button variant="ghost" onClick={() => dispatch({ type: 'removeStep', index })}>
          {t('studio.questionnaireEditor.remove')}
        </Button>
      </div>
    </fieldset>
  );
}

/** « Poser seulement si » : une condition, sur une autre question ; valeurs ou bornes selon le type visé. */
function ConditionEditor({
  question,
  questions,
  error,
  onChange,
}: {
  question: QuestionnaireQuestion;
  questions: readonly QuestionnaireQuestion[];
  error: string | undefined;
  onChange: (showIf: QuestionnaireCondition[]) => void;
}) {
  const { t } = useTranslation();
  const [first, ...others] = question.showIf ?? [];
  const candidates = questions.filter((candidate) => candidate !== question && candidate.code !== '');
  const target = first ? questions.find((candidate) => candidate.code === first.question) : undefined;
  const set = (condition: QuestionnaireCondition | undefined) => onChange(condition ? [condition, ...others] : others);
  const codes = [...new Set([...(first ? [first.question] : []), ...candidates.map((candidate) => candidate.code)])];
  return (
    <>
      <SelectField
        label={t('studio.questionnaireEditor.showIf')}
        value={first?.question ?? ''}
        error={error}
        options={[
          { value: '', label: t('studio.questionnaireEditor.always') },
          ...codes.map((code) => ({ value: code, label: code })),
        ]}
        onChange={(code) => set(code === '' ? undefined : { question: code })}
      />
      {first && target?.type === 'BOOLEAN' ? (
        <SelectField
          label={t('studio.questionnaireEditor.expected')}
          value={first.values?.[0] === undefined ? '' : String(first.values[0])}
          options={[
            { value: '', label: t('studio.questionnaireEditor.choose') },
            { value: 'true', label: t('questionnaire.yes') },
            { value: 'false', label: t('questionnaire.no') },
          ]}
          onChange={(value) => set({ question: first.question, ...(value === '' ? {} : { values: [value === 'true'] }) })}
        />
      ) : null}
      {first && target && (target.type === 'NUMBER' || target.type === 'AMOUNT') ? (
        <>
          <TextField
            label={t('studio.questionnaireEditor.atLeast')}
            value={first.minimum ?? ''}
            inputMode="decimal"
            onChange={(minimum) => set({ ...first, minimum })}
          />
          <TextField
            label={t('studio.questionnaireEditor.atMost')}
            value={first.maximum ?? ''}
            inputMode="decimal"
            onChange={(maximum) => set({ ...first, maximum })}
          />
        </>
      ) : null}
      {first && target && ['TEXT', 'LIST', 'DATE'].includes(target.type) ? (
        <CommaListField
          label={t('studio.questionnaireEditor.expectedValues')}
          values={(first.values ?? []).map(String)}
          onChange={(values) => set({ question: first.question, values })}
        />
      ) : null}
    </>
  );
}

function QuestionEditor({
  question,
  index,
  questionnaire,
  variables,
  errors,
  dispatch,
}: {
  question: QuestionnaireQuestion;
  index: number;
  questionnaire: Questionnaire;
  variables: readonly PricingVariable[];
  errors: Map<string, string>;
  dispatch: Dispatch<QuestionnaireAction>;
}) {
  const { t } = useTranslation();
  const base = `/questionnaire/questions/${index}`;
  const at = (path: string) => errors.get(`${base}/${path}`);
  const update = (changes: Partial<QuestionnaireQuestion>) => dispatch({ type: 'updateQuestion', index, changes });
  const numeric = question.type === 'NUMBER' || question.type === 'AMOUNT';
  const stepCodes = [...new Set([question.step, ...questionnaire.steps.map((step) => step.code).filter((code) => code !== '')])];
  const options = question.options ?? [];
  const setOption = (position: number, changes: Partial<(typeof options)[number]>) =>
    update({ options: options.map((option, k) => (k === position ? { ...option, ...changes } : option)) });
  const sameStep = questionnaire.questions.filter((candidate) => candidate.step === question.step);
  const rank = sameStep.indexOf(question);
  return (
    <fieldset className="studio-fieldset">
      <legend>{t('studio.questionnaireEditor.question', { n: index + 1 })}</legend>
      {errors.get(base) ? <p className="studio-field-error">{errors.get(base)}</p> : null}
      <div className="studio-grid">
        <TextField label={t('studio.editor.code')} value={question.code} error={at('code')} onChange={(code) => update({ code })} />
        <SelectField
          label={t('studio.questionnaireEditor.stepField')}
          value={question.step}
          error={at('step')}
          options={stepCodes.map((code) => ({ value: code, label: code || t('studio.questionnaireEditor.choose') }))}
          onChange={(step) => update({ step })}
        />
        <SelectField
          label={t('studio.questionnaireEditor.type')}
          value={question.type}
          error={at('type')}
          options={QUESTION_TYPES.map((type) => ({ value: type, label: t(`studio.questionnaire.type.${type}`) }))}
          onChange={(type) => update({ type, ...(type === 'LIST' && !question.options ? { options: [emptyOption()] } : {}) })}
        />
        <TextField
          label={t('studio.editor.labelFr')}
          value={question.label.fr}
          error={at('label/fr') ?? at('label')}
          onChange={(fr) => update({ label: bilingual(fr, question.label.en) })}
        />
        <TextField
          label={t('studio.editor.labelEn')}
          value={question.label.en ?? ''}
          error={at('label/en')}
          onChange={(en) => update({ label: bilingual(question.label.fr, en) })}
        />
        <TextField
          label={t('studio.questionnaireEditor.helpFr')}
          value={question.help?.fr ?? ''}
          error={at('help/fr') ?? at('help')}
          onChange={(fr) => update({ help: bilingual(fr, question.help?.en) })}
        />
        <TextField
          label={t('studio.questionnaireEditor.helpEn')}
          value={question.help?.en ?? ''}
          error={at('help/en')}
          onChange={(en) => update({ help: bilingual(question.help?.fr ?? '', en) })}
        />
        <SelectField
          label={t('studio.questionnaireEditor.variable')}
          value={question.variable ?? ''}
          error={at('variable')}
          options={[
            { value: '', label: t('studio.questionnaireEditor.noVariable') },
            ...variables.map((variable) => ({ value: variable.code, label: variable.code })),
          ]}
          onChange={(variable) => update({ variable })}
        />
        <CheckboxField
          label={t('studio.questionnaireEditor.required')}
          checked={question.required ?? false}
          error={at('required')}
          onChange={(required) => update({ required })}
        />
        <CheckboxField
          label={t('studio.questionnaireEditor.contractual')}
          checked={question.contractual ?? false}
          error={at('contractual')}
          onChange={(contractual) => update({ contractual })}
        />
        {numeric ? (
          <>
            <TextField
              label={t('studio.questionnaireEditor.minimum')}
              value={question.minimum ?? ''}
              error={at('minimum')}
              inputMode="decimal"
              onChange={(minimum) => update({ minimum })}
            />
            <TextField
              label={t('studio.questionnaireEditor.maximum')}
              value={question.maximum ?? ''}
              error={at('maximum')}
              inputMode="decimal"
              onChange={(maximum) => update({ maximum })}
            />
          </>
        ) : null}
        {question.type === 'TEXT' ? (
          <TextField
            label={t('studio.questionnaireEditor.maxLength')}
            value={question.maxLength === undefined ? '' : String(question.maxLength)}
            error={at('maxLength')}
            inputMode="numeric"
            onChange={(text) => {
              const { maxLength: _drop, ...rest } = question;
              const parsed = Number.parseInt(text, 10);
              dispatch({
                type: 'replaceQuestion',
                index,
                question: text.trim() === '' || Number.isNaN(parsed) ? rest : { ...rest, maxLength: parsed },
              });
            }}
          />
        ) : null}
        <ConditionEditor
          question={question}
          questions={questionnaire.questions}
          error={firstError(errors, ['showIf', 'showIf/0', 'showIf/0/question', 'showIf/0/values', 'showIf/0/minimum', 'showIf/0/maximum'].map((path) => `${base}/${path}`))}
          onChange={(showIf) => update({ showIf })}
        />
      </div>
      {question.type === 'LIST' ? (
        <div>
          <h4>{t('studio.questionnaireEditor.options')}</h4>
          {at('options') ? <p className="studio-field-error">{at('options')}</p> : null}
          {options.map((option, position) => (
            <div key={position} className="studio-grid">
              <TextField
                label={t('studio.questionnaireEditor.optionValue', { n: position + 1 })}
                value={option.value}
                error={at(`options/${position}/value`) ?? at(`options/${position}`)}
                onChange={(value) => setOption(position, { value })}
              />
              <TextField
                label={t('studio.questionnaireEditor.optionFr', { n: position + 1 })}
                value={option.label.fr}
                error={at(`options/${position}/label/fr`) ?? at(`options/${position}/label`)}
                onChange={(fr) => setOption(position, { label: bilingual(fr, option.label.en) })}
              />
              <TextField
                label={t('studio.questionnaireEditor.optionEn', { n: position + 1 })}
                value={option.label.en ?? ''}
                onChange={(en) => setOption(position, { label: bilingual(option.label.fr, en) })}
              />
              <div className="studio-actions">
                <Button variant="ghost" onClick={() => update({ options: options.filter((_, k) => k !== position) })}>
                  {t('studio.questionnaireEditor.removeOption', { n: position + 1 })}
                </Button>
              </div>
            </div>
          ))}
          <Button variant="secondary" onClick={() => update({ options: [...options, emptyOption()] })}>
            {t('studio.questionnaireEditor.addOption')}
          </Button>
        </div>
      ) : null}
      <div className="studio-actions">
        <Button variant="ghost" disabled={rank <= 0} onClick={() => dispatch({ type: 'moveQuestion', index, delta: -1 })}>
          {t('studio.questionnaireEditor.up')}
        </Button>
        <Button
          variant="ghost"
          disabled={rank === sameStep.length - 1}
          onClick={() => dispatch({ type: 'moveQuestion', index, delta: 1 })}
        >
          {t('studio.questionnaireEditor.down')}
        </Button>
        <Button variant="ghost" onClick={() => dispatch({ type: 'removeQuestion', index })}>
          {t('studio.questionnaireEditor.remove')}
        </Button>
      </div>
    </fieldset>
  );
}

/**
 * Éditeur du questionnaire d'un brouillon : étapes (code, titre, nature) et questions (type, libellés, variable
 * liée, portée contractuelle, options, bornes, longueur, condition d'affichage), montées ou descendues dans leur
 * étape. Sans questionnaire, il part de celui que donnent les variables tarifaires. « Enregistrer » envoie la
 * définition entière avec l'ETag ; une erreur 400 s'affiche sous le champ que désigne son pointeur.
 */
export function QuestionnaireEditor({ version, etag, onSaved, onReload, onClose }: QuestionnaireEditorProps) {
  const { t } = useTranslation();
  const api = useApi();
  const [questionnaire, dispatch] = useReducer(questionnaireReducer, version, questionnaireOf);
  const [saved, setSaved] = useState(false);
  const save = useMutation({
    mutationFn: () =>
      api.updateProductDefinition(
        version.code,
        version.number,
        { ...version.definition, questionnaire: questionnaireForSave(questionnaire) },
        etag,
      ),
    onSuccess: (result) => {
      dispatch({ type: 'reset', questionnaire: questionnaireOf(result.version) });
      setSaved(true);
      onSaved(result);
    },
  });

  const problem = save.error instanceof ApiProblemError ? save.error.problem : undefined;
  const stale = problem?.status === 412;
  const errors = fieldErrors(problem);
  const shown = shownPointers(questionnaire);
  const unplaced = [...errors.entries()].filter(([pointer]) => !shown.has(pointer));
  const variables = version.definition.pricing?.variables ?? [];

  function submit(event: FormEvent) {
    event.preventDefault();
    setSaved(false);
    save.mutate();
  }

  async function reload() {
    const fresh = await onReload();
    if (fresh) {
      dispatch({ type: 'reset', questionnaire: questionnaireOf(fresh.version) });
      save.reset();
    }
  }

  return (
    <form aria-label={t('studio.questionnaireEditor.formLabel')} className="studio-editor" onSubmit={submit} noValidate>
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
      {firstError(errors, ['/questionnaire', '/questionnaire/steps', '/questionnaire/questions']) ? (
        <p className="studio-field-error">
          {firstError(errors, ['/questionnaire', '/questionnaire/steps', '/questionnaire/questions'])}
        </p>
      ) : null}

      <h3>{t('studio.questionnaireEditor.steps')}</h3>
      {questionnaire.steps.map((step, index) => (
        <StepEditor
          key={index}
          step={step}
          index={index}
          count={questionnaire.steps.length}
          errors={errors}
          dispatch={dispatch}
        />
      ))}
      <Button variant="secondary" onClick={() => dispatch({ type: 'addStep', step: emptyStep() })}>
        {t('studio.questionnaireEditor.addStep')}
      </Button>

      <h3>{t('studio.questionnaireEditor.questions')}</h3>
      {questionnaire.questions.map((question, index) => (
        <QuestionEditor
          key={index}
          question={question}
          index={index}
          questionnaire={questionnaire}
          variables={variables}
          errors={errors}
          dispatch={dispatch}
        />
      ))}
      <Button
        variant="secondary"
        onClick={() => dispatch({ type: 'addQuestion', question: emptyQuestion(questionnaire.steps[0]?.code ?? '') })}
      >
        {t('studio.questionnaireEditor.addQuestion')}
      </Button>

      <div className="studio-dialog-buttons">
        <Button type="submit" disabled={save.isPending}>
          {t('studio.editor.save')}
        </Button>
        <Button variant="ghost" onClick={onClose}>
          {t('studio.editor.close')}
        </Button>
        {saved ? <p role="status">{t('studio.questionnaireEditor.saved')}</p> : null}
      </div>
    </form>
  );
}
