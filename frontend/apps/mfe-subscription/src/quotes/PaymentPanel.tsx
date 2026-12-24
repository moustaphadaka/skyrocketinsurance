import type { PaymentProposal, PaymentRequest, PaymentRequestList } from '@skyrocket/api-client';
import { Button } from '@skyrocket/design-system';
import { formatMoney, type Locale } from '@skyrocket/i18n';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useApi } from '../api';
import { dateTime, messageOf, phone, problemOf } from '../format';
import { Section } from '../sections';

/** Délai entre deux relectures tant qu'une demande attend la validation du client. */
export const PAYMENT_REFRESH_MS = 3000;

/** Seul moyen de paiement de cet incrément. */
const METHOD = 'ORANGE_MONEY';

type Command = { kind: 'request'; payerPhone: string } | { kind: 'check' | 'cancel'; payment: PaymentRequest };

function open(payment: PaymentRequest | undefined): boolean {
  return payment?.status === 'CREATED' || payment?.status === 'PENDING';
}

function amountOf(payment: Pick<PaymentRequest, 'amount' | 'currency'>, locale: Locale): string {
  return formatMoney({ amount: String(payment.amount), currency: payment.currency }, locale);
}

/**
 * Paiement Orange Money du devis prêt à émettre (§5.1 étape 10) : proposition et demande, attente de la validation
 * du client (relue toutes les 3 s), vérification ou annulation, issue et anomalie, demandes précédentes.
 */
export function PaymentPanel({ quoteId }: { quoteId: string }) {
  const { t } = useTranslation();
  const api = useApi();
  const key = ['payments', quoteId];
  const list = useQuery({
    queryKey: key,
    queryFn: () => api.getQuotePaymentRequests(quoteId),
    refetchInterval: (query) => (open(query.state.data?.items[0]) ? PAYMENT_REFRESH_MS : false),
  });
  const data = list.data;
  return (
    <Section title={t('subscription.quote.payment.title')}>
      {list.isLoading ? <p role="status">{t('subscription.loading')}</p> : null}
      {list.isError ? (
        <p role="alert" className="subscription-error">
          {t('subscription.quote.failed', { message: messageOf(list.error) })}
        </p>
      ) : null}
      {data ? <PaymentContent quoteId={quoteId} data={data} /> : null}
    </Section>
  );
}

function PaymentContent({ quoteId, data }: { quoteId: string; data: PaymentRequestList }) {
  const { t } = useTranslation();
  const api = useApi();
  const queryClient = useQueryClient();
  const [alert, setAlert] = useState<string | null>(null);
  const [phoneError, setPhoneError] = useState<string | null>(null);
  const key = ['payments', quoteId];
  const [current, ...previous] = data.items;

  const action = useMutation({
    mutationFn: (command: Command): Promise<unknown> => {
      switch (command.kind) {
        case 'request':
          return api.requestPayment({ quoteId, method: METHOD, payerPhone: command.payerPhone });
        case 'check':
          return api.checkPaymentRequest(command.payment.id);
        case 'cancel':
          return api.cancelPaymentRequest(command.payment.id, `"${command.payment.version}"`);
      }
    },
    onMutate: () => {
      setAlert(null);
      setPhoneError(null);
    },
    onSettled: () => queryClient.invalidateQueries({ queryKey: key }),
    onError: (error) => {
      const problem = problemOf(error);
      const onPhone = (problem?.status === 400 ? (problem.errors ?? []) : []).filter(
        (item) => item.pointer === '/payerPhone',
      );
      if (onPhone.length > 0) {
        setPhoneError(onPhone.map((item) => item.message).join(' '));
      } else if (problem?.status === 412) {
        setAlert(t('subscription.quote.payment.stale'));
      } else if (problem && [403, 409, 503].includes(problem.status)) {
        setAlert(messageOf(error));
      } else {
        setAlert(t('subscription.quote.failed', { message: messageOf(error) }));
      }
    },
  });
  const busy = action.isPending;

  return (
    <>
      {current ? <PaymentFacts payment={current} /> : data.proposal ? null : (
        <p className="subscription-hint">{t('subscription.quote.payment.none')}</p>
      )}
      {current && (current._links.check || current._links.cancel) ? (
        <div className="subscription-actions">
          {current._links.check ? (
            <Button variant="secondary" disabled={busy} onClick={() => action.mutate({ kind: 'check', payment: current })}>
              {t('subscription.quote.payment.check')}
            </Button>
          ) : null}
          {current._links.cancel ? (
            <Button variant="ghost" disabled={busy} onClick={() => action.mutate({ kind: 'cancel', payment: current })}>
              {t('subscription.quote.payment.cancel')}
            </Button>
          ) : null}
        </div>
      ) : null}
      {data.proposal ? (
        <PaymentRequestForm
          proposal={data.proposal}
          again={current !== undefined}
          busy={busy}
          error={phoneError}
          onEdit={() => setPhoneError(null)}
          onSubmit={(payerPhone) => {
            if (payerPhone === '') {
              setPhoneError(t('subscription.quote.payment.phoneRequired'));
              return;
            }
            action.mutate({ kind: 'request', payerPhone });
          }}
        />
      ) : null}
      {alert ? <p role="alert">{alert}</p> : null}
      {previous.length > 0 ? <PaymentHistory items={previous} /> : null}
    </>
  );
}

