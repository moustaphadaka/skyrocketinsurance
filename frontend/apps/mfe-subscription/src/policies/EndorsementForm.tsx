import type {
  Policy,
  PolicyEndorsementChange,
  PolicyEndorsementInput,
  PolicyEndorsementReason,
  PolicyEndorsementSimulation,
  PolicyWithEtag,
  ProductOffer,
} from '@skyrocket/api-client';
import { Button, MoneyText } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import {
  answersPayload,
  QuestionnaireForm,
  valuesFromAnswers,
  type AnswerValue,
  type QuestionnaireModel,
} from '@skyrocket/questionnaire';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useId, useState, type ReactNode } from 'react';
import { useApi } from '../api';
import { day, messageOf, problemOf } from '../format';
import { coverageName, planName } from '../quotes/labels';
import { optionalCoverages } from '../quotes/quote-form-state';
import { Facts } from '../sections';
import { ChoiceField, NoteField, noteOf, useRefreshPolicy } from './management-fields';

const REASONS: readonly PolicyEndorsementReason[] = ['VEHICLE_CHANGE', 'RISK_CHANGE', 'PLAN_CHANGE', 'COVERAGE_CHANGE'];

type Money = PolicyEndorsementSimulation['premiumChange']['total'];

/**
 * Questions contractuelles seules : l'avenant ne modifie pas le besoin exprimé (devoir de conseil). Une question
 * dont la condition d'affichage porte sur une réponse non contractuelle n'est donc pas proposée.
 */
export function contractualModel(questionnaire: QuestionnaireModel): QuestionnaireModel {
  return { steps: questionnaire.steps, questions: questionnaire.questions.filter((question) => question.contractual) };
}

function sameValue(left: unknown, right: unknown): boolean {
  return JSON.stringify(left ?? null) === JSON.stringify(right ?? null);
}

function sameCodes(left: readonly string[], right: readonly string[]): boolean {
  return left.length === right.length && left.every((code) => right.includes(code));
}

interface Draft {
  effectiveOn: string;
  reason: string;
  plan: string;
  options: string[];
  values: Record<string, AnswerValue>;
  note: string;
}

/**
 * Corps de l'avenant : la date et le motif, puis seulement ce qui change par rapport au contrat (formule, garanties
 * optionnelles, réponses contractuelles) ; les réponses fautives sont signalées sous /answers/<code>.
 */
function endorsementInput(
  draft: Draft,
  policy: Policy,
  model: QuestionnaireModel | undefined,
): { input: PolicyEndorsementInput; errors: Map<string, { key: string; params: Record<string, string | number> }> } {
  const errors = new Map<string, { key: string; params: Record<string, string | number> }>();
  const input: PolicyEndorsementInput = {
    effectiveOn: draft.effectiveOn,
    reason: draft.reason as PolicyEndorsementReason,
  };
  if (draft.plan !== policy.plan) {
    input.plan = draft.plan;
  }
  if (!sameCodes(draft.options, policy.options)) {
    input.options = [...draft.options];
  }
  if (model) {
    const payload = answersPayload(model, draft.values);
    for (const [pointer, error] of payload.errors) {
      errors.set(pointer, { key: `questionnaire.errors.${error.key}`, params: error.params });
    }
    const changed = Object.entries(payload.answers).filter(([code, value]) => !sameValue(value, policy.answers?.[code]));
    if (changed.length > 0) {
      input.answers = Object.fromEntries(changed);
    }
  }
  return { input: { ...input, ...noteOf(draft.note) }, errors };
}

/** Montant sans son signe : une ristourne se lit en positif sous son libellé. */
export function absolute(money: Money): Money {
  return { ...money, amount: money.amount.replace(/^-/, '') };
}

/** Réponse lisible d'une question de l'offre : oui ou non, libellé de l'option, sinon la valeur ; « sans réponse ». */
export function useAnswerText(offer: ProductOffer | undefined) {
  const { t } = useTranslation();
  return (question: string, value: unknown): string => {
    if (value === undefined || value === null) return t('subscription.policy.endorsement.noAnswer');
    if (typeof value === 'boolean') return t(`subscription.policy.endorsement.${value ? 'yes' : 'no'}`);
    const known = offer?.questionnaire?.questions.find((candidate) => candidate.code === question);
    return known?.options?.find((option) => option.value === value)?.label ?? String(value);
  };
}

