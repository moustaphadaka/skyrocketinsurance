import { useTranslation } from '@skyrocket/i18n/react';
import { useId, useState, type ReactNode } from 'react';
import { answerError, displayOrder, visibleCodes } from './logic';
import type { AnswerError, AnswerValue, QuestionModel, QuestionnaireModel } from './model';

export interface QuestionnaireFormProps {
  model: QuestionnaireModel;
  values: Record<string, AnswerValue>;
  onChange: (code: string, value: AnswerValue) => void;
  /** Messages d'erreur reçus, par pointeur /answers/<code> ; ils priment sur le contrôle local. */
  errors: ReadonlyMap<string, string>;
  /** Devise affichée après une réponse AMOUNT. */
  currency?: string;
  disabled?: boolean;
}

/**
 * Questionnaire dynamique (§5.1) : une section par étape qui a une question posée, un champ par question posée
 * selon son type (oui ou non sans valeur par défaut, liste, nombre et ses bornes, montant et sa devise, date, texte).
 * Une réponse fautive est signalée sous sa question à la sortie du champ.
 */
export function QuestionnaireForm({ model, values, onChange, errors, currency, disabled }: QuestionnaireFormProps) {
  const { t } = useTranslation();
  const prefix = useId();
  const [local, setLocal] = useState<ReadonlyMap<string, AnswerError>>(new Map());
  const visible = visibleCodes(model, values);
  const ordered = displayOrder(model);

  const check = (question: QuestionModel, value: AnswerValue) => {
    const error = answerError(question, value);
    setLocal((current) => {
      const next = new Map(current);
      if (error) {
        next.set(question.code, error);
      } else {
        next.delete(question.code);
      }
      return next;
    });
  };
  const change = (question: QuestionModel, value: AnswerValue) => {
    onChange(question.code, value);
    if (local.has(question.code)) {
      check(question, value);
    }
  };

  const boundsHint = (question: QuestionModel): string | undefined => {
    if (question.type !== 'NUMBER' && question.type !== 'AMOUNT') {
      return undefined;
    }
    const { minimum, maximum } = question;
    if (minimum !== undefined && maximum !== undefined) {
      return t('questionnaire.between', { minimum, maximum });
    }
    if (minimum !== undefined) {
      return t('questionnaire.atLeast', { minimum });
    }
    return maximum !== undefined ? t('questionnaire.atMost', { maximum }) : undefined;
  };

  const field = (question: QuestionModel) => {
    const id = `${prefix}-${question.code}`;
    const value = values[question.code] ?? '';
    const received = errors.get(`/answers/${question.code}`);
    const localError = local.get(question.code);
    const message = received
      ?? (localError ? t(`questionnaire.errors.${localError.key}`, localError.params) : undefined);
    const bounds = boundsHint(question);
    const notes: { id: string; className: string; text: ReactNode }[] = [];
    if (question.help) {
      notes.push({ id: `${id}-help`, className: 'questionnaire-hint', text: question.help });
    }
    if (bounds) {
      notes.push({ id: `${id}-bounds`, className: 'questionnaire-hint', text: bounds });
    }
    if (question.contractual) {
      notes.push({ id: `${id}-contractual`, className: 'questionnaire-contractual', text: t('questionnaire.contractual') });
    }
    const describedBy = [
      ...notes.map((note) => note.id),
      ...(question.type === 'AMOUNT' && currency ? [`${id}-currency`] : []),
      ...(message ? [`${id}-error`] : []),
    ].join(' ') || undefined;
    const label = question.required ? question.label : `${question.label} ${t('questionnaire.optional')}`;
    const footer = (
      <>
        {notes.map((note) => (
          <p key={note.id} id={note.id} className={note.className}>{note.text}</p>
        ))}
        {message ? <p id={`${id}-error`} className="questionnaire-field-error">{message}</p> : null}
      </>
    );

    if (question.type === 'BOOLEAN') {
      return (
        <fieldset key={question.code} className="questionnaire-field questionnaire-boolean"
          aria-describedby={describedBy} aria-invalid={message ? true : undefined}>
          <legend>{label}</legend>
          <div className="questionnaire-choices">
            <label>
              <input type="radio" name={id} checked={value === true} onChange={() => change(question, true)} />
              {t('questionnaire.yes')}
            </label>
            <label>
              <input type="radio" name={id} checked={value === false} onChange={() => change(question, false)} />
              {t('questionnaire.no')}
            </label>
          </div>
          {footer}
        </fieldset>
      );
    }

    const text = typeof value === 'string' ? value : '';
    const common = {
      id,
      'aria-describedby': describedBy,
      'aria-invalid': Boolean(message),
      onBlur: () => check(question, text),
    };
    let control: ReactNode;
    if (question.type === 'LIST') {
      control = (
        <select {...common} value={text} onChange={(event) => change(question, event.target.value)}>
          <option value="">{t('questionnaire.choose')}</option>
          {(question.options ?? []).map((option) => (
            <option key={option.value} value={option.value}>{option.label}</option>
          ))}
        </select>
      );
    } else if (question.type === 'DATE') {
      control = <input {...common} type="date" value={text} onChange={(event) => change(question, event.target.value)} />;
    } else {
      const input = (
        <input {...common} type="text"
          inputMode={question.type === 'NUMBER' ? 'decimal' : question.type === 'AMOUNT' ? 'numeric' : undefined}
          value={text} onChange={(event) => change(question, event.target.value)} />
      );
      control = question.type === 'AMOUNT' && currency ? (
        <div className="questionnaire-amount">
          {input}
          <span id={`${id}-currency`} className="questionnaire-suffix">{currency}</span>
        </div>
      ) : input;
    }
    return (
      <div key={question.code} className="questionnaire-field">
        <label htmlFor={id}>{label}</label>
        {control}
        {footer}
      </div>
    );
  };

  return (
    <div className="questionnaire">
      {model.steps.map((step) => {
        const questions = ordered.filter((question) => question.step === step.code && visible.has(question.code));
        if (questions.length === 0) {
          return null;
        }
        return (
          <fieldset key={step.code} className="questionnaire-step" disabled={disabled}>
            <legend>{step.title}</legend>
            <p className="questionnaire-purpose">{t(`questionnaire.purpose.${step.purpose}`)}</p>
            <div className="questionnaire-questions">{questions.map(field)}</div>
          </fieldset>
        );
      })}
    </div>
  );
}