/** État de la demande la plus récente. */
function PaymentFacts({ payment }: { payment: PaymentRequest }) {
  const { t, locale } = useTranslation();
  const amount = amountOf(payment, locale);
  return (
    <div className="subscription-payment">
      <p>
        {t('subscription.quote.payment.sent', {
          reference: payment.reference,
          date: dateTime(payment.createdAt, locale),
          user: payment.createdBy,
          phone: phone(payment.payerPhone),
          amount,
          instalment: payment.instalment,
          instalments: payment.instalments,
        })}
      </p>
      {open(payment) ? (
        <p role="status">{t('subscription.quote.payment.waiting', { date: dateTime(payment.expiresAt, locale) })}</p>
      ) : null}
      {open(payment) && payment.lastCheckedAt ? (
        <p className="subscription-hint">
          {t('subscription.quote.payment.checked', { date: dateTime(payment.lastCheckedAt, locale) })}
        </p>
      ) : null}
      {payment.status === 'CONFIRMED' && payment.confirmedAt ? (
        <p className="subscription-accepted">
          {t('subscription.quote.payment.confirmed', {
            date: dateTime(payment.confirmedAt, locale),
            amount,
            transaction: payment.transactionId ?? '',
            holder: payment.merchant.holderName,
            account: payment.merchant.accountCode,
          })}
        </p>
      ) : null}
      <Outcome payment={payment} />
      {payment.anomaly ? (
        <p className="subscription-referral">
          {t('subscription.quote.payment.anomaly', {
            anomaly: t(`subscription.quote.payment.anomalies.${payment.anomaly}`),
          })}
        </p>
      ) : null}
    </div>
  );
}

/** Issue d'une demande refusée, échue ou annulée. */
function Outcome({ payment }: { payment: PaymentRequest }) {
  const { t, locale } = useTranslation();
  if (payment.status === 'FAILED') {
    const date = dateTime(payment.failedAt ?? payment.createdAt, locale);
    return (
      <p className="subscription-referral">
        {payment.failureReason
          ? t('subscription.quote.payment.failed', { date, reason: payment.failureReason })
          : t('subscription.quote.payment.failedNoReason', { date })}
      </p>
    );
  }
  if (payment.status === 'EXPIRED') {
    return (
      <p className="subscription-referral">
        {t('subscription.quote.payment.expired', { date: dateTime(payment.expiredAt ?? payment.expiresAt, locale) })}
      </p>
    );
  }
  if (payment.status === 'CANCELLED' && payment.cancelledAt) {
    return (
      <p className="subscription-referral">
        {t('subscription.quote.payment.cancelled', {
          date: dateTime(payment.cancelledAt, locale),
          user: payment.cancelledBy ?? '',
        })}
      </p>
    );
  }
  return null;
}

/** Proposition (montant, échéance, compte marchand) et téléphone du payeur, prérempli avec celui du client. */
function PaymentRequestForm({
  proposal,
  again,
  busy,
  error,
  onEdit,
  onSubmit,
}: {
  proposal: PaymentProposal;
  again: boolean;
  busy: boolean;
  error: string | null;
  onEdit: () => void;
  onSubmit: (payerPhone: string) => void;
}) {
  const { t, locale } = useTranslation();
  const id = useId();
  const [payer, setPayer] = useState(proposal.payerPhone ?? '');
  const merchant = proposal.methods[0]?.merchant;
  return (
    <form
      className="subscription-form"
      noValidate
      onSubmit={(event) => {
        event.preventDefault();
        onSubmit(payer.trim());
      }}
    >
      <p className="subscription-hint">{t('subscription.quote.payment.help')}</p>
      <ul className="subscription-payment-proposal">
        <li>{t('subscription.quote.payment.amount', { amount: amountOf(proposal, locale) })}</li>
        <li>
          {t('subscription.quote.payment.instalment', {
            instalment: proposal.instalment,
            instalments: proposal.instalments,
          })}
        </li>
        {merchant ? (
          <li>
            {t('subscription.quote.payment.merchant', {
              label: t(`subscription.quote.payment.merchantKinds.${merchant.holderKind}`),
              holder: merchant.holderName,
              account: merchant.accountCode,
            })}
          </li>
        ) : null}
      </ul>
      <div className="subscription-field">
        <label>
          {t('subscription.quote.payment.phone')}
          <input
            type="tel"
            autoComplete="off"
            value={payer}
            onChange={(event) => {
              setPayer(event.target.value);
              onEdit();
            }}
            aria-invalid={error !== null}
            aria-describedby={error ? `${id}-hint ${id}-error` : `${id}-hint`}
          />
        </label>
        <p id={`${id}-hint`} className="subscription-hint">
          {t('subscription.quote.payment.phoneHint')}
        </p>
        {error ? (
          <p id={`${id}-error`} className="subscription-field-error">
            {error}
          </p>
        ) : null}
      </div>
      <div className="subscription-actions">
        <Button type="submit" disabled={busy}>
          {t(again ? 'subscription.quote.payment.again' : 'subscription.quote.payment.request')}
        </Button>
      </div>
    </form>
  );
}

/** Demandes antérieures à la plus récente, avec leur état et le motif d'un refus. */
function PaymentHistory({ items }: { items: PaymentRequest[] }) {
  const { t, locale } = useTranslation();
  const id = useId();
  return (
    <>
      <h3 id={id} className="subscription-payment-history-title">
        {t('subscription.quote.payment.history')}
      </h3>
      <ol className="subscription-payment-history" aria-labelledby={id}>
        {items.map((item) => (
          <li key={item.id}>
            {t('subscription.quote.payment.historyItem', {
              reference: item.reference,
              date: dateTime(item.createdAt, locale),
              amount: amountOf(item, locale),
              status: t(`subscription.quote.payment.statuses.${item.status}`),
            })}
            {item.status === 'FAILED' && item.failureReason ? ` : ${item.failureReason}` : null}
          </li>
        ))}
      </ol>
    </>
  );
}