/** Garanties optionnelles nommées, ou « aucune ». */
export function useCoverageList(offer: ProductOffer | undefined) {
  const { t } = useTranslation();
  return (codes: readonly string[]): string =>
    codes.length === 0
      ? t('subscription.policy.endorsement.noCoverage')
      : codes.map((coverage) => coverageName(offer, coverage)).join(', ');
}

/** Les garanties optionnelles diffèrent-elles (dans un ordre quelconque) ? */
export function optionsChanged(before: readonly string[], after: readonly string[]): boolean {
  return !sameCodes(before, after);
}

/**
 * Avenant (§5.1) : nouvelle formule, garanties optionnelles ou déclaration contractuelle (réponses du contrat
 * préremplies) à une date d'effet, retarifés au barème de la version du contrat. La simulation montre les changements,
 * les primes annuelles avant et après et l'écart au prorata (prime complémentaire ou ristourne) ; la confirmation
 * s'enregistre sous If-Match du contrat lu, et un contrat changé entre-temps (412) est relu avant de resimuler.
 */
export function EndorsementForm({
  policy,
  etag,
  onClose,
  onRecorded,
}: {
  policy: Policy;
  etag: string;
  onClose: () => void;
  onRecorded: (message: string) => void;
}) {
  const { t, locale } = useTranslation();
  const api = useApi();
  const queryClient = useQueryClient();
  const refresh = useRefreshPolicy(policy.id);
  const id = useId();
  const { code, version } = policy.product;
  const offerQuery = useQuery({
    queryKey: ['offer', code, version],
    queryFn: () => api.getProductOffer(code, version),
  });
  const offer: ProductOffer | undefined = offerQuery.data;
  const model = offer?.questionnaire ? contractualModel(offer.questionnaire) : undefined;
  const [draft, setDraft] = useState<Draft>({
    effectiveOn: '',
    reason: '',
    plan: policy.plan,
    options: [...policy.options],
    values: {},
    note: '',
  });
  // Réponses du contrat préremplies une fois l'offre lue ; celles saisies ensuite priment.
  const values = model ? { ...valuesFromAnswers(model, policy.answers), ...draft.values } : {};
  const [missing, setMissing] = useState({ effectiveOn: false, reason: false });
  const [local, setLocal] = useState<Map<string, string>>(new Map());
  const [simulation, setSimulation] = useState<PolicyEndorsementSimulation | null>(null);
  const [stale, setStale] = useState(false);

  const prepare = (): PolicyEndorsementInput | null => {
    const absent = { effectiveOn: draft.effectiveOn === '', reason: draft.reason === '' };
    setMissing(absent);
    const { input, errors } = endorsementInput({ ...draft, values }, policy, model);
    setLocal(new Map([...errors].map(([pointer, error]) => [pointer, t(error.key, error.params)])));
    return absent.effectiveOn || absent.reason || errors.size > 0 ? null : input;
  };
  const simulate = useMutation({
    mutationFn: (input: PolicyEndorsementInput) => api.simulatePolicyEndorsement(policy.id, input),
    onSuccess: setSimulation,
  });
  const record = useMutation({
    mutationFn: (input: PolicyEndorsementInput): Promise<PolicyWithEtag> => api.endorsePolicy(policy.id, etag, input),
    onSuccess: async (result) => {
      queryClient.setQueryData(['policy', policy.id], result);
      onRecorded(t('subscription.policy.endorsement.recorded'));
      await refresh();
    },
    onError: async (error) => {
      if (problemOf(error)?.status === 412) {
        // Contrat changé entre-temps : la simulation ne vaut plus ; relire, puis resimuler sur le contrat relu.
        setSimulation(null);
        setStale(true);
        await refresh();
      }
    },
  });

  const change = (next: Partial<Draft>) => {
    setDraft((previous) => ({ ...previous, ...next }));
    setMissing({ effectiveOn: false, reason: false });
    setSimulation(null);
    setStale(false);
    simulate.reset();
    record.reset();
  };
  const choosePlan = (plan: string) => {
    // Seules les garanties optionnelles de la nouvelle formule restent cochées.
    const offered = offer ? optionalCoverages(offer, plan).map((coverage) => coverage.code) : [];
    change({ plan, options: draft.options.filter((option) => offered.includes(option)) });
  };
  const failure = stale ? null : (record.error ?? simulate.error);
  const fieldErrors = new Map(local);
  for (const error of problemOf(failure)?.errors ?? []) {
    if (error.pointer.startsWith('/answers/')) {
      fieldErrors.set(error.pointer, error.message);
    }
  }
  const pending = record.isPending || simulate.isPending;
  const coverages = offer ? optionalCoverages(offer, draft.plan) : [];
  const answerOf = useAnswerText(offer);
  const answerText = (item: PolicyEndorsementChange, value: unknown) => answerOf(item.question, value);
  const coverageList = useCoverageList(offer);

  return (
    <div className="subscription-notice">
      <p className="subscription-hint">{t('subscription.policy.manage.help.endorsePolicy')}</p>
      <div className="subscription-field">
        <label>
          {t('subscription.policy.manage.effectiveOn')}
          <input
            type="date"
            value={draft.effectiveOn}
            min={policy.startsAt.slice(0, 10)}
            max={policy.endsOn}
            onChange={(event) => change({ effectiveOn: event.target.value })}
            aria-invalid={missing.effectiveOn}
            aria-describedby={missing.effectiveOn ? `${id}-date` : undefined}
          />
        </label>
        {missing.effectiveOn ? (
          <p id={`${id}-date`} className="subscription-field-error">
            {t('subscription.policy.manage.dateRequired')}
          </p>
        ) : null}
      </div>
      <ChoiceField
        label={t('subscription.policy.manage.reason')}
        value={draft.reason}
        choices={REASONS.map((reason) => [reason, t(`subscription.policy.reasons.${reason}`)] as const)}
        missing={missing.reason ? t('subscription.policy.manage.reasonRequired') : null}
        onChange={(reason) => change({ reason })}
      />
      {offer ? (
        <>
          <div className="subscription-field">
            <label>
              {t('subscription.policy.endorsement.plan')}
              <select value={draft.plan} onChange={(event) => choosePlan(event.target.value)}>
                {offer.plans.map((plan) => (
                  <option key={plan.code} value={plan.code}>
                    {planName(offer, plan.code)}
                  </option>
                ))}
              </select>
            </label>
          </div>
          {coverages.length > 0 ? (
            <fieldset className="subscription-field">
              <legend>{t('subscription.policy.endorsement.coverages')}</legend>
              {coverages.map((coverage) => (
                <label key={coverage.code}>
                  <input
                    type="checkbox"
                    checked={draft.options.includes(coverage.code)}
                    onChange={(event) =>
                      change({
                        options: event.target.checked
                          ? [...draft.options, coverage.code]
                          : draft.options.filter((option) => option !== coverage.code),
                      })
                    }
                  />{' '}
                  {coverage.name}
                </label>
              ))}
            </fieldset>
          ) : null}
          {model && model.questions.length > 0 ? (
            <section aria-label={t('subscription.policy.endorsement.declaration')}>
              <QuestionnaireForm
                model={model}
                values={values}
                onChange={(question, value) => change({ values: { ...draft.values, [question]: value } })}
                errors={fieldErrors}
                currency={offer.currency}
                disabled={pending}
              />
            </section>
          ) : null}
        </>
      ) : offerQuery.isError ? (
        <p role="alert" className="subscription-error">
          {t('subscription.loadFailed', { message: messageOf(offerQuery.error) })}
        </p>
      ) : (
        <p role="status">{t('subscription.loading')}</p>
      )}
      <NoteField value={draft.note} onChange={(note) => change({ note })} />
      {simulation !== null ? (
        <section className="subscription-notice" aria-label={t('subscription.policy.endorsement.simulated')}>
          <p className="subscription-hint">{t('subscription.policy.endorsement.simulatedHelp')}</p>
          {simulation.changes.length > 0 ? (
            <table className="subscription-table" aria-label={t('subscription.policy.endorsement.changes')}>
              <thead>
                <tr>
                  <th scope="col">{t('subscription.policy.endorsement.question')}</th>
                  <th scope="col">{t('subscription.policy.endorsement.before')}</th>
                  <th scope="col">{t('subscription.policy.endorsement.after')}</th>
                </tr>
              </thead>
              <tbody>
                {simulation.changes.map((item) => (
                  <tr key={item.question}>
                    <th scope="row">{item.label}</th>
                    <td>{answerText(item, item.before)}</td>
                    <td>{answerText(item, item.after)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          ) : null}
          <Facts facts={simulationFacts(simulation)} />
          {simulation.warnings.length > 0 ? (
            <div>
              <p>{t('subscription.policy.endorsement.warnings')}</p>
              <ul>
                {simulation.warnings.map((warning) => (
                  <li key={warning.code}>{warning.message}</li>
                ))}
              </ul>
            </div>
          ) : null}
        </section>
      ) : null}
      {stale ? (
        <p role="alert" className="subscription-error">
          {t('subscription.policy.endorsement.stale')}
        </p>
      ) : null}
      {failure ? (
        <p role="alert" className="subscription-error">
          {t('subscription.policy.manage.failed', { message: messageOf(failure) })}
        </p>
      ) : null}
      <div className="subscription-actions">
        <Button
          variant={simulation !== null ? 'secondary' : 'primary'}
          disabled={pending || !offer}
          onClick={() => {
            const input = prepare();
            if (input) {
              setStale(false);
              record.reset();
              simulate.mutate(input);
            }
          }}
        >
          {t('subscription.policy.endorsement.simulate')}
        </Button>
        {simulation !== null ? (
          <Button
            disabled={pending}
            onClick={() => {
              const input = prepare();
              if (input) {
                record.mutate(input);
              }
            }}
          >
            {t('subscription.policy.endorsement.confirm')}
          </Button>
        ) : null}
        <Button variant="secondary" disabled={pending} onClick={onClose}>
          {t('subscription.policy.manage.close')}
        </Button>
      </div>
    </div>
  );

  function simulationFacts(simulated: PolicyEndorsementSimulation): [string, ReactNode][] {
    const total = simulated.premiumChange.total;
    const sign = Math.sign(Number(total.amount));
    const transition = (before: string, after: string) =>
      t('subscription.policy.endorsement.transition', { before, after });
    const facts: [string, ReactNode][] = [
      [t('subscription.policy.manage.effectiveOn'), day(simulated.effectiveOn, locale)],
    ];
    if (simulated.planBefore !== simulated.planAfter) {
      facts.push([
        t('subscription.policy.endorsement.planChange'),
        transition(planName(offer, simulated.planBefore), planName(offer, simulated.planAfter)),
      ]);
    }
    if (!sameCodes(simulated.optionsBefore, simulated.optionsAfter)) {
      facts.push([
        t('subscription.policy.endorsement.optionsChange'),
        transition(coverageList(simulated.optionsBefore), coverageList(simulated.optionsAfter)),
      ]);
    }
    facts.push(
      [t('subscription.policy.endorsement.annualBefore'), <MoneyText money={simulated.annualPremiumBefore} locale={locale} />],
      [t('subscription.policy.endorsement.annualAfter'), <MoneyText money={simulated.annualPremiumAfter} locale={locale} />],
      sign > 0
        ? [t('subscription.policy.endorsement.additional'), <MoneyText money={total} locale={locale} />]
        : sign < 0
          ? [t('subscription.policy.endorsement.refund'), <MoneyText money={absolute(total)} locale={locale} />]
          : [t('subscription.policy.endorsement.premiumChange'), t('subscription.policy.endorsement.noPremiumChange')],
      [
        t('subscription.policy.endorsement.attestation'),
        t(`subscription.policy.endorsement.${simulated.newAttestation ? 'attestationNew' : 'attestationKept'}`),
      ],
    );
    return facts;
  }
}
