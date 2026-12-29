import type { PaymentProposal, PolicyInvoice, PolicyRefundInput } from '@skyrocket/api-client';
import { Button, MoneyText } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useApi } from '../api';
import { messageOf, problemOf } from '../format';
import { PaymentContent, waitingRefresh } from '../quotes/PaymentPanel';
import { Facts, Section } from '../sections';

/** Moyens d'un remboursement : jamais en espèces. */
const REFUND_METHODS: readonly PolicyRefundInput['method'][] = ['BANK_TRANSFER', 'CHEQUE', 'ORANGE_MONEY'];

/** Champs du remboursement que l'API peut désigner dans une erreur 400. */
const REFUND_FIELDS = ['method', 'reference', 'note'] as const;
type RefundField = (typeof REFUND_FIELDS)[number];

/**
 * Quittance lue seule (ETag, proposition, gabarits) et ses demandes de paiement complètes, les plus récentes d'abord ;
 * relue tant qu'une demande Orange Money attend le client.
 */
export function useInvoice(policyId: string, invoiceId: string) {
  const api = useApi();
  return useQuery({
    queryKey: ['invoice', policyId, invoiceId],
    queryFn: async () => {
      const read = await api.getPolicyInvoice(policyId, invoiceId);
      const items = await Promise.all(
        (read.invoice.payments ?? []).map(async (item) => (await api.getPaymentRequest(item.id)).payment),
      );
      return { ...read, items };
    },
    refetchInterval: (query) => waitingRefresh(query.state.data?.items[0]),
  });
}

/** Paiement que l'appelant peut demander pour l'échéance, dans la forme de celui d'un devis ; absent sans gabarit. */
function proposalOf(invoice: PolicyInvoice): PaymentProposal | undefined {
  const proposal = invoice.proposal;
  if (!proposal || invoice._templates?.requestPayment === undefined) return undefined;
  return {
    amount: Number(proposal.amount.amount),
    currency: proposal.amount.currency,
    instalment: proposal.instalment,
    instalments: proposal.instalments,
    ...(proposal.payerPhone ? { payerPhone: proposal.payerPhone } : {}),
    methods: proposal.methods,
  };
}

/** Relit la quittance et le contrat, dont la ligne de la quittance et ses documents. */
function useRefresh(policyId: string, invoiceId: string) {
  const queryClient = useQueryClient();
  return () =>
    Promise.all([
      queryClient.invalidateQueries({ queryKey: ['invoice', policyId, invoiceId] }),
      queryClient.invalidateQueries({ queryKey: ['policy', policyId] }),
    ]);
}

/**
 * Encaissement d'une échéance émise (§5.1) : même panneau que le paiement d'un devis — moyens offerts, attente de la
 * validation Orange Money, reçu de caisse, validation d'un virement ou d'un chèque — avec l'invoiceId de la quittance.
 */
export function InvoicePayment({ policyId, item, onClose }: { policyId: string; item: PolicyInvoice; onClose: () => void }) {
  const { t } = useTranslation();
  const loaded = useInvoice(policyId, item.id);
  const refresh = useRefresh(policyId, item.id);
  return (
    <Section
      title={
        item.endorsement !== undefined
          ? t('subscription.policy.invoice.paymentEndorsementTitle', { endorsement: item.endorsement, number: item.number })
          : t('subscription.policy.invoice.paymentTitle', {
              instalment: item.instalment,
              instalments: item.instalments,
              number: item.number,
            })
      }
    >
      {loaded.isLoading ? <p role="status">{t('subscription.loading')}</p> : null}
      {loaded.isError ? (
        <p role="alert" className="subscription-error">
          {t('subscription.loadFailed', { message: messageOf(loaded.error) })}
        </p>
      ) : null}
      {loaded.data ? (
        <PaymentContent
          subject={{ invoiceId: item.id }}
          items={loaded.data.items}
          proposal={proposalOf(loaded.data.invoice)}
          onSettled={refresh}
        />
      ) : null}
      <div className="subscription-actions">
        <Button variant="ghost" onClick={onClose}>
          {t('subscription.policy.invoice.close')}
        </Button>
      </div>
    </Section>
  );
}

/**
 * Remboursement effectué d'une quittance de remboursement (administrateur) : moyen, référence de l'opération et note,
 * sous If-Match de la quittance lue ; sur 412, la quittance est relue avant de pouvoir recommencer.
 */
