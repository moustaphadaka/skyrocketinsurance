import type {
  OnBehalf,
  PaymentMethod,
  PaymentProposal,
  PaymentRequest,
  PaymentRequestInput,
  PaymentRequestList,
} from '@skyrocket/api-client';
import { Button } from '@skyrocket/design-system';
import { formatMoney, type Locale } from '@skyrocket/i18n';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { Link } from 'react-router';
import { useApi } from '../api';
import { dateTime, messageOf, phone, problemOf } from '../format';
import { OnBehalfStep, type OnBehalfRequest } from '../onBehalf';
import { Section } from '../sections';

/** Délai entre deux relectures tant qu'une demande Orange Money attend la validation du client. */
export const PAYMENT_REFRESH_MS = 3000;

const MOBILE: PaymentMethod = 'ORANGE_MONEY';

/** Champs que l'API peut désigner par leur pointeur (/payerPhone…) dans une erreur 400. */
const FIELDS = ['payerPhone', 'externalReference', 'bankName', 'payerName', 'statementReference', 'reason'] as const;
type Field = (typeof FIELDS)[number];
type FieldErrors = Partial<Record<Field, string>>;

/** Objet payé : le devis prêt à émettre ou la quittance d'une échéance du contrat. */
export type PaymentSubject = { quoteId: string } | { invoiceId: string };

type RequestInput = Omit<PaymentRequestInput, 'quoteId' | 'invoiceId'>;
type Validation = 'confirm' | 'reject';

type Command =
  | { kind: 'request'; input: RequestInput }
  | { kind: 'check' | 'cancel'; payment: PaymentRequest }
  | { kind: 'confirm'; payment: PaymentRequest; statementReference: string; onBehalf?: OnBehalf | undefined }
  | { kind: 'reject'; payment: PaymentRequest; reason: string; onBehalf?: OnBehalf | undefined };

/** Validation en cours : confirmation ou rejet, par un second valideur ou au nom d'un autre administrateur. */
interface ValidationState {
  mode: Validation;
  onBehalf: boolean;
}

/** Une validation au nom de : son erreur s'affiche dans la fenêtre « au nom de », pas dans le panneau. */
function onBehalfOf(command: Command): boolean {
  return (command.kind === 'confirm' || command.kind === 'reject') && command.onBehalf !== undefined;
}

function open(payment: PaymentRequest | undefined): boolean {
  return payment?.status === 'CREATED' || payment?.status === 'PENDING';
}

export function amountOf(payment: Pick<PaymentRequest, 'amount' | 'currency'>, locale: Locale): string {
  return formatMoney({ amount: String(payment.amount), currency: payment.currency }, locale);
}

const etagOf = (payment: PaymentRequest) => `"${payment.version}"`;

/** Délai de relecture tant que la demande la plus récente attend la validation du client sur Orange Money. */
export function waitingRefresh(current: PaymentRequest | undefined): number | false {
  return open(current) && current?.method === MOBILE ? PAYMENT_REFRESH_MS : false;
}

/** Demandes de paiement d'un devis, relues tant qu'une demande Orange Money attend le client. */
export function useQuotePayments(quoteId: string) {
  const api = useApi();
  return useQuery({
    queryKey: ['payments', quoteId],
    queryFn: () => api.getQuotePaymentRequests(quoteId),
    refetchInterval: (query) => waitingRefresh(query.state.data?.items[0]),
  });
}

/** Paiement confirmé de la première échéance, celui qui permet d'émettre le contrat. */
export function confirmedPayment(list: PaymentRequestList | undefined): PaymentRequest | undefined {
  return list?.items.find((item) => item.status === 'CONFIRMED' && item.instalment === 1);
}

/**
 * Paiement du devis prêt à émettre (§5.1 étape 10) : proposition et choix du moyen (Orange Money, espèces en caisse,
 * virement, chèque) ; attente de la validation du client pour Orange Money (relue toutes les 3 s), reçu pour les
 * espèces, confirmation ou rejet par un second valideur pour le virement et le chèque ; issue, anomalie et demandes
 * précédentes.
 */
