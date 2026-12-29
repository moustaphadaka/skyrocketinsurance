import type {
  Policy,
  PolicyCancellationReason,
  PolicyEndorsement,
  PolicyCancellationSimulation,
  PolicySuspensionReason,
  PolicyTransaction,
  PolicyWithEtag,
  ProductOffer,
} from '@skyrocket/api-client';
import { Button, MoneyText } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useApi } from '../api';
import { dateTime, day, messageOf, problemOf } from '../format';
import { planName } from '../quotes/labels';
import { Facts, Section } from '../sections';
import { AnnulForm, DuplicateForm } from './AnnulmentForms';
import { absolute, EndorsementForm, optionsChanged, useAnswerText, useCoverageList } from './EndorsementForm';
import { ChoiceField, NoteField, noteOf, transactionsKey, useRefreshPolicy } from './management-fields';

export { transactionsKey };

const CANCELLATION_REASONS: readonly PolicyCancellationReason[] = [
  'INSURED_REQUEST',
  'VEHICLE_SOLD',
  'DEATH',
  'NON_PAYMENT',
  'AFTER_CLAIM',
  'AGGRAVATION_REFUSED',
];
const SUSPENSION_REASONS: readonly PolicySuspensionReason[] = ['VEHICLE_IMMOBILISED', 'UNPAID_PREMIUM'];

/** Actes datés (suspension, remise en vigueur, résiliation) : une date d'effet dans la période du contrat. */
type DatedAction = 'cancel' | 'suspend' | 'reinstate';
type Action = DatedAction | 'endorsePolicy' | 'annul' | 'issueDuplicate';
const ACTIONS: readonly Action[] = ['endorsePolicy', 'suspend', 'reinstate', 'cancel', 'annul', 'issueDuplicate'];

/** Historique du contrat, au plus 200 transactions (bien au-delà de la vie d'un contrat d'un an). */
export function usePolicyTransactions(policyId: string) {
  const api = useApi();
  return useQuery({ queryKey: transactionsKey(policyId), queryFn: () => api.listPolicyTransactions(policyId, { limit: 200 }) });
}

/** Résiliation enregistrée du contrat, s'il y en a une. */
export function cancellationOf(transactions: readonly PolicyTransaction[] | undefined): PolicyTransaction | undefined {
  return transactions?.find((transaction) => transaction.type === 'CANCELLATION');
}

/** Annulation enregistrée du contrat, s'il y en a une : elle l'efface depuis son début. */
export function annulmentOf(transactions: readonly PolicyTransaction[] | undefined): PolicyTransaction | undefined {
  return transactions?.find((transaction) => transaction.type === 'ANNULMENT');
}

/**
 * Historique du contrat (ADR-0006) : transactions immuables dans l'ordre, avec leur date d'effet, leur motif, leur
 * ristourne ou leur remboursement, leur enregistrement et le PDF à télécharger (avenant, ou duplicata délivré).
 */
