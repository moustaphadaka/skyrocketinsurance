import type {
  Policy,
  PolicyAnnulmentReason,
  PolicyAnnulmentSimulation,
  PolicyDuplicateDocument,
  PolicyDuplicateReason,
  PolicyWithEtag,
} from '@skyrocket/api-client';
import { Button, MoneyText } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useApi } from '../api';
import { messageOf, problemOf } from '../format';
import { Facts } from '../sections';
import { ChoiceField, NoteField, noteOf, useRefreshPolicy } from './management-fields';

const ANNULMENT_REASONS: readonly PolicyAnnulmentReason[] = ['ISSUANCE_ERROR', 'NULLITY'];
const DUPLICATE_DOCUMENTS: readonly PolicyDuplicateDocument[] = ['ATTESTATION', 'POLICY_SCHEDULE'];
const DUPLICATE_REASONS: readonly PolicyDuplicateReason[] = ['LOST', 'STOLEN', 'DAMAGED'];

interface FormProps {
  policy: Policy;
  etag: string;
  onClose: () => void;
  onRecorded: (message: string) => void;
}

/**
 * Annulation du contrat depuis son début (ADR-0006) : motif, simulation (remboursement, attestation annulée tout de
 * suite, état après), puis confirmation sous If-Match. La confirmation n'apparaît qu'après la simulation quand le
 * serveur en donne le gabarit.
 */
export function AnnulForm({ policy, etag, onClose, onRecorded }: FormProps) {
  const { t, locale } = useTranslation();
  const api = useApi();
  const queryClient = useQueryClient();
  const refresh = useRefreshPolicy(policy.id);
  const [reason, setReason] = useState('');
  const [note, setNote] = useState('');
  const [missing, setMissing] = useState(false);
  const [simulation, setSimulation] = useState<PolicyAnnulmentSimulation | null>(null);
  const simulates = policy._templates?.simulateAnnulment !== undefined;

  const record = useMutation({
    mutationFn: (): Promise<PolicyWithEtag> =>
      api.annulPolicy(policy.id, etag, { reason: reason as PolicyAnnulmentReason, ...noteOf(note) }),
    onSuccess: async (result) => {
      queryClient.setQueryData(['policy', policy.id], result);
      onRecorded(t('subscription.policy.manage.recorded.annul'));
      await refresh();
    },
    // Contrat changé entre-temps (412) : relire pour montrer son état actuel.
    onError: (error) => (problemOf(error)?.status === 412 ? refresh() : undefined),
  });
  const simulate = useMutation({
    mutationFn: () => api.simulatePolicyAnnulment(policy.id, { reason: reason as PolicyAnnulmentReason }),
    onSuccess: setSimulation,
  });

  const valid = () => {
    setMissing(reason === '');
    return reason !== '';
  };
  const failure = record.error ?? simulate.error;
  const pending = record.isPending || simulate.isPending;
  const confirmable = !simulates || simulation !== null;

  return (
    <div className="subscription-notice">
      <p className="subscription-hint">{t('subscription.policy.manage.help.annul')}</p>
      <ChoiceField
        label={t('subscription.policy.manage.reason')}
        value={reason}
        choices={ANNULMENT_REASONS.map((code) => [code, t(`subscription.policy.reasons.${code}`)] as const)}
        missing={missing ? t('subscription.policy.manage.reasonRequired') : null}
        help={t('subscription.policy.manage.reasonHelp.annul')}
        onChange={(value) => {
          setReason(value);
          setMissing(false);
          // La simulation ne vaut que pour le motif simulé.
          setSimulation(null);
          simulate.reset();
          record.reset();
        }}
      />
      <NoteField
        value={note}
        onChange={(value) => {
          setNote(value);
          record.reset();
        }}
      />
      {simulation !== null ? (
        <section className="subscription-notice" aria-label={t('subscription.policy.manage.annulSimulated')}>
          <p className="subscription-hint">{t('subscription.policy.manage.simulatedHelp')}</p>
          <Facts
            facts={[
              [t('subscription.policy.manage.annulRefund'), <MoneyText money={simulation.refund} locale={locale} />],
              [t('subscription.policy.manage.attestation'), t('subscription.policy.manage.revokedNow')],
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
            {t('subscription.policy.manage.simulateAnnul')}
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
            {t('subscription.policy.manage.confirm.annul')}
          </Button>
        ) : null}
        <Button variant="secondary" disabled={pending} onClick={onClose}>
          {t('subscription.policy.manage.close')}
        </Button>
      </div>
    </div>
  );
}

/**
 * Duplicata d'un document perdu, volé ou détérioré (ADR-0006) : document et motif, sans frais ni If-Match. Le
 * duplicata s'inscrit à l'historique, d'où se télécharge son PDF.
 */
export function DuplicateForm({ policy, onClose, onRecorded }: FormProps) {
  const { t } = useTranslation();
  const api = useApi();
  const refresh = useRefreshPolicy(policy.id);
  const [document, setDocument] = useState('');
  const [reason, setReason] = useState('');
  const [note, setNote] = useState('');
  const [missing, setMissing] = useState({ document: false, reason: false });

  const record = useMutation({
    mutationFn: () =>
      api.issuePolicyDuplicate(policy.id, {
        document: document as PolicyDuplicateDocument,
        reason: reason as PolicyDuplicateReason,
        ...noteOf(note),
      }),
    onSuccess: async () => {
      onRecorded(t('subscription.policy.manage.recorded.issueDuplicate'));
      await refresh();
    },
  });
  const change = (next: () => void) => {
    next();
    setMissing({ document: false, reason: false });
    record.reset();
  };

  return (
    <div className="subscription-notice">
      <p className="subscription-hint">{t('subscription.policy.manage.help.issueDuplicate')}</p>
      <ChoiceField
        label={t('subscription.policy.manage.document')}
        value={document}
        choices={DUPLICATE_DOCUMENTS.map((code) => [code, t(`subscription.policy.kinds.${code}`)] as const)}
        missing={missing.document ? t('subscription.policy.manage.documentRequired') : null}
        onChange={(value) => change(() => setDocument(value))}
      />
      <ChoiceField
        label={t('subscription.policy.manage.reason')}
        value={reason}
        choices={DUPLICATE_REASONS.map((code) => [code, t(`subscription.policy.reasons.${code}`)] as const)}
        missing={missing.reason ? t('subscription.policy.manage.reasonRequired') : null}
        onChange={(value) => change(() => setReason(value))}
      />
      <NoteField value={note} onChange={(value) => change(() => setNote(value))} />
      {record.error ? (
        <p role="alert" className="subscription-error">
          {t('subscription.policy.manage.failed', { message: messageOf(record.error) })}
        </p>
      ) : null}
      <div className="subscription-actions">
        <Button
          disabled={record.isPending}
          onClick={() => {
            const absent = { document: document === '', reason: reason === '' };
            setMissing(absent);
            if (!absent.document && !absent.reason) {
              record.mutate();
            }
          }}
        >
          {t('subscription.policy.manage.confirm.issueDuplicate')}
        </Button>
        <Button variant="secondary" disabled={record.isPending} onClick={onClose}>
          {t('subscription.policy.manage.close')}
        </Button>
      </div>
    </div>
  );
}