export function PaymentPanel({ quoteId }: { quoteId: string }) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const list = useQuotePayments(quoteId);
  const data = list.data;
  return (
    <Section title={t('subscription.quote.payment.title')}>
      {list.isLoading ? <p role="status">{t('subscription.loading')}</p> : null}
      {list.isError ? (
        <p role="alert" className="subscription-error">
          {t('subscription.quote.failed', { message: messageOf(list.error) })}
        </p>
      ) : null}
      {data ? (
        <PaymentContent
          subject={{ quoteId }}
          items={data.items}
          proposal={data.proposal}
          onSettled={() => queryClient.invalidateQueries({ queryKey: ['payments', quoteId] })}
        />
      ) : null}
    </Section>
  );
}

/**
 * Demande la plus récente et ses actions, demande d'un paiement selon la proposition et demandes précédentes, pour un
 * devis ou pour la quittance d'une échéance ; `onSettled` relit ce qui dépend des demandes.
 */
export function PaymentContent({
  subject,
  items,
  proposal,
  onSettled,
}: {
  subject: PaymentSubject;
  items: readonly PaymentRequest[];
  proposal: PaymentProposal | undefined;
  onSettled: () => unknown;
}) {
  const { t } = useTranslation();
  const api = useApi();
  const [alert, setAlert] = useState<{ message: string; code?: string } | null>(null);
  const [errors, setErrors] = useState<FieldErrors>({});
  const [validation, setValidation] = useState<ValidationState | null>(null);
  const [dialog, setDialog] = useState<OnBehalfRequest | null>(null);
  const [current, ...previous] = items;

  const action = useMutation({
    mutationFn: (command: Command): Promise<unknown> => {
      switch (command.kind) {
        case 'request':
          return api.requestPayment({ ...subject, ...command.input });
        case 'check':
          return api.checkPaymentRequest(command.payment.id);
        case 'cancel':
          return api.cancelPaymentRequest(command.payment.id, etagOf(command.payment));
        case 'confirm':
          return api.confirmPaymentRequest(
            command.payment.id,
            etagOf(command.payment),
            command.statementReference === '' ? undefined : command.statementReference,
            command.onBehalf,
          );
        case 'reject':
          return api.rejectPaymentRequest(command.payment.id, etagOf(command.payment), command.reason, command.onBehalf);
      }
    },
    onMutate: () => {
      setAlert(null);
      setErrors({});
    },
    onSuccess: () => setValidation(null),
    onSettled: () => onSettled(),
    onError: (error, command) => {
      if (onBehalfOf(command)) {
        return;
      }
      const problem = problemOf(error);
      const onFields: FieldErrors = {};
      for (const item of problem?.status === 400 ? (problem.errors ?? []) : []) {
        const field = FIELDS.find((name) => item.pointer === `/${name}`);
        if (field) onFields[field] = [onFields[field], item.message].filter(Boolean).join(' ');
      }
      if (Object.keys(onFields).length > 0) {
        setErrors(onFields);
      } else if (problem?.status === 412) {
        setAlert({ message: t('subscription.quote.payment.stale') });
      } else if (problem && [403, 409, 503].includes(problem.status)) {
        setAlert({ message: messageOf(error), code: problem.code });
      } else {
        setAlert({ message: t('subscription.quote.failed', { message: messageOf(error) }) });
      }
    },
  });
  const busy = action.isPending;
  const links = current?._links;

  return (
    <>
      {current ? <PaymentFacts payment={current} /> : proposal ? null : (
        <p className="subscription-hint">{t('subscription.quote.payment.none')}</p>
      )}
      {current &&
      links &&
      validation === null &&
      (links.check || links.cancel || links.confirm || links.reject || links.confirmOnBehalf || links.rejectOnBehalf) ? (
        <div className="subscription-actions">
          {links.confirm ? (
            <Button disabled={busy} onClick={() => setValidation({ mode: 'confirm', onBehalf: false })}>
              {t('subscription.quote.payment.validation.confirm')}
            </Button>
          ) : null}
          {links.reject ? (
            <Button variant="secondary" disabled={busy} onClick={() => setValidation({ mode: 'reject', onBehalf: false })}>
              {t('subscription.quote.payment.validation.reject')}
            </Button>
          ) : null}
          {links.confirmOnBehalf ? (
            <Button variant="secondary" disabled={busy} onClick={() => setValidation({ mode: 'confirm', onBehalf: true })}>
              {t('subscription.quote.payment.validation.confirmOnBehalf')}
            </Button>
          ) : null}
          {links.rejectOnBehalf ? (
            <Button variant="secondary" disabled={busy} onClick={() => setValidation({ mode: 'reject', onBehalf: true })}>
              {t('subscription.quote.payment.validation.rejectOnBehalf')}
            </Button>
          ) : null}
          {links.check ? (
            <Button variant="secondary" disabled={busy} onClick={() => action.mutate({ kind: 'check', payment: current })}>
              {t('subscription.quote.payment.check')}
            </Button>
          ) : null}
          {links.cancel ? (
            <Button variant="ghost" disabled={busy} onClick={() => action.mutate({ kind: 'cancel', payment: current })}>
              {t('subscription.quote.payment.cancel')}
            </Button>
          ) : null}
        </div>
      ) : null}
      {current && validation ? (
        <ValidationForm
          key={`${validation.mode}-${String(validation.onBehalf)}`}
          mode={validation.mode}
          onBehalf={validation.onBehalf}
          busy={busy}
          errors={errors}
          onEdit={() => setErrors({})}
          onClose={() => {
            setValidation(null);
            setErrors({});
          }}
          onInvalid={setErrors}
          onSubmit={(value) => {
            const command: Extract<Command, { kind: 'confirm' | 'reject' }> =
              validation.mode === 'confirm'
                ? { kind: 'confirm', payment: current, statementReference: value }
                : { kind: 'reject', payment: current, reason: value };
            if (!validation.onBehalf) {
              action.mutate(command);
              return;
            }
            setDialog({
              title: t(`subscription.quote.payment.validation.${validation.mode}OnBehalfTitle`),
              actingFor: t('subscription.onBehalf.who.TENANT_ADMIN'),
              run: (onBehalf) => action.mutateAsync({ ...command, onBehalf }),
            });
          }}
        />
      ) : null}
      <OnBehalfStep request={dialog} onClose={() => setDialog(null)} />
      {proposal ? (
        <PaymentRequestForm
          proposal={proposal}
          again={current !== undefined}
          busy={busy}
          errors={errors}
          onEdit={() => setErrors({})}
          onInvalid={setErrors}
          onSubmit={(input) => action.mutate({ kind: 'request', input })}
        />
      ) : null}
      {alert ? (
        <p role="alert">
          {alert.message}
          {alert.code === 'CASH_SESSION_REQUIRED' ? (
            <>
              {' '}
              <Link to="/caisse">{t('subscription.quote.payment.openCash')}</Link>
            </>
          ) : null}
        </p>
      ) : null}
      {previous.length > 0 ? <PaymentHistory items={previous} /> : null}
    </>
  );
}

