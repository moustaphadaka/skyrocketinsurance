import type {
  PricingVariable,
  ProductDefinition,
  Questionnaire,
  QuestionnaireCondition,
  QuestionnaireQuestion,
} from '@skyrocket/api-client';
import type { Locale } from '@skyrocket/i18n';
import { useTranslation } from '@skyrocket/i18n/react';
import {
  QuestionnaireForm,
  type AnswerValue,
  type ConditionModel,
  type QuestionModel,
  type QuestionnaireModel,
} from '@skyrocket/questionnaire';
import type { TFunction } from 'i18next';
import { useId, useState } from 'react';
import { localized } from './labels';

const NO_ERRORS: ReadonlyMap<string, string> = new Map();

function conditionModel(condition: QuestionnaireCondition): ConditionModel {
  return {
    question: condition.question,
    ...(condition.values ? { values: condition.values } : {}),
    ...(condition.minimum !== undefined ? { minimum: condition.minimum } : {}),
    ...(condition.maximum !== undefined ? { maximum: condition.maximum } : {}),
  };
}

/**
 * Questionnaire de la définition tel que la vente le montre : libellés dans la langue de l'interface ; une question
 * numérique liée à une variable reprend les bornes de sa variable.
 */
export function localizeQuestionnaire(
  questionnaire: Questionnaire,
  locale: Locale,
  variables: readonly PricingVariable[],
): QuestionnaireModel {
  return {
    steps: questionnaire.steps.map((step) => ({ code: step.code, title: localized(step.title, locale), purpose: step.purpose })),
    questions: questionnaire.questions.map((question): QuestionModel => {
      const variable = variables.find((candidate) => candidate.code === question.variable);
      const numeric = question.type === 'NUMBER' || question.type === 'AMOUNT';
      const minimum = numeric ? (variable?.type === 'NUMBER' ? variable.minimum : question.minimum) : undefined;
      const maximum = numeric ? (variable?.type === 'NUMBER' ? variable.maximum : question.maximum) : undefined;
      const help = localized(question.help, locale);
      return {
        code: question.code,
        step: question.step,
        type: question.type,
        label: localized(question.label, locale),
        required: question.required ?? false,
        contractual: question.contractual ?? false,
        ...(help ? { help } : {}),
        ...(question.variable ? { variable: question.variable } : {}),
        ...(question.options
          ? { options: question.options.map((option) => ({ value: option.value, label: localized(option.label, locale) })) }
          : {}),
        ...(minimum !== undefined ? { minimum } : {}),
        ...(maximum !== undefined ? { maximum } : {}),
        ...(question.maxLength !== undefined ? { maxLength: question.maxLength } : {}),
        ...(question.showIf ? { showIf: question.showIf.map(conditionModel) } : {}),
      };
    }),
  };
}

function yesNo(value: boolean | undefined, t: TFunction): string {
  return t(value ? 'questionnaire.yes' : 'questionnaire.no');
}

function typeText(question: QuestionnaireQuestion, locale: Locale, t: TFunction): string {
  if (question.type === 'LIST') {
    return t('studio.questionnaire.list', {
      options: (question.options ?? []).map((option) => localized(option.label, locale) || option.value).join(', '),
    });
  }
  return t(`studio.questionnaire.type.${question.type}`);
}

/** Condition lisible : « antivol : Oui », « valeurVenale ≥ 50000000 », « âge entre 18 et 25 ». */
function conditionText(condition: QuestionnaireCondition, questionnaire: Questionnaire, locale: Locale, t: TFunction): string {
  const target = questionnaire.questions.find((question) => question.code === condition.question);
  if (condition.values && condition.values.length > 0) {
    const values = condition.values.map((value) => {
      if (typeof value === 'boolean') {
        return yesNo(value, t);
      }
      const option = target?.options?.find((candidate) => candidate.value === value);
      return option ? localized(option.label, locale) || value : value;
    });
    return t('studio.questionnaire.conditionValues', { question: condition.question, values: values.join(', ') });
  }
  if (condition.minimum !== undefined && condition.maximum !== undefined) {
    return t('studio.questionnaire.conditionBetween', {
      question: condition.question,
      minimum: condition.minimum,
      maximum: condition.maximum,
    });
  }
  if (condition.minimum !== undefined) {
    return t('studio.questionnaire.conditionAtLeast', { question: condition.question, minimum: condition.minimum });
  }
  return t('studio.questionnaire.conditionAtMost', { question: condition.question, maximum: condition.maximum ?? '' });
}

