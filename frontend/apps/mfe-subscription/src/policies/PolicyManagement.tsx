import type {
  Policy,
  PolicyCancellationReason,
  PolicyCancellationSimulation,
  PolicySuspensionReason,
  PolicyTransaction,
  PolicyWithEtag,
} from '@skyrocket/api-client';
import { Button, MoneyText } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useApi } from '../api';
import { dateTime, day, messageOf, problemOf } from '../format';
import { Facts, Section } from '../sections';

/** Longueur maximale de la note d'un avenant (contrat policy.yaml). */
const MAX_NOTE = 500;

const CANCELLATION_REASONS: readonly PolicyCancellationReason[] = [
  'INSURED_REQUEST',
  'VEHICLE_SOLD',
  'DEATH',
  'NON_PAYMENT',
  'AFTER_CLAIM',
  'AGGRAVATION_REFUSED',
];
const SUSPENSION_REASONS: readonly PolicySuspensionReason[] = ['VEHICLE_IMMOBILISED', 'UNPAID_PREMIUM'];

type Action = 'cancel' | 'suspend' | 'reinstate';
const ACTIONS: readonly Action[] = ['suspend', 'reinstate', 'cancel'];

/** Clé de requête de l'historique d'un contrat, partagée par l'historique et la ligne d'état. */
export const transactionsKey = (policyId: string) => ['policy-transactions', policyId];

/** Historique du contrat, au plus 200 transactions (bien au-delà de la vie d'un contrat d'un an). */
export function usePolicyTransactions(policyId: string) {
  const api = useApi();
  return useQuery({ queryKey: transactionsKey(policyId), queryFn: () => api.listPolicyTransactions(policyId, { limit: 200 }) });
}

/** Résiliation enregistrée du contrat, s'il y en a une. */
export function cancellationOf(transactions: readonly PolicyTransaction[] | undefined): PolicyTransaction | undefined {
  return transactions?.find((transaction) => transaction.type === 'CANCELLATION');
}

/**
 * Historique du contrat (ADR-0006) : transactions immuables dans l'ordre, avec leur date d'effet, leur motif, leur
 * ristourne, leur enregistrement et l'avenant PDF à télécharger.
 */
export function PolicyHistory({ policyId }: { policyId: string }) {
  const { t, locale } = useTranslation();
  const api = useApi();
  const loaded = usePolicyTransactions(policyId);
  const [busy, setBusy] = useState<number | null>(null);
  const [failed, setFailed] = useState(false);
  const title = t('subscription.policy.history.title');

  async function download(transaction: PolicyTransaction) {
    const href = transaction._links.endorsement?.href;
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
      link.download = t('subscription.policy.history.fileName', { sequence: transaction.sequence });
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
                  <td>{t(`subscription.policy.history.types.${transaction.type}`)}</td>
                  <td>{day(transaction.effectiveOn, locale)}</td>
                  <td>
                    {transaction.reason ? t(`subscription.policy.reasons.${transaction.reason}`) : t('subscription.none')}
                    {transaction.note ? <span className="subscription-hint"> · {transaction.note}</span> : null}
                  </td>
                  <td>{transaction.refund ? <MoneyText money={transaction.refund} locale={locale} /> : t('subscription.none')}</td>
                  <td>{day(transaction.endsOn, locale)}</td>
                  <td>
                    {t('subscription.policy.history.recordedBy', {
                      date: dateTime(transaction.recordedAt, locale),
                      user: transaction.recordedBy,
                    })}
                  </td>
                  <td>
                    {transaction._links.endorsement ? (
                      <Button
                        variant="secondary"
                        disabled={busy !== null}
                        aria-label={t('subscription.policy.history.download', { sequence: transaction.sequence })}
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

/**
 * Gestion du contrat : les actions dont le serveur donne le gabarit HAL-FORMS (suspendre, remettre en vigueur,
 * résilier après simulation), chacune sous If-Match du contrat lu. Rien n'apparaît sans gabarit.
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
      ) : (
        <ActionForm
          key={current}
          action={current}
          policy={policy}
          etag={etag}
          onClose={() => setOpen(null)}
          onRecorded={(message) => {
            setOpen(null);
            onRecorded(message);
          }}
        />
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
  action: Action;
  policy: Policy;
  etag: string;
  onClose: () => void;
  onRecorded: (message: string) => void;
}) {
  const { t, locale } = useTranslation();
  const api = useApi();
  const queryClient = useQueryClient();
  const id = useId();
  const [input, setInput] = useState<ActionInput>({ effectiveOn: '', reason: '', note: '', extendTerm: false });
  const [missing, setMissing] = useState({ effectiveOn: false, reason: false });
  const [simulation, setSimulation] = useState<PolicyCancellationSimulation | null>(null);
  const reasons = action === 'cancel' ? CANCELLATION_REASONS : action === 'suspend' ? SUSPENSION_REASONS : [];
  const simulates = action === 'cancel' && policy._templates?.simulateCancellation !== undefined;
  const note = input.note.trim() === '' ? {} : { note: input.note.trim() };

  const refresh = () =>
    Promise.all([
      queryClient.invalidateQueries({ queryKey: ['policy', policy.id] }),
      queryClient.invalidateQueries({ queryKey: transactionsKey(policy.id) }),
      queryClient.invalidateQueries({ queryKey: ['attestation', policy.id] }),
    ]);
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
        <div className="subscription-field">
          <label>
            {t('subscription.policy.manage.reason')}
            <select
              value={input.reason}
              onChange={(event) => change({ reason: event.target.value })}
              aria-invalid={missing.reason}
              aria-describedby={missing.reason ? `${id}-reason` : undefined}
            >
              <option value="">{t('subscription.policy.manage.choose')}</option>
              {reasons.map((reason) => (
                <option key={reason} value={reason}>
                  {t(`subscription.policy.reasons.${reason}`)}
                </option>
              ))}
            </select>
          </label>
          {missing.reason ? (
            <p id={`${id}-reason`} className="subscription-field-error">
              {t('subscription.policy.manage.reasonRequired')}
            </p>
          ) : null}
          <p className="subscription-hint">{t(`subscription.policy.manage.reasonHelp.${action}`)}</p>
        </div>
      ) : null}
      {action === 'reinstate' ? (
        <div className="subscription-field">
          <label>
            <input type="checkbox" checked={input.extendTerm} onChange={(event) => change({ extendTerm: event.target.checked })} />{' '}
            {t('subscription.policy.manage.extendTerm')}
          </label>
        </div>
      ) : (
        <div className="subscription-field">
          <label>
            {t('subscription.policy.manage.note')}
            <textarea rows={2} maxLength={MAX_NOTE} value={input.note} onChange={(event) => change({ note: event.target.value })} />
          </label>
        </div>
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