/** État de la demande la plus récente, selon son moyen. */
function PaymentFacts({ payment }: { payment: PaymentRequest }) {
  const { t, locale } = useTranslation();
  const amount = amountOf(payment, locale);
  const common = {
    date: dateTime(payment.createdAt, locale),
    user: payment.createdBy,
    amount,
    instalment: payment.instalment,
    instalments: payment.instalments,
  };
  const mobile = payment.method === MOBILE;
  return (
    <div className="subscription-payment">
      {mobile ? (
        <p>
          {t('subscription.quote.payment.sent', {
            ...common,
            reference: payment.reference,
            phone: phone(payment.payerPhone ?? ''),
          })}
        </p>
      ) : null}
      {payment.method === 'BANK_TRANSFER' ? (
        <p>{t('subscription.quote.payment.declaredTransfer', { ...common, reference: payment.externalReference ?? '' })}</p>
      ) : null}
      {payment.method === 'CHEQUE' ? (
        <p>
          {t('subscription.quote.payment.declaredCheque', {
            ...common,
            reference: payment.externalReference ?? '',
            bank: payment.bankName ?? '',
          })}
        </p>
      ) : null}
      {!mobile && payment.method !== 'CASH' && payment.payerName ? (
        <p className="subscription-hint">{t('subscription.quote.payment.paidBy', { name: payment.payerName })}</p>
      ) : null}
      {open(payment) && mobile ? (
        <p role="status">
          {t('subscription.quote.payment.waiting', { date: dateTime(payment.expiresAt ?? payment.createdAt, locale) })}
        </p>
      ) : null}
      {open(payment) && !mobile ? <p role="status">{t('subscription.quote.payment.waitingValidation')}</p> : null}
      {open(payment) && payment.lastCheckedAt ? (
        <p className="subscription-hint">
          {t('subscription.quote.payment.checked', { date: dateTime(payment.lastCheckedAt, locale) })}
        </p>
      ) : null}
      {payment.status === 'CONFIRMED' && payment.confirmedAt ? <Confirmation payment={payment} amount={amount} /> : null}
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

/** Paiement confirmé : transaction de l'opérateur, reçu de caisse, ou réception vue par le second valideur. */
function Confirmation({ payment, amount }: { payment: PaymentRequest; amount: string }) {
  const { t, locale } = useTranslation();
  const date = dateTime(payment.confirmedAt ?? payment.createdAt, locale);
  const user = payment.confirmedBy ?? payment.createdBy;
  if (payment.method === 'CASH') {
    const values = { receipt: payment.receiptNumber ?? '', amount, date, user };
    return (
      <>
        <p className="subscription-accepted">
          {payment.payerName
            ? t('subscription.quote.payment.receiptPaidBy', { ...values, payer: payment.payerName })
            : t('subscription.quote.payment.receipt', values)}
        </p>
        <p className="subscription-hint">
          {t('subscription.quote.payment.receiptOf', {
            reference: payment.reference,
            instalment: payment.instalment,
            instalments: payment.instalments,
          })}
        </p>
      </>
    );
  }
  const account = { holder: payment.merchant.holderName, account: payment.merchant.accountCode };
  return (
    <>
      <p className="subscription-accepted">
        {payment.method === MOBILE
          ? t('subscription.quote.payment.confirmed', { date, amount, transaction: payment.transactionId ?? '', ...account })
          : t('subscription.quote.payment.received', {
              date,
              user,
              amount,
              transaction: payment.transactionId ?? '',
              ...account,
            })}
      </p>
      {payment.onBehalfReason ? (
        <p className="subscription-hint">
          {t('subscription.quote.payment.onBehalfConfirmed', { reason: payment.onBehalfReason })}
        </p>
      ) : null}
    </>
  );
}

/** Issue d'une demande refusée (ou rejetée), échue ou annulée. */
function Outcome({ payment }: { payment: PaymentRequest }) {
  const { t, locale } = useTranslation();
  if (payment.status === 'FAILED') {
    const date = dateTime(payment.failedAt ?? payment.createdAt, locale);
    const kind = payment.method === MOBILE ? 'failed' : 'rejected';
    return (
      <>
        <p className="subscription-referral">
          {payment.failureReason
            ? t(`subscription.quote.payment.${kind}`, { date, reason: payment.failureReason })
            : t('subscription.quote.payment.failedNoReason', { date })}
        </p>
        {payment.onBehalfReason ? (
          <p className="subscription-hint">
            {t('subscription.quote.payment.onBehalfRejected', { reason: payment.onBehalfReason })}
          </p>
        ) : null}
      </>
    );
  }
  if (payment.status === 'EXPIRED') {
    return (
      <p className="subscription-referral">
        {t('subscription.quote.payment.expired', {
          date: dateTime(payment.expiredAt ?? payment.expiresAt ?? payment.createdAt, locale),
        })}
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

/** Champ de saisie avec son libellé, son aide et son erreur. */
function TextField({
  label,
  value,
  onChange,
  hint,
  error,
  type = 'text',
  multiline = false,
}: {
  label: string;
  value: string;
  onChange: (value: string) => void;
  hint?: string;
  error?: string | undefined;
  type?: 'text' | 'tel';
  multiline?: boolean;
}) {
  const id = useId();
  const described = [hint ? `${id}-hint` : null, error ? `${id}-error` : null].filter(Boolean).join(' ') || undefined;
  const common = {
    value,
    'aria-invalid': error !== undefined,
    'aria-describedby': described,
  };
  return (
    <div className="subscription-field">
      <label>
        {label}
        {multiline ? (
          <textarea rows={3} {...common} onChange={(event) => onChange(event.target.value)} />
        ) : (
          <input type={type} autoComplete="off" {...common} onChange={(event) => onChange(event.target.value)} />
        )}
      </label>
      {hint ? (
        <p id={`${id}-hint`} className="subscription-hint">
          {hint}
        </p>
      ) : null}
      {error ? (
        <p id={`${id}-error`} className="subscription-field-error">
          {error}
        </p>
      ) : null}
    </div>
  );
}

/**
 * Proposition (montant, échéance) et choix du moyen parmi ceux offerts, avec le compte crédité et les champs du
 * moyen : téléphone du payeur pour Orange Money (prérempli avec celui du client), référence du virement, numéro et
 * banque du chèque, nom du payeur s'il n'est pas le client.
 */
function PaymentRequestForm({
  proposal,
  again,
  busy,
  errors,
  onEdit,
  onInvalid,
  onSubmit,
}: {
  proposal: PaymentProposal;
  again: boolean;
  busy: boolean;
  errors: FieldErrors;
  onEdit: () => void;
  onInvalid: (errors: FieldErrors) => void;
  onSubmit: (input: RequestInput) => void;
}) {
  const { t, locale } = useTranslation();
  const [method, setMethod] = useState<PaymentMethod>(proposal.methods[0]?.method ?? MOBILE);
  const [values, setValues] = useState({
    payerPhone: proposal.payerPhone ?? '',
    externalReference: '',
    bankName: '',
    payerName: '',
  });
  const offer = proposal.methods.find((item) => item.method === method) ?? proposal.methods[0];
  const set = (field: keyof typeof values) => (value: string) => {
    setValues((previous) => ({ ...previous, [field]: value }));
    onEdit();
  };

  const submit = () => {
    const trimmed = {
      payerPhone: values.payerPhone.trim(),
      externalReference: values.externalReference.trim(),
      bankName: values.bankName.trim(),
      payerName: values.payerName.trim(),
    };
    const missing: FieldErrors = {};
    if (method === MOBILE && trimmed.payerPhone === '') {
      missing.payerPhone = t('subscription.quote.payment.phoneRequired');
    }
    if ((method === 'BANK_TRANSFER' || method === 'CHEQUE') && trimmed.externalReference === '') {
      missing.externalReference = t(`subscription.quote.payment.referenceRequired.${method}`);
    }
    if (method === 'CHEQUE' && trimmed.bankName === '') {
      missing.bankName = t('subscription.quote.payment.bankRequired');
    }
    if (Object.keys(missing).length > 0) {
      onInvalid(missing);
      return;
    }
    const optional = (field: 'externalReference' | 'bankName' | 'payerName') =>
      trimmed[field] === '' ? {} : { [field]: trimmed[field] };
    switch (method) {
      case 'ORANGE_MONEY':
        return onSubmit({ method, payerPhone: trimmed.payerPhone });
      case 'CASH':
        return onSubmit({ method, ...optional('payerName') });
      case 'BANK_TRANSFER':
        return onSubmit({ method, ...optional('externalReference'), ...optional('payerName') });
      case 'CHEQUE':
        return onSubmit({ method, ...optional('externalReference'), ...optional('bankName'), ...optional('payerName') });
    }
  };

  const submitLabel =
    method === MOBILE
      ? t(again ? 'subscription.quote.payment.again' : 'subscription.quote.payment.request')
      : t(`subscription.quote.payment.submit.${method}`);
  return (
    <form
      className="subscription-form"
      noValidate
      onSubmit={(event) => {
        event.preventDefault();
        submit();
      }}
    >
      <ul className="subscription-payment-proposal">
        <li>{t('subscription.quote.payment.amount', { amount: amountOf(proposal, locale) })}</li>
        <li>
          {t('subscription.quote.payment.instalment', {
            instalment: proposal.instalment,
            instalments: proposal.instalments,
          })}
        </li>
      </ul>
      {proposal.methods.length > 1 ? (
        <fieldset className="subscription-choices">
          <legend>{t('subscription.quote.payment.method')}</legend>
          {proposal.methods.map((item) => (
            <label key={item.method}>
              <input
                type="radio"
                name="payment-method"
                value={item.method}
                checked={method === item.method}
                onChange={() => {
                  setMethod(item.method);
                  onEdit();
                }}
              />{' '}
              {t(`subscription.quote.payment.methods.${item.method}`)}
            </label>
          ))}
        </fieldset>
      ) : null}
      <p className="subscription-hint">{t(`subscription.quote.payment.help.${method}`)}</p>
      {offer ? (
        <p className="subscription-payment-account">
          {t('subscription.quote.payment.merchant', {
            label: t(
              `subscription.quote.payment.${method === MOBILE ? 'merchantKinds' : 'bankKinds'}.${offer.merchant.holderKind}`,
            ),
            holder: offer.merchant.holderName,
            account: offer.merchant.accountCode,
          })}
        </p>
      ) : null}
      {method === MOBILE ? (
        <TextField
          label={t('subscription.quote.payment.phone')}
          type="tel"
          value={values.payerPhone}
          onChange={set('payerPhone')}
          hint={t('subscription.quote.payment.phoneHint')}
          error={errors.payerPhone}
        />
      ) : null}
      {method === 'BANK_TRANSFER' || method === 'CHEQUE' ? (
        <TextField
          label={t(`subscription.quote.payment.reference.${method}`)}
          value={values.externalReference}
          onChange={set('externalReference')}
          error={errors.externalReference}
        />
      ) : null}
      {method === 'CHEQUE' ? (
        <TextField
          label={t('subscription.quote.payment.bank')}
          value={values.bankName}
          onChange={set('bankName')}
          error={errors.bankName}
        />
      ) : null}
      {method !== MOBILE ? (
        <TextField
          label={t('subscription.quote.payment.payerName')}
          value={values.payerName}
          onChange={set('payerName')}
          hint={t('subscription.quote.payment.payerNameHint')}
          error={errors.payerName}
        />
      ) : null}
      <div className="subscription-actions">
        <Button type="submit" disabled={busy}>
          {submitLabel}
        </Button>
      </div>
    </form>
  );
}

/** Confirmation (référence du relevé facultative) ou rejet (motif obligatoire) d'un virement ou d'un chèque. */
function ValidationForm({
  mode,
  onBehalf,
  busy,
  errors,
  onEdit,
  onClose,
  onInvalid,
  onSubmit,
}: {
  mode: Validation;
  /** Au nom d'un autre administrateur : la saisie ouvre ensuite la fenêtre « au nom de ». */
  onBehalf: boolean;
  busy: boolean;
  errors: FieldErrors;
  onEdit: () => void;
  onClose: () => void;
  onInvalid: (errors: FieldErrors) => void;
  onSubmit: (value: string) => void;
}) {
  const { t } = useTranslation();
  const [value, setValue] = useState('');
  const field: Field = mode === 'confirm' ? 'statementReference' : 'reason';
  return (
    <form
      className="subscription-form"
      noValidate
      onSubmit={(event) => {
        event.preventDefault();
        const trimmed = value.trim();
        if (mode === 'reject' && trimmed === '') {
          onInvalid({ reason: t('subscription.quote.payment.validation.reasonRequired') });
          return;
        }
        onSubmit(trimmed);
      }}
    >
      <TextField
        label={t(`subscription.quote.payment.validation.${field}`)}
        value={value}
        multiline={mode === 'reject'}
        onChange={(next) => {
          setValue(next);
          onEdit();
        }}
        hint={t(`subscription.quote.payment.validation.${mode}Hint`)}
        error={errors[field]}
      />
      <div className="subscription-actions">
        <Button type="submit" disabled={busy}>
          {t(`subscription.quote.payment.validation.${mode}${onBehalf ? 'OnBehalf' : 'Submit'}`)}
        </Button>
        <Button variant="ghost" disabled={busy} onClick={onClose}>
          {t('subscription.quote.payment.validation.close')}
        </Button>
      </div>
    </form>
  );
}

/** Demandes antérieures à la plus récente, avec leur moyen, leur état et le motif d'un refus. */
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
              method: t(`subscription.quote.payment.methods.${item.method}`),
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