export function PolicyHistory({ policyId, offer }: { policyId: string; offer?: ProductOffer | undefined }) {
  const { t, locale } = useTranslation();
  const api = useApi();
  const loaded = usePolicyTransactions(policyId);
  const [busy, setBusy] = useState<number | null>(null);
  const [failed, setFailed] = useState(false);
  const title = t('subscription.policy.history.title');

  async function download(transaction: PolicyTransaction) {
    const href = (transaction._links.endorsement ?? transaction._links.document)?.href;
    if (!href) {
      return;
    }
    setBusy(transaction.sequence);
    setFailed(false);
    try {
      const pdf = await api.policyDocument(policyId, href.slice(href.lastIndexOf('/') + 1));
      const url = URL.createObjectURL(pdf);
      const link = window.document.createElement('a');
      link.href = url;
      link.download = t(
        transaction.type === 'DUPLICATE' ? 'subscription.policy.history.duplicateFileName' : 'subscription.policy.history.fileName',
        { sequence: transaction.sequence },
      );
      link.click();
      URL.revokeObjectURL(url);
    } catch {
      setFailed(true);
    } finally {
      setBusy(null);
    }
  }

  return (
    <Section title={title}>
      {loaded.isLoading ? (
        <p role="status">{t('subscription.loading')}</p>
      ) : loaded.isError || !loaded.data ? (
        <p role="alert" className="subscription-error">
          {t('subscription.loadFailed', { message: messageOf(loaded.error) })}
        </p>
      ) : (
        <>
          {failed ? (
            <p role="alert" className="subscription-error">
              {t('subscription.policy.downloadFailed')}
            </p>
          ) : null}
          <table className="subscription-table" aria-label={title}>
            <thead>
              <tr>
                <th scope="col">{t('subscription.policy.history.sequence')}</th>
                <th scope="col">{t('subscription.policy.history.type')}</th>
                <th scope="col">{t('subscription.policy.history.effectiveOn')}</th>
                <th scope="col">{t('subscription.policy.history.reason')}</th>
                <th scope="col">{t('subscription.policy.history.refund')}</th>
                <th scope="col">{t('subscription.policy.history.endsOn')}</th>
                <th scope="col">{t('subscription.policy.history.recorded')}</th>
                <th scope="col">{t('subscription.policy.history.endorsement')}</th>
              </tr>
            </thead>
            <tbody>
              {loaded.data.items.map((transaction) => (
                <tr key={transaction.id}>
                  <th scope="row">{transaction.sequence}</th>
                  <td>
                    {t(`subscription.policy.history.types.${transaction.type}`)}
                    {transaction.duplicateOf ? (
                      <span className="subscription-hint"> · {t(`subscription.policy.kinds.${transaction.duplicateOf}`)}</span>
                    ) : null}
                  </td>
                  <td>{day(transaction.effectiveOn, locale)}</td>
                  <td>
                    {transaction.reason ? t(`subscription.policy.reasons.${transaction.reason}`) : t('subscription.none')}
                    {transaction.note ? <span className="subscription-hint"> · {transaction.note}</span> : null}
                    {transaction.endorsement ? <EndorsementChanges endorsement={transaction.endorsement} offer={offer} /> : null}
                  </td>
                  <td>
                    {transaction.endorsement ? (
                      <PremiumChange endorsement={transaction.endorsement} />
                    ) : transaction.refund ? (
                      <MoneyText money={transaction.refund} locale={locale} />
                    ) : (
                      t('subscription.none')
                    )}
                  </td>
                  <td>{day(transaction.endsOn, locale)}</td>
                  <td>
                    {t('subscription.policy.history.recordedBy', {
                      date: dateTime(transaction.recordedAt, locale),
                      user: transaction.recordedBy,
                    })}
                  </td>
                  <td>
                    {transaction._links.endorsement ?? transaction._links.document ? (
                      <Button
                        variant="secondary"
                        disabled={busy !== null}
                        aria-label={t(
                          transaction.type === 'DUPLICATE'
                            ? 'subscription.policy.history.downloadDuplicate'
                            : 'subscription.policy.history.download',
                          { sequence: transaction.sequence },
                        )}
                        onClick={() => void download(transaction)}
                      >
                        {t('subscription.policy.downloadAction')}
                      </Button>
                    ) : (
                      t('subscription.none')
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </>
      )}
    </Section>
  );
}

/** Ce que l'avenant a changé : formule, garanties optionnelles, puis chaque réponse contractuelle. */
function EndorsementChanges({ endorsement, offer }: { endorsement: PolicyEndorsement; offer: ProductOffer | undefined }) {
  const { t } = useTranslation();
  const answerText = useAnswerText(offer);
  const coverageList = useCoverageList(offer);
  const lines: string[] = [];
  if (endorsement.planBefore !== endorsement.planAfter) {
    lines.push(
      t('subscription.policy.history.planChange', {
        before: planName(offer, endorsement.planBefore),
        after: planName(offer, endorsement.planAfter),
      }),
    );
  }
  if (optionsChanged(endorsement.optionsBefore, endorsement.optionsAfter)) {
    lines.push(
      t('subscription.policy.history.optionsChange', {
        before: coverageList(endorsement.optionsBefore),
        after: coverageList(endorsement.optionsAfter),
      }),
    );
  }
  for (const change of endorsement.changes) {
    lines.push(
      t('subscription.policy.history.change', {
        label: change.label,
        before: answerText(change.question, change.before),
        after: answerText(change.question, change.after),
      }),
    );
  }
  return lines.length > 0 ? (
    <ul className="subscription-hint">
      {lines.map((line) => (
        <li key={line}>{line}</li>
      ))}
    </ul>
  ) : null;
}

/** Écart de prime de l'avenant : prime complémentaire, ristourne (en positif), ou aucun. */
function PremiumChange({ endorsement }: { endorsement: PolicyEndorsement }) {
  const { t, locale } = useTranslation();
  const total = endorsement.premiumChange.total;
  const sign = Math.sign(Number(total.amount));
  if (sign === 0) {
    return <>{t('subscription.none')}</>;
  }
  return (
    <>
      {t(sign > 0 ? 'subscription.policy.history.additional' : 'subscription.policy.history.endorsementRefund')}{' '}
      <MoneyText money={sign > 0 ? total : absolute(total)} locale={locale} />
    </>
  );
}

/**
 * Gestion du contrat : les actions dont le serveur donne le gabarit HAL-FORMS (modifier par avenant, suspendre, remettre en vigueur,
 * résilier ou annuler après simulation, sous If-Match du contrat lu ; délivrer un duplicata). Rien n'apparaît sans
 * gabarit : un contrat annulé n'en a aucun.
 */
export function PolicyManagement({
  policy,
  etag,
  onRecorded,
}: {
  policy: Policy;
  etag: string;
  onRecorded: (message: string) => void;
}) {
  const { t } = useTranslation();
  const [open, setOpen] = useState<Action | null>(null);
  const available = ACTIONS.filter((action) => policy._templates?.[action] !== undefined);
  if (available.length === 0) {
    return null;
  }
  const current = open !== null && available.includes(open) ? open : null;
  const form = {
    policy,
    etag,
    onClose: () => setOpen(null),
    onRecorded: (message: string) => {
      setOpen(null);
      onRecorded(message);
    },
  };
  return (
    <Section title={t('subscription.policy.manage.title')}>
      {current === null ? (
        <div className="subscription-actions">
          {available.map((action) => (
            <Button key={action} variant="secondary" onClick={() => setOpen(action)}>
              {t(`subscription.policy.manage.actions.${action}`)}
            </Button>
          ))}
        </div>
      ) : current === 'endorsePolicy' ? (
        <EndorsementForm key={current} {...form} />
      ) : current === 'annul' ? (
        <AnnulForm key={current} {...form} />
      ) : current === 'issueDuplicate' ? (
        <DuplicateForm key={current} {...form} />
      ) : (
        <ActionForm key={current} action={current} {...form} />
      )}
    </Section>
  );
}

interface ActionInput {
  effectiveOn: string;
  reason: string;
  note: string;
  extendTerm: boolean;
}

function ActionForm({
  action,
  policy,
  etag,
  onClose,
  onRecorded,
}: {
  action: DatedAction;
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
  const [input, setInput] = useState<ActionInput>({ effectiveOn: '', reason: '', note: '', extendTerm: false });
  const [missing, setMissing] = useState({ effectiveOn: false, reason: false });
  const [simulation, setSimulation] = useState<PolicyCancellationSimulation | null>(null);
  const reasons = action === 'cancel' ? CANCELLATION_REASONS : action === 'suspend' ? SUSPENSION_REASONS : [];
  const simulates = action === 'cancel' && policy._templates?.simulateCancellation !== undefined;
  const note = noteOf(input.note);
  const record = useMutation({
    mutationFn: (): Promise<PolicyWithEtag> => {
      if (action === 'cancel') {
        return api.cancelPolicy(policy.id, etag, {
          effectiveOn: input.effectiveOn,
          reason: input.reason as PolicyCancellationReason,
          ...note,
        });
      }
      if (action === 'suspend') {
        return api.suspendPolicy(policy.id, etag, {
          effectiveOn: input.effectiveOn,
          reason: input.reason as PolicySuspensionReason,
          ...note,
        });
      }
      return api.reinstatePolicy(policy.id, etag, { effectiveOn: input.effectiveOn, extendTerm: input.extendTerm });
    },
    onSuccess: async (result) => {
      queryClient.setQueryData(['policy', policy.id], result);
      onRecorded(t(`subscription.policy.manage.recorded.${action}`));
      await refresh();
    },
    // Contrat changé entre-temps (412) : relire pour montrer son état actuel.
    onError: (error) => (problemOf(error)?.status === 412 ? refresh() : undefined),
  });
  const simulate = useMutation({
    mutationFn: () =>
      api.simulatePolicyCancellation(policy.id, {
        effectiveOn: input.effectiveOn,
        reason: input.reason as PolicyCancellationReason,
      }),
    onSuccess: setSimulation,
  });

  const change = (next: Partial<ActionInput>) => {
    setInput((previous) => ({ ...previous, ...next }));
    setMissing({ effectiveOn: false, reason: false });
    if (next.effectiveOn !== undefined || next.reason !== undefined) {
      // La simulation ne vaut que pour la date et le motif simulés.
      setSimulation(null);
      simulate.reset();
    }
    record.reset();
  };
  const valid = () => {
    const absent = { effectiveOn: input.effectiveOn === '', reason: reasons.length > 0 && input.reason === '' };
    setMissing(absent);
    return !absent.effectiveOn && !absent.reason;
  };
  const failure = record.error ?? simulate.error;
  const pending = record.isPending || simulate.isPending;
  const confirmable = !simulates || simulation !== null;

  return (
    <div className="subscription-notice">
      <p className="subscription-hint">{t(`subscription.policy.manage.help.${action}`)}</p>
      <div className="subscription-field">
        <label>
          {t('subscription.policy.manage.effectiveOn')}
          <input
            type="date"
            value={input.effectiveOn}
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
      {reasons.length > 0 ? (
        <ChoiceField
          label={t('subscription.policy.manage.reason')}
          value={input.reason}
          choices={reasons.map((reason) => [reason, t(`subscription.policy.reasons.${reason}`)] as const)}
          missing={missing.reason ? t('subscription.policy.manage.reasonRequired') : null}
          help={t(`subscription.policy.manage.reasonHelp.${action}`)}
          onChange={(reason) => change({ reason })}
        />
      ) : null}
      {action === 'reinstate' ? (
        <div className="subscription-field">
          <label>
            <input type="checkbox" checked={input.extendTerm} onChange={(event) => change({ extendTerm: event.target.checked })} />{' '}
            {t('subscription.policy.manage.extendTerm')}
          </label>
        </div>
      ) : (
        <NoteField value={input.note} onChange={(value) => change({ note: value })} />
      )}
      {simulation !== null ? (
        <section className="subscription-notice" aria-label={t('subscription.policy.manage.simulated')}>
          <p className="subscription-hint">{t('subscription.policy.manage.simulatedHelp')}</p>
          <Facts
            facts={[
              [t('subscription.policy.manage.refund'), <MoneyText money={simulation.refund} locale={locale} />],
              [
                t('subscription.policy.manage.prorata'),
                t('subscription.policy.manage.days', { unexpired: simulation.unexpiredDays, term: simulation.termDays }),
              ],
              [
                t('subscription.policy.manage.attestation'),
                t('subscription.policy.manage.revokedFrom', { date: day(simulation.attestationRevokedFrom.slice(0, 10), locale) }),
              ],
              [t('subscription.policy.manage.statusAfter'), t(`subscription.policy.statuses.${simulation.statusAfter}`)],
              [
                t('subscription.policy.manage.refundDue'),
                simulation.refundDue ? (
                  <MoneyText money={simulation.refundDue.total} locale={locale} />
                ) : (
                  t('subscription.policy.manage.noRefund')
                ),
              ],
              [t('subscription.policy.manage.cancelledInvoices'), String(simulation.cancelledInvoices)],
            ]}
          />
        </section>
      ) : null}
      {failure ? (
        <p role="alert" className="subscription-error">
          {t('subscription.policy.manage.failed', { message: messageOf(failure) })}
        </p>
      ) : null}
      <div className="subscription-actions">
        {simulates ? (
          <Button
            variant={confirmable ? 'secondary' : 'primary'}
            disabled={pending}
            onClick={() => {
              if (valid()) {
                simulate.mutate();
              }
            }}
          >
            {t('subscription.policy.manage.simulate')}
          </Button>
        ) : null}
        {confirmable ? (
          <Button
            disabled={pending}
            onClick={() => {
              if (valid()) {
                record.mutate();
              }
            }}
          >
            {t(`subscription.policy.manage.confirm.${action}`)}
          </Button>
        ) : null}
        <Button variant="secondary" disabled={pending} onClick={onClose}>
          {t('subscription.policy.manage.close')}
        </Button>
      </div>
    </div>
  );
}