function StepSection({
  questionnaire,
  index,
  locale,
}: {
  questionnaire: Questionnaire;
  index: number;
  locale: Locale;
}) {
  const { t } = useTranslation();
  const id = useId();
  const step = questionnaire.steps[index]!;
  const questions = questionnaire.questions.filter((question) => question.step === step.code);
  const columns = ['code', 'label', 'type', 'variable', 'required', 'contractual', 'condition'] as const;
  return (
    <section aria-labelledby={id} className="studio-section">
      <h3 id={id}>{localized(step.title, locale) || step.code}</h3>
      <p className="studio-hint">
        {step.code} · {t(`questionnaire.purpose.${step.purpose}`)}
      </p>
      <table className="studio-table">
        <thead>
          <tr>
            {columns.map((column) => (
              <th key={column} scope="col">
                {t(`studio.questionnaire.columns.${column}`)}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {questions.map((question) => (
            <tr key={question.code}>
              <td>{question.code}</td>
              <td>{localized(question.label, locale)}</td>
              <td>{typeText(question, locale, t)}</td>
              <td>{question.variable ?? '—'}</td>
              <td>{yesNo(question.required, t)}</td>
              <td>{yesNo(question.contractual, t)}</td>
              <td>
                {question.showIf && question.showIf.length > 0
                  ? question.showIf.map((condition) => conditionText(condition, questionnaire, locale, t)).join(' ; ')
                  : '—'}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </section>
  );
}

/** Aperçu mobile : le formulaire de la vente dans un cadre de 360 px, réponses locales, conditions actives. */
function MobilePreview({ model, currency }: { model: QuestionnaireModel; currency: string | undefined }) {
  const { t } = useTranslation();
  const id = useId();
  const [values, setValues] = useState<Record<string, AnswerValue>>({});
  return (
    <section aria-labelledby={id} className="studio-section">
      <h3 id={id}>{t('studio.questionnaire.preview')}</h3>
      <p className="studio-hint">{t('studio.questionnaire.previewHint')}</p>
      <div className="studio-mobile-preview">
        <QuestionnaireForm
          model={model}
          values={values}
          onChange={(code, value) => setValues((current) => ({ ...current, [code]: value }))}
          errors={NO_ERRORS}
          {...(currency ? { currency } : {})}
        />
      </div>
    </section>
  );
}

/**
 * Onglet Questionnaire en lecture : une section par étape (titre, nature) avec le tableau de ses questions, et
 * l'aperçu mobile. Sans questionnaire, la vente demande chaque variable tarifaire : l'onglet le dit.
 */
export function QuestionnaireView({
  definition,
  currency,
  locale,
}: {
  definition: ProductDefinition;
  currency?: string | undefined;
  locale: Locale;
}) {
  const { t } = useTranslation();
  const questionnaire = definition.questionnaire;
  if (!questionnaire) {
    return <p>{t('studio.questionnaire.none')}</p>;
  }
  const model = localizeQuestionnaire(questionnaire, locale, definition.pricing?.variables ?? []);
  return (
    <div className="studio-questionnaire">
      <div>
        {questionnaire.steps.map((step, index) => (
          <StepSection key={`${step.code}-${index}`} questionnaire={questionnaire} index={index} locale={locale} />
        ))}
      </div>
      <MobilePreview model={model} currency={currency} />
    </div>
  );
}
