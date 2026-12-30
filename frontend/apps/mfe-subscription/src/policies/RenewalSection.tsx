import type {
  Policy,
  PolicyNonRenewalReason,
  PolicyRenewalInput,
  PolicyRenewalSimulation,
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
import { useState, type ReactNode } from 'react';
import { useApi } from '../api';
import { day, messageOf, problemOf } from '../format';
import { Facts, Section } from '../sections';
import { useAnswerText } from './EndorsementForm';
import { ChoiceField, NoteField, noteOf, useRefreshPolicy } from './management-fields';

const REASONS: readonly PolicyNonRenewalReason[] = ['INSURED_REQUEST', 'INSURER_DECISION'];

type Form = 'prepare' | 'decline';

/**
 * Conditions de vente seules : au renouvellement, seules les réponses non contractuelles des étapes de vente (remise,
 * fractionnement) se revoient ; le besoin exprimé reste (devoir de conseil) et le risque change par avenant.
 */
export function saleTermsModel(questionnaire: QuestionnaireModel): QuestionnaireModel {
  const steps = questionnaire.steps.filter((step) => step.purpose === 'SALE');
  const codes = new Set(steps.map((step) => step.code));
  return {
    steps,
    questions: questionnaire.questions.filter((question) => !question.contractual && codes.has(question.step)),
  };
}

function sameValue(left: unknown, right: unknown): boolean {
  return JSON.stringify(left ?? null) === JSON.stringify(right ?? null);
}

/**
 * Renouvellement du contrat (§5.7, ADR-0047) : état de la fenêtre ou de la proposition du terme suivant, et les actes
 * dont le serveur donne le gabarit HAL-FORMS : préparer (ou revoir) la proposition après simulation, ne pas renouveler.
 * Rien n'apparaît sans gabarit ni proposition : courtier, contrat résilié ou annulé.
 */
export function RenewalSection({
  policy,
  etag,
  onRecorded,
}: {
  policy: Policy;
  etag: string;
  onRecorded: (message: string) => void;
}) {
  const { t, locale } = useTranslation();
  const [open, setOpen] = useState<Form | null>(null);
  const canPrepare = policy._templates?.preparePolicyRenewal !== undefined;
  const canDecline = policy._templates?.declinePolicyRenewal !== undefined;
  const renewal = policy.renewal;
  if (!canPrepare && !canDecline && !renewal) {
    return null;
  }
  const current = open === 'prepare' && canPrepare ? open : open === 'decline' && canDecline ? open : null;
  const form = {
    policy,
    etag,
    onClose: () => setOpen(null),
    onRecorded: (message: string) => {
      setOpen(null);
      onRecorded(message);
    },
  };
  const period = (from: string, to: string) =>
    t('subscription.policy.renewal.periodValue', { from: day(from, locale), to: day(to, locale) });
  return (
    <Section title={t('subscription.policy.renewal.title')}>
      {renewal ? (
        <>
          <Facts
            facts={[
              [t('subscription.policy.renewal.state'), t(`subscription.policy.renewal.states.${renewal.state}`)],
              [t('subscription.policy.renewal.proposedTerm'), t('subscription.policy.renewal.termValue', { term: renewal.term })],
              [t('subscription.policy.renewal.proposedPeriod'), period(renewal.startsOn, renewal.endsOn)],
              [t('subscription.policy.renewal.mode'), t(`subscription.policy.renewal.modes.${renewal.mode}`)],
              [t('subscription.policy.renewal.termTotal'), <MoneyText money={renewal.total} locale={locale} />],
            ]}
          />
          {renewal.state === 'PROPOSED' ? (
            <p className="subscription-hint">{t('subscription.policy.renewal.proposedHint', { term: renewal.term })}</p>
          ) : null}
        </>
      ) : canPrepare ? (
        <p>{t('subscription.policy.renewal.open', { date: day(policy.endsOn, locale) })}</p>
      ) : canDecline ? (
        <p>{t('subscription.policy.renewal.opensBefore', { date: day(policy.endsOn, locale) })}</p>
      ) : null}
      {current === 'prepare' ? (
        <PrepareForm key={current} {...form} />
      ) : current === 'decline' ? (
        <DeclineForm key={current} {...form} />
      ) : canPrepare || canDecline ? (
        <div className="subscription-actions">
          {canPrepare ? (
            <Button variant="secondary" onClick={() => setOpen('prepare')}>
              {t(`subscription.policy.renewal.actions.${renewal?.state === 'PROPOSED' ? 'review' : 'prepare'}`)}
            </Button>
          ) : null}
          {canDecline ? (
            <Button variant="secondary" onClick={() => setOpen('decline')}>
              {t('subscription.policy.renewal.actions.decline')}
            </Button>
          ) : null}
        </div>
      ) : null}
    </Section>
  );
}

interface FormProps {
  policy: Policy;
  etag: string;
  onClose: () => void;
  onRecorded: (message: string) => void;
}

/**
 * Proposition de renouvellement : conditions de vente du contrat préremplies, simulation (terme, période, mode,
 * version, primes TTC des deux termes, conditions revues), puis proposition sous If-Match du contrat lu. Un contrat
 * changé entre-temps (412) est relu avant de resimuler.
 */
function PrepareForm({ policy, etag, onClose, onRecorded }: FormProps) {
  const { t, locale } = useTranslation();
  const api = useApi();
  const queryClient = useQueryClient();
  const refresh = useRefreshPolicy(policy.id);
  const { code, version } = policy.product;
  const offerQuery = useQuery({ queryKey: ['offer', code, version], queryFn: () => api.getProductOffer(code, version) });
  const offer: ProductOffer | undefined = offerQuery.data;
  const model = offer?.questionnaire ? saleTermsModel(offer.questionnaire) : undefined;
  const [edited, setEdited] = useState<Record<string, AnswerValue>>({});
  const [note, setNote] = useState('');
  const values = model ? { ...valuesFromAnswers(model, policy.answers), ...edited } : {};
  const [local, setLocal] = useState<Map<string, string>>(new Map());
  const [simulation, setSimulation] = useState<PolicyRenewalSimulation | null>(null);
  const [stale, setStale] = useState(false);
  const answerText = useAnswerText(offer);

  /** Corps : les conditions de vente changées seulement, et la note ; null si une réponse est fautive. */
  const prepareInput = (withNote: boolean): PolicyRenewalInput | null => {
    const input: PolicyRenewalInput = {};
    if (model) {
      const payload = answersPayload(model, values);
      setLocal(new Map([...payload.errors].map(([pointer, error]) => [pointer, t(`questionnaire.errors.${error.key}`, error.params)])));
      if (payload.errors.size > 0) {
        return null;
      }
      const changed = Object.entries(payload.answers).filter(([question, value]) => !sameValue(value, policy.answers?.[question]));
      if (changed.length > 0) {
        input.answers = Object.fromEntries(changed);
      }
    }
    return withNote ? { ...input, ...noteOf(note) } : input;
  };
  const simulate = useMutation({
    mutationFn: (input: PolicyRenewalInput) => api.simulatePolicyRenewal(policy.id, input),
    onSuccess: setSimulation,
  });
  const record = useMutation({
    mutationFn: (input: PolicyRenewalInput) => api.preparePolicyRenewal(policy.id, etag, input),
    onSuccess: async (result) => {
      onRecorded(t('subscription.policy.renewal.prepared', { term: result.renewal.term }));
      await queryClient.invalidateQueries({ queryKey: ['policy', policy.id] });
      await refresh();
    },
    onError: async (error) => {
      if (problemOf(error)?.status === 412) {
        setSimulation(null);
        setStale(true);
        await refresh();
      }
    },
  });
  const change = (next: Record<string, AnswerValue>) => {
    setEdited(next);
    setSimulation(null);
    setStale(false);
    simulate.reset();
    record.reset();
  };
  const failure = stale ? null : (record.error ?? simulate.error);
  const fieldErrors = new Map(local);
  for (const error of problemOf(failure)?.errors ?? []) {
    if (error.pointer.startsWith('/answers/')) {
      fieldErrors.set(error.pointer, error.message);
    }
  }
  const pending = record.isPending || simulate.isPending;

  return (
    <div className="subscription-notice">
      <p className="subscription-hint">{t('subscription.policy.renewal.help.prepare')}</p>
      {offer ? (
        model && model.questions.length > 0 ? (
          <section aria-label={t('subscription.policy.renewal.conditions')}>
            <QuestionnaireForm
              model={model}
              values={values}
              onChange={(question, value) => change({ ...edited, [question]: value })}
              errors={fieldErrors}
              currency={offer.currency}
              disabled={pending}
            />
          </section>
        ) : (
          <p className="subscription-hint">{t('subscription.policy.renewal.noConditions')}</p>
        )
      ) : offerQuery.isError ? (
        <p role="alert" className="subscription-error">
          {t('subscription.loadFailed', { message: messageOf(offerQuery.error) })}
        </p>
      ) : (
        <p role="status">{t('subscription.loading')}</p>
      )}
      <NoteField value={note} onChange={setNote} />
      {simulation !== null ? (
        <section className="subscription-notice" aria-label={t('subscription.policy.renewal.simulated')}>
          <p className="subscription-hint">{t('subscription.policy.renewal.simulatedHelp')}</p>
          {simulation.changes.length > 0 ? (
            <table className="subscription-table" aria-label={t('subscription.policy.renewal.changes')}>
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
                    <td>{answerText(item.question, item.before)}</td>
                    <td>{answerText(item.question, item.after)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          ) : null}
          <Facts facts={simulationFacts(simulation)} />
          {simulation.warnings.length > 0 ? (
            <div>
              <p>{t('subscription.policy.renewal.warnings')}</p>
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
          {t('subscription.policy.renewal.stale')}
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
            const input = prepareInput(false);
            if (input) {
              setStale(false);
              record.reset();
              simulate.mutate(input);
            }
          }}
        >
          {t('subscription.policy.renewal.simulate')}
        </Button>
        {simulation !== null ? (
          <Button
            disabled={pending}
            onClick={() => {
              const input = prepareInput(true);
              if (input) {
                record.mutate(input);
              }
            }}
          >
            {t('subscription.policy.renewal.confirm')}
          </Button>
        ) : null}
        <Button variant="secondary" disabled={pending} onClick={onClose}>
          {t('subscription.policy.manage.close')}
        </Button>
      </div>
    </div>
  );

  function simulationFacts(simulated: PolicyRenewalSimulation): [string, ReactNode][] {
    return [
      [t('subscription.policy.renewal.proposedTerm'), t('subscription.policy.renewal.termValue', { term: simulated.term })],
      [
        t('subscription.policy.renewal.period'),
        t('subscription.policy.renewal.periodValue', {
          from: day(simulated.startsOn, locale),
          to: day(simulated.endsOn, locale),
        }),
      ],
      [t('subscription.policy.renewal.mode'), t(`subscription.policy.renewal.modes.${simulated.mode}`)],
      [
        t('subscription.policy.renewal.version'),
        simulated.versionBefore === simulated.versionAfter
          ? simulated.versionAfter
          : t('subscription.policy.renewal.versionChange', { before: simulated.versionBefore, after: simulated.versionAfter }),
      ],
      [t('subscription.policy.renewal.premiumBefore'), <MoneyText money={simulated.premiumBefore} locale={locale} />],
      [t('subscription.policy.renewal.premiumAfter'), <MoneyText money={simulated.premiumAfter} locale={locale} />],
    ];
  }
}

/** Non-renouvellement : motif obligatoire (assuré ou assureur), note facultative, sous If-Match du contrat lu. */
function DeclineForm({ policy, etag, onClose, onRecorded }: FormProps) {
  const { t } = useTranslation();
  const api = useApi();
  const queryClient = useQueryClient();
  const refresh = useRefreshPolicy(policy.id);
  const [reason, setReason] = useState('');
  const [note, setNote] = useState('');
  const [missing, setMissing] = useState(false);
  const record = useMutation({
    mutationFn: (): Promise<PolicyWithEtag> =>
      api.declinePolicyRenewal(policy.id, etag, { reason: reason as PolicyNonRenewalReason, ...noteOf(note) }),
    onSuccess: async (result) => {
      queryClient.setQueryData(['policy', policy.id], result);
      onRecorded(t('subscription.policy.renewal.declined'));
      await refresh();
    },
    // Contrat changé entre-temps (412) : relire pour montrer son état actuel.
    onError: (error) => (problemOf(error)?.status === 412 ? refresh() : undefined),
  });
  return (
    <div className="subscription-notice">
      <p className="subscription-hint">{t('subscription.policy.renewal.help.decline')}</p>
      <ChoiceField
        label={t('subscription.policy.manage.reason')}
        value={reason}
        choices={REASONS.map((code) => [code, t(`subscription.policy.reasons.${code}`)] as const)}
        missing={missing ? t('subscription.policy.manage.reasonRequired') : null}
        help={t('subscription.policy.renewal.reasonHelp')}
        onChange={(value) => {
          setReason(value);
          setMissing(false);
          record.reset();
        }}
      />
      <NoteField value={note} onChange={setNote} />
      {record.error ? (
        <p role="alert" className="subscription-error">
          {t('subscription.policy.manage.failed', { message: messageOf(record.error) })}
        </p>
      ) : null}
      <div className="subscription-actions">
        <Button
          disabled={record.isPending}
          onClick={() => {
            if (reason === '') {
              setMissing(true);
            } else {
              record.mutate();
            }
          }}
        >
          {t('subscription.policy.renewal.confirmDecline')}
        </Button>
        <Button variant="secondary" disabled={record.isPending} onClick={onClose}>
          {t('subscription.policy.manage.close')}
        </Button>
      </div>
    </div>
  );
}
