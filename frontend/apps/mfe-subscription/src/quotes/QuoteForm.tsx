import type { ProductOffer, ProductOfferVariable } from '@skyrocket/api-client';
import { useTranslation } from '@skyrocket/i18n/react';
import { QuestionnaireForm } from '@skyrocket/questionnaire';
import type { TFunction } from 'i18next';
import { useId, type ReactNode } from 'react';
import { optionalCoverages, type QuoteDraft } from './quote-form-state';

/** Propriétés d'accessibilité d'un champ en erreur, et le message à afficher sous lui. */
export function useFieldErrors(errors: ReadonlyMap<string, string>) {
  const prefix = useId();
  const idOf = (pointer: string) => `${prefix}${pointer.replaceAll('/', '-')}`;
  return {
    props: (pointer: string) =>
      errors.has(pointer) ? { 'aria-invalid': true, 'aria-describedby': idOf(pointer) } : { 'aria-invalid': false },
    message: (pointer: string) =>
      errors.has(pointer) ? (
        <p id={idOf(pointer)} className="subscription-field-error">
          {errors.get(pointer)}
        </p>
      ) : null,
  };
}

/** Bornes d'une variable numérique : « Entre 1 et 50. », « Au moins 0. ». */
function boundsHint(variable: ProductOfferVariable, t: TFunction): string | undefined {
  const { minimum, maximum } = variable;
  if (minimum !== undefined && maximum !== undefined) {
    return t('subscription.quote.between', { minimum, maximum });
  }
  if (minimum !== undefined) {
    return t('subscription.quote.atLeast', { minimum });
  }
  return maximum !== undefined ? t('subscription.quote.atMost', { maximum }) : undefined;
}

interface QuoteFormProps {
  offer: ProductOffer;
  /** Saisie déjà ajustée à l'offre (voir draftForOffer). */
  draft: QuoteDraft;
  /** Messages d'erreur par pointeur JSON (/plan, /options, /inputs/…, /answers/…, /effectiveDate). */
  errors: ReadonlyMap<string, string>;
  onChange: (draft: QuoteDraft) => void;
  /** Champ du produit, en tête du formulaire à la création. */
  product?: ReactNode;
  disabled?: boolean;
}

/**
 * Saisie d'un devis : formule et ses garanties (incluses, optionnelles à cocher), le questionnaire de l'offre s'il y
 * en a un, sinon une saisie par variable de l'offre (nombre avec ses bornes, liste de valeurs, texte libre ou case),
 * et date d'effet.
 */
export function QuoteForm({ offer, draft, errors, onChange, product, disabled }: QuoteFormProps) {
  const { t } = useTranslation();
  const field = useFieldErrors(errors);
  const edit = (change: Partial<QuoteDraft>) => onChange({ ...draft, ...change });
  const plan = offer.plans.find((candidate) => candidate.code === draft.plan);
  const included = plan?.coverages.filter((coverage) => coverage.included) ?? [];
  const optional = optionalCoverages(offer, draft.plan);
  const setInput = (code: string, value: string | boolean) => edit({ inputs: { ...draft.inputs, [code]: value } });

  return (
    <fieldset className="subscription-form subscription-plain" disabled={disabled}>
      {product}
      <fieldset className="subscription-group">
        <legend>{t('subscription.quote.cover')}</legend>
        <div className="subscription-field">
          <label>
            {t('subscription.quote.plan')}
            <select value={draft.plan} onChange={(event) => edit({ plan: event.target.value })} {...field.props('/plan')}>
              {offer.plans.map((candidate) => (
                <option key={candidate.code} value={candidate.code}>
                  {candidate.name}
                </option>
              ))}
            </select>
          </label>
          {field.message('/plan')}
        </div>
        {included.length > 0 ? (
          <p className="subscription-hint">
            {t('subscription.quote.included', { coverages: included.map((coverage) => coverage.name).join(', ') })}
          </p>
        ) : null}
        {optional.length > 0 ? (
          <div className="subscription-choices" role="group" aria-label={t('subscription.quote.options')}>
            {optional.map((coverage) => (
              <label key={coverage.code} className="subscription-check">
                <input
                  type="checkbox"
                  checked={draft.options.includes(coverage.code)}
                  onChange={(event) =>
                    edit({
                      options: event.target.checked
                        ? [...draft.options, coverage.code]
                        : draft.options.filter((option) => option !== coverage.code),
                    })
                  }
                />{' '}
                {coverage.name}
              </label>
            ))}
          </div>
        ) : null}
        {field.message('/options')}
      </fieldset>

      {offer.questionnaire ? (
        <QuestionnaireForm
          model={offer.questionnaire}
          values={draft.answers}
          onChange={(code, value) => edit({ answers: { ...draft.answers, [code]: value } })}
          errors={errors}
          currency={offer.currency}
          {...(disabled !== undefined ? { disabled } : {})}
        />
      ) : (
      <fieldset className="subscription-group">
        <legend>{t('subscription.quote.variables')}</legend>
        <div className="subscription-columns">
          {offer.variables.map((variable) => {
            const pointer = `/inputs/${variable.code}`;
            const value = draft.inputs[variable.code];
            if (variable.type === 'BOOLEAN') {
              return (
                <div key={variable.code} className="subscription-field">
                  <label className="subscription-check">
                    <input type="checkbox" checked={value === true} onChange={(event) => setInput(variable.code, event.target.checked)} />{' '}
                    {variable.label}
                  </label>
                  {field.message(pointer)}
                </div>
              );
            }
            const text = typeof value === 'string' ? value : '';
            const hint = variable.type === 'NUMBER' ? boundsHint(variable, t) : undefined;
            return (
              <div key={variable.code} className="subscription-field">
                <label>
                  {variable.label}
                  {variable.values.length > 0 ? (
                    <select value={text} onChange={(event) => setInput(variable.code, event.target.value)} {...field.props(pointer)}>
                      <option value="">{t('subscription.quote.choose')}</option>
                      {variable.values.map((choice) => (
                        <option key={choice} value={choice}>
                          {choice}
                        </option>
                      ))}
                    </select>
                  ) : (
                    <input
                      inputMode={variable.type === 'NUMBER' ? 'decimal' : undefined}
                      value={text}
                      onChange={(event) => setInput(variable.code, event.target.value)}
                      {...field.props(pointer)}
                    />
                  )}
                </label>
                {hint ? <p className="subscription-hint">{hint}</p> : null}
                {variable.adjustment ? <p className="subscription-hint">{t('subscription.quote.adjustment')}</p> : null}
                {field.message(pointer)}
              </div>
            );
          })}
        </div>
      </fieldset>
      )}

      <div className="subscription-field">
        <label>
          {t('subscription.quote.effectiveDate')}
          <input type="date" value={draft.effectiveDate} onChange={(event) => edit({ effectiveDate: event.target.value })} {...field.props('/effectiveDate')} />
        </label>
        {field.message('/effectiveDate')}
      </div>
    </fieldset>
  );
}