export function InvoiceRefund({
  policyId,
  item,
  onDone,
  onClose,
}: {
  policyId: string;
  item: PolicyInvoice;
  onDone: (notice: string) => void;
  onClose: () => void;
}) {
  const { t, locale } = useTranslation();
  const api = useApi();
  const loaded = useInvoice(policyId, item.id);
  const refresh = useRefresh(policyId, item.id);
  const id = useId();
  const [method, setMethod] = useState<PolicyRefundInput['method']>('BANK_TRANSFER');
  const [reference, setReference] = useState('');
  const [note, setNote] = useState('');
  const [errors, setErrors] = useState<Partial<Record<RefundField, string>>>({});
  const [alert, setAlert] = useState<string | null>(null);
  const current = loaded.data;

  const record = useMutation({
    mutationFn: (input: PolicyRefundInput) => api.recordInvoiceRefund(policyId, item.id, current?.etag ?? '', input),
    onMutate: () => {
      setAlert(null);
      setErrors({});
    },
    onSuccess: async () => {
      await refresh();
      onDone(t('subscription.policy.invoice.refunded'));
    },
    onError: async (error) => {
      const problem = problemOf(error);
      const onFields: Partial<Record<RefundField, string>> = {};
      for (const item of problem?.status === 400 ? (problem.errors ?? []) : []) {
        const field = REFUND_FIELDS.find((name) => item.pointer === `/${name}`);
        if (field) onFields[field] = [onFields[field], item.message].filter(Boolean).join(' ');
      }
      if (Object.keys(onFields).length > 0) {
        setErrors(onFields);
      } else if (problem?.status === 412) {
        // La quittance a changé : on relit son ETag avant de laisser recommencer.
        await loaded.refetch();
        setAlert(t('subscription.policy.invoice.stale'));
      } else {
        setAlert(t('subscription.policy.invoice.failed', { message: messageOf(error) }));
      }
    },
  });

  const submit = () => {
    const trimmed = reference.trim();
    if (trimmed === '') {
      setErrors({ reference: t('subscription.policy.invoice.refundReferenceRequired') });
      return;
    }
    const text = note.trim();
    record.mutate({ method, reference: trimmed, ...(text === '' ? {} : { note: text }) });
  };

  const allowed = current?.invoice._templates?.recordInvoiceRefund !== undefined;
  return (
    <Section title={t('subscription.policy.invoice.refundTitle', { number: item.number })}>
      <Facts
        facts={[
          [t('subscription.policy.invoice.refundAmount'), <MoneyText money={item.total} locale={locale} />],
          [
            t('subscription.policy.invoice.refundOrigin'),
            item.refundOf ? t(`subscription.policy.invoice.refundOf.${item.refundOf}`) : undefined,
          ],
        ]}
      />
      {loaded.isLoading ? <p role="status">{t('subscription.loading')}</p> : null}
      {loaded.isError ? (
        <p role="alert" className="subscription-error">
          {t('subscription.loadFailed', { message: messageOf(loaded.error) })}
        </p>
      ) : null}
      {current && !allowed ? <p className="subscription-hint">{t('subscription.policy.invoice.refundForbidden')}</p> : null}
      {current && allowed ? (
        <form
          className="subscription-form"
          noValidate
          onSubmit={(event) => {
            event.preventDefault();
            submit();
          }}
        >
          <fieldset className="subscription-choices">
            <legend>{t('subscription.policy.invoice.refundMethod')}</legend>
            {REFUND_METHODS.map((value) => (
              <label key={value}>
                <input
                  type="radio"
                  name={`${id}-method`}
                  value={value}
                  checked={method === value}
                  onChange={() => {
                    setMethod(value);
                    setErrors({});
                  }}
                />{' '}
                {t(`subscription.quote.payment.methods.${value}`)}
              </label>
            ))}
          </fieldset>
          <div className="subscription-field">
            <label>
              {t('subscription.policy.invoice.refundReference')}
              <input
                type="text"
                autoComplete="off"
                maxLength={100}
                value={reference}
                aria-invalid={errors.reference !== undefined}
                aria-describedby={`${id}-reference-hint${errors.reference ? ` ${id}-reference-error` : ''}`}
                onChange={(event) => {
                  setReference(event.target.value);
                  setErrors({});
                }}
              />
            </label>
            <p id={`${id}-reference-hint`} className="subscription-hint">
              {t('subscription.policy.invoice.refundReferenceHint')}
            </p>
            {errors.reference ? (
              <p id={`${id}-reference-error`} className="subscription-field-error">
                {errors.reference}
              </p>
            ) : null}
          </div>
          <div className="subscription-field">
            <label>
              {t('subscription.policy.invoice.refundNote')}
              <textarea rows={3} maxLength={500} value={note} onChange={(event) => setNote(event.target.value)} />
            </label>
            {errors.note ? <p className="subscription-field-error">{errors.note}</p> : null}
          </div>
          {errors.method ? <p className="subscription-field-error">{errors.method}</p> : null}
          <div className="subscription-actions">
            <Button type="submit" disabled={record.isPending || loaded.isFetching}>
              {t('subscription.policy.invoice.refundSubmit')}
            </Button>
            <Button variant="ghost" onClick={onClose}>
              {t('subscription.policy.invoice.close')}
            </Button>
          </div>
        </form>
      ) : null}
      {alert ? <p role="alert">{alert}</p> : null}
    </Section>
  );
}
